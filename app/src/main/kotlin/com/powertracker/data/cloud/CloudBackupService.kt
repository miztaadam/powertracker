package com.powertracker.data.cloud

import com.powertracker.data.Backup
import com.powertracker.data.BackupFile
import com.powertracker.data.BackupResult
import com.powertracker.data.BackupService
import com.powertracker.domain.cloud.CloudBackupPolicy
import com.powertracker.domain.cloud.RecoveryCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** [TOO_LARGE]: the server refused the log as over its size limit, which trying again will not change. */
enum class UploadOutcome { DISABLED, OFF, EMPTY, UNCHANGED, THROTTLED, UPLOADED, FAILED, TOO_LARGE, TAKEN_OVER, UPDATE_NEEDED }

enum class FindError { NO_BACKUP, UNREACHABLE, UPDATE_GRIT, TOO_NEW, CORRUPT }

/** A backup found by its code: its copies, and [copy] (one of them) decrypted into [text] and decoded into [file]. */
class FoundBackup(
    val code: String,
    val keys: CloudKeys,
    val copies: List<CopyInfo>,
    val copy: CopyInfo,
    val file: BackupFile,
    val text: String,
)

sealed interface FindResult {
    data class Found(val backup: FoundBackup) : FindResult
    /** [copies]: given only when no day was asked for and the newest copy cannot be opened, so an older one can be. */
    data class Failed(val error: FindError, val copies: List<CopyInfo>? = null) : FindResult
}

/**
 * Uploads the log when it has changed, in the order of docs/exec-plans/2026-12-04-cloud-backup.md, "Client upload
 * order", and finds and adopts a backup by its code: as web/src/cloud/uploader.ts and restoreFromCloud.ts do. A failure
 * never throws: it is kept in the state, for the Settings line and the 7-day card.
 *
 * [enabled] false is the tests' seam: nothing is uploaded and no cloud state is written.
 */
