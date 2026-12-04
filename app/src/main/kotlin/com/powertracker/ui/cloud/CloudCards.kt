package com.powertracker.ui.cloud

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.powertracker.data.BackupFile
import com.powertracker.data.BackupService
import com.powertracker.data.cloud.CloudApi
import com.powertracker.data.cloud.CloudBackupService
import com.powertracker.data.cloud.CloudCrypto
import com.powertracker.data.cloud.CloudError
import com.powertracker.data.cloud.CloudResult
import com.powertracker.data.cloud.CloudState
import com.powertracker.data.cloud.FoundBackup
import com.powertracker.data.cloud.UploadOutcome
import com.powertracker.domain.cloud.CloudBackupPolicy
import com.powertracker.ui.components.AdviceCard
import com.powertracker.ui.theme.Tone
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * The cloud backup as the screens see it (1.31), as web/src/state/useCloudBackup.ts and web/src/screens/cloud/CloudCards.tsx
 * have it: the Settings status line, what the screens can do with the backup, and the two cards on Today. A failed
 * request never shows here but on the status line and the 7-day card.
 */

const val CLOUD_TAG = "Cloud backup"
const val SAVE_CODE_CARD = "Save your backup code. You'll need it on a new phone."
const val FAILING_CARD = "Your log hasn't been backed up for 7 days."
const val SHOW_CODE = "Show code"
const val TRY_NOW = "Try now"
const val EXPORT_A_BACKUP_FILE = "Export a backup file"
const val UPDATE_GRIT_LINE = "Update Grit to keep backing up"
const val CLOUD_UNREACHABLE = "Couldn't reach the backup. Check your connection and try again."

/**
 * The Settings status line for [state] at [nowMs]: "Last saved today, 18:04", "… yesterday, 18:04", "… 9 days ago",
 * "Not saved yet", or [UPDATE_GRIT_LINE]. Days are calendar days on the phone's clock, and the time is 24-hour `HH:mm`.
 */
fun cloudStatusLine(state: CloudState?, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    if (state?.updateNeeded == true) return UPDATE_GRIT_LINE
    val at = state?.lastSuccessAt ?: return CloudBackupPolicy.lastSavedLine(null, "")
    val then = Instant.ofEpochMilli(at).atZone(zone)
    val days = ChronoUnit.DAYS.between(then.toLocalDate(), Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()).toInt()
    return CloudBackupPolicy.lastSavedLine(days, clockTime(at, zone))
}

/** `HH:mm` on the phone's clock, 24-hour whatever the locale, as on the web. */
fun clockTime(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val t = Instant.ofEpochMilli(ms).atZone(zone)
    return String.format(Locale.ROOT, "%02d:%02d", t.hour, t.minute)
}

/** What turning the switch off and deleting came to. */
enum class SwitchResult { OK, UNREACHABLE }

/**
 * What the screens do with the cloud backup. [api] is the app's one [CloudApi], for "Delete them"; [scope] runs the
 * upload that turning the switch on asks for, so leaving Settings does not stop it.
 */
