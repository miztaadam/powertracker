package com.powertracker.ui.cloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import com.powertracker.data.BackupService
import com.powertracker.data.cloud.CopyInfo
import com.powertracker.data.cloud.FindError
import com.powertracker.data.cloud.FindResult
import com.powertracker.data.cloud.FoundBackup
import com.powertracker.domain.cloud.CloudBackupPolicy
import com.powertracker.ui.components.PrimaryButton
import com.powertracker.ui.components.QuietButton
import com.powertracker.ui.components.SecondaryButton
import com.powertracker.ui.plan.PendingRestore
import com.powertracker.ui.plan.RestoreConfirmDialog
import com.powertracker.ui.theme.Space
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.launch

/*
 * Restoring a log from its recovery code (1.31), from the code screen at launch and from Settings, as
 * web/src/screens/cloud/RestoreFromCloudDialog.tsx does it. The code finds the backup and its summary; Restore is the
 * file restore's own question (RestoreConfirmDialog: the plan warning, or "Replace all data?"). Only once that restore
 * has succeeded does this phone take the code over; a Cancel, a refusal or a failure changes nothing of the cloud backup.
 */

const val RESTORE_TITLE = "Restore from cloud backup"
const val RECOVERY_CODE_LABEL = "Recovery code"
const val FIND_BACKUP = "Find backup"
const val RESTORE = "Restore"
const val CHOOSE_OLDER_COPY = "Choose an older copy"
const val NO_BACKUP_FOUND = "No backup found for this code. Check it and try again."
const val NEWEST_UNOPENABLE = "The newest copy can't be opened. Choose an older one."
const val UPDATE_TO_RESTORE = "Update Grit to restore this backup."
const val RESTORE_FAILED = "Couldn't restore the backup."
const val BACKUP_RESTORED = "Backup restored."

/** What a failed find says. A copy this code does not open is as good as no backup for it. */
fun findErrorText(error: FindError): String = when (error) {
    FindError.NO_BACKUP, FindError.CORRUPT -> NO_BACKUP_FOUND
    FindError.UNREACHABLE -> CLOUD_UNREACHABLE
    FindError.UPDATE_GRIT, FindError.TOO_NEW -> UPDATE_TO_RESTORE
}

/** "1 Dec 2026, 18:04": when a copy was saved, on the phone's clock. */
fun copyLabel(copy: CopyInfo, zone: ZoneId = ZoneId.systemDefault()): String {
    val date = Instant.ofEpochMilli(copy.savedAt).atZone(zone).toLocalDate()
    return "${date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault()))}, ${clockTime(copy.savedAt, zone)}"
}

/** "Backup from 1 Dec 2026, 18:04 · 142 workouts". */
fun summaryText(found: FoundBackup): String = "Backup from ${copyLabel(found.copy)} · ${CloudBackupPolicy.workoutsText(found.file.sessions.size)}"

private sealed interface Step {
    data object Code : Step
    data class Summary(val found: FoundBackup) : Step
    /** The copies to choose from, found with [code]. */
    data class Copies(val code: String, val copies: List<CopyInfo>) : Step
    data class Question(val found: FoundBackup, val pending: PendingRestore) : Step
    /** The restore is running: no dialog until it ends. */
    data object Restoring : Step
}

/**
 * Shown while it is composed. [onClose] gets true once the log was restored and the code adopted, false any other way.
 * One dialog at a time: the restore's question takes this one's place.
 */
@Composable
fun RestoreFromCloud(cloud: CloudControls, backup: BackupService, onClose: (restored: Boolean) -> Unit, now: () -> Long = System::currentTimeMillis) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step>(Step.Code) }
    var input by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    // One request or restore at a time: a second tap meanwhile does nothing.
    var busy by remember { mutableStateOf(false) }

    fun work(task: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                task()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                error = RESTORE_FAILED
            } finally {
                busy = false
            }
        }
    }

    /** The copy saved on [day] (the newest without one), then its summary. */
    fun find(code: String, day: String? = null) = work {
        when (val result = cloud.service.findBackup(code, day)) {
            is FindResult.Found -> step = Step.Summary(result.backup)
            is FindResult.Failed -> {
                // The newest copy cannot be opened: the older ones are offered instead.
                val older = result.copies.orEmpty().drop(1)
                if ((result.error == FindError.CORRUPT || result.error == FindError.TOO_NEW) && older.isNotEmpty()) {
                    step = Step.Copies(code, older)
                    error = if (result.error == FindError.CORRUPT) NEWEST_UNOPENABLE else UPDATE_TO_RESTORE
                } else {
                    error = findErrorText(result.error)
                }
            }
        }
    }

    fun offer(found: FoundBackup) = work {
        val losing = runCatching { backup.sidesLosingPlan(found.file) }.getOrDefault(emptyList())
        step = Step.Question(found, PendingRestore(found.file, losing))
    }

    fun restore(found: FoundBackup, pending: PendingRestore) {
        if (busy) return
        step = Step.Restoring
        // Started here, at the tap, and run by the cloud backup: the dialog may go (a rotation) and the restore with its
        // code's adoption still both happen. Only the answer is the dialog's.
        val done = cloud.restoreAndAdopt(backup, found, pending.file, now())
        work {
            if (!done.await()) {
                step = Step.Summary(found)
                error = RESTORE_FAILED
                return@work
            }
            onClose(true)
        }
    }

    val close = { onClose(false) }
    when (val s = step) {
        Step.Restoring -> Unit
        is Step.Question -> RestoreConfirmDialog(losing = s.pending.losing, onConfirm = { restore(s.found, s.pending) }, onCancel = close)
        Step.Code -> AlertDialog(
            onDismissRequest = close,
            title = { Text(RESTORE_TITLE) },
            text = {
                OutlinedTextField(
                    input, { input = it },
                    label = { Text(RECOVERY_CODE_LABEL) },
                    placeholder = { Text("GRIT-XXXXX-XXXXX-XXXXX-XXXXX-XXXXX", fontFamily = FontFamily.Monospace) },
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().testTag("recovery-code"),
                )
            },
            confirmButton = { PrimaryButton(FIND_BACKUP, { find(input) }, enabled = !busy, compact = true) },
            dismissButton = { QuietButton("Cancel", close) },
        )
        is Step.Summary -> AlertDialog(
            onDismissRequest = close,
            title = { Text(RESTORE_TITLE) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    Text(summaryText(s.found))
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { PrimaryButton(RESTORE, { offer(s.found) }, enabled = !busy, compact = true) },
            dismissButton = if (s.found.copies.size > 1) ({ QuietButton(CHOOSE_OLDER_COPY, { step = Step.Copies(s.found.code, s.found.copies) }) }) else null,
        )
        is Step.Copies -> AlertDialog(
            onDismissRequest = close,
            title = { Text(RESTORE_TITLE) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    for (copy in s.copies) {
                        SecondaryButton(copyLabel(copy), { find(s.code, copy.day) }, Modifier.fillMaxWidth(), enabled = !busy)
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { QuietButton("Cancel", close) },
        )
    }
}