class CloudBackupService(
    private val backup: BackupService,
    val store: CloudStore,
    private val api: CloudApi,
    private val isNewUser: suspend () -> Boolean,
    private val enabled: Boolean,
    /** Runs the uploads, so a caller that goes away (a stopped worker) does not stop a run others are waiting for. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private class Run(val result: Deferred<UploadOutcome>, val force: Boolean)

    /** Guards [running] and [forcedNext]; held by [adoptRestoredCode] while it writes, so no run starts meanwhile. */
    private val gate = Mutex()
    private var running: Run? = null
    /** A forced run waiting for an unforced one to finish: forced callers meanwhile share it. */
    private var forcedNext: Deferred<UploadOutcome>? = null

    /**
     * Single-flight: a call made while a run is at work gets that run's result. A forced call (a finished session, Try
     * now) during an unforced run (which may be throttled) waits for it, then makes one forced run of its own.
     */
    suspend fun maybeUpload(force: Boolean, nowMs: Long): UploadOutcome {
        if (!enabled) return UploadOutcome.DISABLED
        return request(force, nowMs).await()
    }

    /** What is still to run, if anything (for tests, and for callers that must wait for it). */
    suspend fun uploadInFlight(): Deferred<UploadOutcome>? = gate.withLock { forcedNext ?: running?.result }

    private suspend fun request(force: Boolean, nowMs: Long): Deferred<UploadOutcome> = gate.withLock { requestLocked(force, nowMs) }

    private fun requestLocked(force: Boolean, nowMs: Long): Deferred<UploadOutcome> {
        val current = running ?: return start(force, nowMs)
        if (!force || current.force) return current.result
        forcedNext?.let { return it }
        return scope.async {
            current.result.join()
            gate.withLock { forcedNext = null }
            request(force, nowMs).await()
        }.also { forcedNext = it }
    }

    private fun start(force: Boolean, nowMs: Long): Deferred<UploadOutcome> {
        val result = CompletableDeferred<UploadOutcome>()
        running = Run(result, force)
        scope.async {
            var outcome = UploadOutcome.FAILED
            try {
                outcome = upload(force, nowMs)
            } catch (e: CancellationException) {
                outcome = UploadOutcome.FAILED
            } catch (e: Exception) {
                outcome = UploadOutcome.FAILED
            } finally {
                // Cleared before the result is given, so a caller woken by it finds no run at work. The result is given
                // whatever ended the run, an Error included, so no caller waits for ever.
                withContext(NonCancellable) { gate.withLock { running = null } }
                result.complete(outcome)
            }
        }
        return result
    }

    private suspend fun upload(force: Boolean, nowMs: Long): UploadOutcome {
        if (!store.current().on) return UploadOutcome.OFF
        val state = store.ensureCode()
        val keys = CloudCrypto.deriveKeys(state.code!!)
        val device = state.device!!
        val markPending = suspend { store.update { it.copy(pendingSince = it.pendingSince ?: nowMs) } }

        // A restored phone claims the code first, so its upload is not refused as another phone's.
        if (state.takeoverPending) {
            val claimed = api.takeOver(keys, device)
            // NOT_FOUND: the backup was deleted since the restore. There is nothing to claim; the upload below makes it
            // again, with this device as its current one.
            if (claimed is CloudResult.Failed && claimed.error != CloudError.NOT_FOUND) {
                markPending()
                if (claimed.error == CloudError.UPDATE_GRIT) {
                    store.update { it.copy(updateNeeded = true) }
                    return UploadOutcome.UPDATE_NEEDED
                }
                return UploadOutcome.FAILED
            }
            store.update { it.copy(takeoverPending = false) }
        }

        // Nothing to back up: nothing is due either, so no 7-day card.
        if (isNewUser()) {
            store.update { it.copy(pendingSince = null) }
            return UploadOutcome.EMPTY
        }

        val file = backup.export(nowMs)
        val hash = CloudCrypto.contentHash(Backup.encode(file.copy(exportedAt = 0)))
        // Unchanged, and saved within the last 180 days: nothing to send. A phone whose log never changes still sends it
        // after that, so the server's clean-up (730 days without an upload) never deletes a backup that is in use.
        if (hash == state.lastHash && !CloudBackupPolicy.refreshDue(state.lastSuccessAt, nowMs)) {
            store.update { it.copy(pendingSince = null) }
            return UploadOutcome.UNCHANGED
        }

        markPending()
        if (!CloudBackupPolicy.uploadNow(force, state.lastAttemptAt, nowMs)) return UploadOutcome.THROTTLED

        store.update { it.copy(lastAttemptAt = nowMs) }
        return when (val answer = api.upload(keys, device, CloudCrypto.seal(keys, Backup.encode(file)))) {
            is CloudResult.Ok -> {
                store.update { it.copy(lastHash = hash, lastSuccessAt = answer.value.savedAt, pendingSince = null, updateNeeded = false) }
                UploadOutcome.UPLOADED
            }
            is CloudResult.Failed -> when (answer.error) {
                CloudError.TAKEN_OVER -> {
                    store.startNewCode(nowMs, takenOver = true)
                    UploadOutcome.TAKEN_OVER
                }
                CloudError.UPDATE_GRIT -> {
                    store.update { it.copy(updateNeeded = true) }
                    UploadOutcome.UPDATE_NEEDED
                }
                CloudError.TOO_LARGE -> UploadOutcome.TOO_LARGE
                else -> UploadOutcome.FAILED
            }
        }
    }

    /**
     * The backup the typed code unlocks: its copies, and the copy saved on [day] (the newest when no day is given),
     * decrypted and decoded. A code that is not well formed asks nothing of the server. When no day was given and the
     * newest copy cannot be opened (CORRUPT or TOO_NEW), the failure carries the copies, so an older one can be chosen.
     */
    suspend fun findBackup(input: String, day: String? = null): FindResult {
        // Spaces, tabs, line breaks, no-break spaces and byte-order marks come with a code pasted from a message.
        val code = RecoveryCode.normalize(input.filterNot { it.isWhitespace() || it == '﻿' })
            ?: return FindResult.Failed(FindError.NO_BACKUP)
        val keys = CloudCrypto.deriveKeys(code)

        val copies = when (val listed = api.list(keys)) {
            is CloudResult.Ok -> listed.value
            is CloudResult.Failed -> return FindResult.Failed(
                when (listed.error) {
                    CloudError.NOT_FOUND -> FindError.NO_BACKUP
                    CloudError.UPDATE_GRIT -> FindError.UPDATE_GRIT
                    else -> FindError.UNREACHABLE
                },
            )
        }
        // No copy (or none on that day): there is nothing to restore.
        val copy = (if (day == null) copies.firstOrNull() else copies.firstOrNull { it.day == day })
            ?: return FindResult.Failed(FindError.NO_BACKUP)

        val envelope = when (val downloaded = api.download(keys, copy.day)) {
            is CloudResult.Ok -> downloaded.value
            is CloudResult.Failed -> return FindResult.Failed(
                if (downloaded.error == CloudError.UPDATE_GRIT) FindError.UPDATE_GRIT else FindError.UNREACHABLE,
            )
        }
        // The newest copy cannot be opened: the older ones may still be.
        fun unopenable(error: FindError) = FindResult.Failed(error, if (day == null) copies else null)
        val text = try {
            CloudCrypto.open(keys, envelope)
        } catch (e: CloudDecryptException) {
            // Not locked with this code, or damaged.
            return unopenable(FindError.CORRUPT)
        }
        return when (val decoded = Backup.decode(text)) {
            is BackupResult.Ok -> FindResult.Found(FoundBackup(code, keys, copies, copy, decoded.file, text))
            is BackupResult.TooNew -> unopenable(FindError.TOO_NEW)
            is BackupResult.Corrupt -> unopenable(FindError.CORRUPT)
        }
    }

    /**
     * Called once [BackupService.restore] has restored [found]: this phone now backs up with that code. It claims the
     * code before its first upload, and uploads the restored log once under this device. The forced run is started,
     * not awaited; it is returned for those who want its outcome.
     */
    suspend fun adoptRestoredCode(found: FoundBackup, nowMs: Long): Deferred<UploadOutcome> {
        // A run that started before the restore would write its answer over the adopted code: let it finish first,
        // and any run that starts meanwhile. The state is written holding the gate, so no run starts while it is.
        while (true) {
            val busy = gate.withLock {
                val busy = forcedNext ?: running?.result
                if (busy == null) {
                    store.ensureCode() // the device id, when this phone has none yet
                    store.update {
                        it.copy(
                            code = found.code,
                            takeoverPending = true,
                            codeSaved = true,
                            screenSeen = true,
                            takenOver = false,
                            lastHash = null,
                            lastSuccessAt = found.copy.savedAt,
                            pendingSince = null,
                        )
                    }
                }
                busy
            } ?: break
            busy.join()
        }
        if (!enabled) return CompletableDeferred(UploadOutcome.DISABLED)
        return request(force = true, nowMs = nowMs)
    }
}