class CloudControls(
    val service: CloudBackupService,
    private val api: CloudApi,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    companion object {
        /** No cloud backup to follow: one instance, so a screen without one collects a stable flow. */
        val NONE: Flow<CloudState?> = emptyFlow()
    }

    /** The state, followed live. A store that cannot be read shows as nothing saved and no card, never a crash. */
    val state: Flow<CloudState> = service.store.state.catch { }

    suspend fun current(): CloudState = service.store.current()

    /** The code and the device id, made once. */
    suspend fun ensureCode(): CloudState = service.store.ensureCode()

    /** "I've saved it": the code is saved, the code screen seen, and the takeover lead said. */
    suspend fun markSaved() = service.store.update { it.copy(codeSaved = true, screenSeen = true, takenOver = false) }

    /** The code screen closed any other way (Back, a tap outside, Restore from it): seen, not saved. */
    suspend fun markScreenSeen() = service.store.update { it.copy(screenSeen = true, takenOver = false) }

    /** An upload now, whatever the hour's limit: Try now. */
    suspend fun tryNow(nowMs: Long): UploadOutcome = service.maybeUpload(force = true, nowMs = nowMs)

    /**
     * One switch change or restore at a time, in the order asked: a switch-off's delete during a restore would delete the
     * backup just restored. Each takes it at its call (started undispatched, so the queue is the order of the taps).
     * Uploads are never waited for under it except the one a delete must let finish, which does not need it.
     */
    private val changes = Mutex()

    /**
     * The "Back up automatically" switch. On resumes under the same code: the answer comes once on is written, and the
     * forced upload it starts is not waited for. Off with [deleteFromServer]: off first, so no new upload starts, then the
     * running one is let finish, then every copy is deleted. When the server cannot be reached the switch goes back on
     * and [SwitchResult.UNREACHABLE] is the answer. The work runs in this object's own scope, started at the call: the
     * screen that asked can go (a rotation, Back) and it still ends, its answer then unheard.
     */
    fun setOn(on: Boolean, deleteFromServer: Boolean, nowMs: Long): Deferred<SwitchResult> = scope.async(start = CoroutineStart.UNDISPATCHED) {
        val result = changes.withLock { switch(on, deleteFromServer, nowMs) }
        // Started outside the lock and outside this answer: the switch is free while it uploads.
        if (on) scope.launch { service.maybeUpload(force = true, nowMs = nowMs) }
        result
    }

    private suspend fun switch(on: Boolean, deleteFromServer: Boolean, nowMs: Long): SwitchResult {
        val store = service.store
        if (on) {
            store.update { it.copy(on = true, pendingSince = it.pendingSince ?: nowMs) }
            return SwitchResult.OK
        }
        store.update { it.copy(on = false) }
        if (!deleteFromServer) return SwitchResult.OK
        // An upload under way would put a copy back straight after the delete.
        while (true) (service.uploadInFlight() ?: break).join()
        // Read after that upload: it may have changed the code.
        val state = store.ensureCode()
        val keys = CloudCrypto.deriveKeys(state.code!!)
        val device = state.device!!
        val nothingLeft = suspend { store.update { it.copy(lastHash = null, lastSuccessAt = null, pendingSince = null) } }
        val backOn = suspend {
            store.update { it.copy(on = true) }
            SwitchResult.UNREACHABLE
        }
        // A phone that restored with the code and has not claimed it yet claims it first: the server lets only the phone
        // that holds the backup delete it, and the phone it came from would then lose its code for nothing.
        if (state.takeoverPending) {
            val claimed = api.takeOver(keys, device)
            // NOT_FOUND: the backup is already gone, so there is nothing to delete.
            if (claimed is CloudResult.Failed && claimed.error != CloudError.NOT_FOUND) return backOn()
            store.update { it.copy(takeoverPending = false) }
            if (claimed is CloudResult.Failed) {
                nothingLeft()
                return SwitchResult.OK
            }
        }
        val deleted = api.deleteAll(keys, device)
        if (deleted is CloudResult.Failed && deleted.error == CloudError.TAKEN_OVER) {
            // Another phone took the code over: its backup stays, and nothing of this phone's is on the server. This
            // phone gets a new code, shown at a later launch, as when an upload is refused. The switch stays off.
            store.startNewCode(nowMs, takenOver = true)
            nothingLeft()
            return SwitchResult.OK
        }
        // NOT_FOUND: nothing was ever uploaded under this code, so there is nothing to delete. Anything else: the copies
        // may still be there, so the switch goes back on.
        if (deleted is CloudResult.Failed && deleted.error != CloudError.NOT_FOUND) return backOn()
        // Nothing is left on the server: turned back on, the log goes up again rather than count as unchanged.
        nothingLeft()
        return SwitchResult.OK
    }

    /**
     * A restore from the cloud: [file] replaces the log, then this phone takes [found]'s code over. One piece of work in
     * this object's own scope, started at the call, so a rotation mid-restore cannot leave the log restored without the
     * code; and under the same lock as the switch, so no switch change runs in the middle of it. False when the restore
     * failed (nothing changed); the adoption failing still counts as restored. The adoption asks the service for the
     * claiming upload, which the service runs on its own: it is not waited for here, under the lock or after.
     */
    fun restoreAndAdopt(backup: BackupService, found: FoundBackup, file: BackupFile, nowMs: Long): Deferred<Boolean> =
        scope.async(start = CoroutineStart.UNDISPATCHED) {
            changes.withLock {
                try {
                    backup.restore(file)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    return@withLock false
                }
                // Restored: from here this phone backs up under the code. Its first upload claims it.
                try {
                    service.adoptRestoredCode(found, nowMs)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                }
                true
            }
        }
}

/** Today's cloud cards, when due, and what their buttons do. */
data class CloudCardsUi(
    /** "Save your backup code…": the code screen was closed without "I've saved it". */
    val saveCode: Boolean = false,
    /** "Your log hasn't been backed up for 7 days." */
    val failing: Boolean = false,
    val onShowCode: () -> Unit = {},
    val onTryNow: () -> Unit = {},
    val onExport: () -> Unit = {},
) {
    /** How many cards are drawn. */
    val count: Int get() = (if (saveCode) 1 else 0) + (if (failing) 1 else 0)

    companion object {
        /** The cards [state] calls for at [nowMs]; none while it is unread. */
        fun of(state: CloudState?, nowMs: Long, onShowCode: () -> Unit, onTryNow: () -> Unit, onExport: () -> Unit): CloudCardsUi =
            if (state == null) {
                CloudCardsUi()
            } else {
                CloudCardsUi(
                    saveCode = CloudBackupPolicy.saveCodeCardDue(state.on, state.screenSeen, state.codeSaved),
                    failing = CloudBackupPolicy.failingCardDue(state.on, state.pendingSince, nowMs),
                    onShowCode = onShowCode,
                    onTryNow = onTryNow,
                    onExport = onExport,
                )
            }
    }
}

/** The cloud cards as items of Today's list (1.31): next to the welcome-back card, before the exercises. */
fun LazyListScope.cloudCards(ui: CloudCardsUi?) {
    if (ui == null) return
    if (ui.saveCode) {
        item(key = "cloud-save-code") {
            AdviceCard(
                Tone.INFO, Icons.Outlined.Info, CLOUD_TAG, SAVE_CODE_CARD, null, Modifier.testTag("cloud-save-code"),
                primaryAction = SHOW_CODE, onPrimary = ui.onShowCode,
            )
        }
    }
    if (ui.failing) {
        item(key = "cloud-failing") {
            AdviceCard(
                Tone.WARNING, Icons.Filled.WarningAmber, CLOUD_TAG, FAILING_CARD, null, Modifier.testTag("cloud-failing"),
                // A failure stays on this card, quietly: no message, no dialog.
                primaryAction = TRY_NOW, onPrimary = ui.onTryNow,
                secondaryAction = EXPORT_A_BACKUP_FILE, onSecondary = ui.onExport,
            )
        }
    }
}
