package com.powertracker.data.cloud

import com.powertracker.data.Backup
import com.powertracker.data.cloud.CloudPhones.Companion.MINUTE
import com.powertracker.data.cloud.CloudPhones.Companion.T0
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The upload order (web `uploader.test.ts`), against the server's rules on a local server. */
@RunWith(RobolectricTestRunner::class)
class CloudBackupServiceTest {
    @get:Rule
    val phones = CloudPhones()
    private val server get() = phones.server

    @Test
    fun cloudUploadEmptyLogUploadsNothing() = runBlocking {
        val p = phones.phone()
        assertEquals(UploadOutcome.EMPTY, p.cloud.maybeUpload(force = true, nowMs = T0))
        assertEquals(emptyList<FakeBackupServer.Call>(), server.calls)
        assertNull(p.state().lastHash)

        // An upload that was due (the switch turned on, say) is not due for an empty log: no 7-day card for it.
        p.store.update { it.copy(pendingSince = T0 - 8 * 24 * 60 * MINUTE) }
        assertEquals(UploadOutcome.EMPTY, p.cloud.maybeUpload(force = true, nowMs = T0))
        assertNull(p.state().pendingSince)
    }

    @Test
    fun cloudUploadUnchangedNoRequest() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-12-01")
        assertEquals(UploadOutcome.UPLOADED, p.cloud.maybeUpload(true, T0))
        assertEquals(1, server.calls.size)

        p.store.update { it.copy(pendingSince = T0 + MINUTE) }
        assertEquals(UploadOutcome.UNCHANGED, p.cloud.maybeUpload(true, T0 + 2 * MINUTE))
        assertEquals(1, server.calls.size)
        val state = p.state()
        assertNull(state.pendingSince)
        assertEquals(T0, state.lastAttemptAt)
    }

    @Test
    fun cloudUploadUnchangedButLastSaveOver180DaysAgoUploadsAnyway() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-12-01")
        assertEquals(UploadOutcome.UPLOADED, p.cloud.maybeUpload(false, T0))
        val days180 = 180L * 24 * 60 * MINUTE
        // 180 days on, the same log: nothing to send yet.
        server.now = T0 + days180
        assertEquals(UploadOutcome.UNCHANGED, p.cloud.maybeUpload(false, T0 + days180))
        assertEquals(1, server.uploads().size)
        // Past 180 days: sent again, so the clean-up (730 days without an upload) never reaches a phone left idle.
        server.now = T0 + days180 + 1
        assertEquals(UploadOutcome.UPLOADED, p.cloud.maybeUpload(false, T0 + days180 + 1))
        assertEquals(2, server.uploads().size)
        assertEquals(T0 + days180 + 1, p.state().lastSuccessAt)
        // And then not again until the log changes or another 180 days pass.
        assertEquals(UploadOutcome.UNCHANGED, p.cloud.maybeUpload(true, T0 + days180 + 2))
    }

    @Test
    fun cloudUploadThrottledWithinTheHourUnlessForced() = runBlocking {
        val p = phones.phone()
        server.now = T0
        p.addSession("2026-12-01")
        assertEquals(UploadOutcome.UPLOADED, p.cloud.maybeUpload(false, T0))

        p.addSession("2026-12-02")
        assertEquals(UploadOutcome.THROTTLED, p.cloud.maybeUpload(false, T0 + 30 * MINUTE))
        assertEquals(1, server.uploads().size)
        var state = p.state()
        assertEquals(T0 + 30 * MINUTE, state.pendingSince)
        assertEquals(T0, state.lastAttemptAt)

        server.now = T0 + 31 * MINUTE
        assertEquals(UploadOutcome.UPLOADED, p.cloud.maybeUpload(true, T0 + 31 * MINUTE))
        assertEquals(2, server.uploads().size)

        p.addSession("2026-12-03")
        assertEquals(UploadOutcome.THROTTLED, p.cloud.maybeUpload(false, T0 + 90 * MINUTE))
        server.now = T0 + 92 * MINUTE
        assertEquals(UploadOutcome.UPLOADED, p.cloud.maybeUpload(false, T0 + 92 * MINUTE))
        assertEquals(3, server.uploads().size)
        state = p.state()
        assertEquals(T0 + 92 * MINUTE, state.lastAttemptAt)
    }

    @Test
    fun cloudUploadSuccessSetsStateAndClearsPending() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-12-01")
        p.store.update { it.copy(updateNeeded = true, pendingSince = T0 - 5 * MINUTE) }
        server.now = T0 + 7
        assertEquals(UploadOutcome.UPLOADED, p.cloud.maybeUpload(true, T0))

        val state = p.state()
        assertEquals(p.hash(T0), state.lastHash)
        assertEquals(T0 + 7, state.lastSuccessAt) // the server's savedAt
        assertEquals(T0, state.lastAttemptAt)
        assertNull(state.pendingSince)
        assertFalse(state.updateNeeded)
        val keys = CloudCrypto.deriveKeys(state.code!!)
        assertEquals(listOf(FakeBackupServer.Call("upload", state.device, keys.backupId, null)), server.uploads())

        // What was uploaded is this log, with the real exportedAt, locked with this phone's code.
        val envelope = (server.api().download(keys, null) as CloudResult.Ok).value
        assertEquals(Backup.encode(p.backup.export(T0)), CloudCrypto.open(keys, envelope))
    }

    @Test
    fun cloudUploadFailureKeepsPendingSince() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-12-01")
        server.up = false
        assertEquals(UploadOutcome.FAILED, p.cloud.maybeUpload(true, T0))
        assertEquals(UploadOutcome.FAILED, p.cloud.maybeUpload(true, T0 + 5 * MINUTE))
        var state = p.state()
        assertEquals(T0, state.pendingSince)
        assertEquals(T0 + 5 * MINUTE, state.lastAttemptAt)
        assertNull(state.lastHash)
        assertNull(state.lastSuccessAt)

        // Any other answer is a failure too, and keeps the first pending time.
        server.up = true
        server.answer = { FakeBackupServer.Answer(429, "application/json", """{"error":"RATE_LIMITED"}""".toByteArray()) }
        assertEquals(UploadOutcome.FAILED, p.cloud.maybeUpload(true, T0 + 10 * MINUTE))
        state = p.state()
        assertEquals(T0, state.pendingSince)
        assertFalse(state.updateNeeded)

        // Too large: an outcome of its own (trying again will not change it), still pending, so the 7-day card comes.
        server.answer = { FakeBackupServer.Answer(413, "application/json", """{"error":"TOO_LARGE"}""".toByteArray()) }
        assertEquals(UploadOutcome.TOO_LARGE, p.cloud.maybeUpload(true, T0 + 15 * MINUTE))
        assertEquals(T0, p.state().pendingSince)
    }

    @Test
    fun cloudUploadTakenOverStartsNewCodeWithLead() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-12-01")
        assertEquals(UploadOutcome.UPLOADED, p.cloud.maybeUpload(true, T0))
        p.store.update { it.copy(screenSeen = true, codeSaved = true) }
        val before = p.state()

        // Another phone restored with this code and claimed it.
        assertEquals(CloudResult.Ok(Unit), server.api().takeOver(CloudCrypto.deriveKeys(before.code!!), "another-phone"))

        p.addSession("2026-12-02")
        assertEquals(UploadOutcome.TAKEN_OVER, p.cloud.maybeUpload(true, T0 + MINUTE))
        val after = p.state()
        assertNotEquals(before.code, after.code)
        assertTrue(after.code!!.matches(Regex("^[0-9A-HJKMNP-TV-Z]{25}$")))
        assertEquals(before.device, after.device)
        assertTrue(after.takenOver)
        assertFalse(after.screenSeen)
        assertFalse(after.codeSaved)
        assertNull(after.lastHash)
        assertNull(after.lastSuccessAt)
        assertEquals(T0 + MINUTE, after.pendingSince)
        assertFalse(after.takeoverPending)

        // The next upload goes under the new code.
        server.now = T0 + 2 * MINUTE
        assertEquals(UploadOutcome.UPLOADED, p.cloud.maybeUpload(true, T0 + 2 * MINUTE))
        assertEquals(CloudCrypto.deriveKeys(after.code!!).backupId, server.uploads().last().id)
    }

    @Test
    fun cloudUploadUpdateGritSetsFlag() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-12-01")
        server.answer = { FakeBackupServer.Answer(426, "application/json", """{"error":"UPDATE_GRIT"}""".toByteArray()) }
        assertEquals(UploadOutcome.UPDATE_NEEDED, p.cloud.maybeUpload(true, T0))
        val state = p.state()
        assertTrue(state.updateNeeded)
        assertEquals(T0, state.pendingSince)
        assertNull(state.lastHash)
    }

    @Test
    fun cloudTakeoverPendingClaimsBeforeUpload() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-12-01")
        p.store.ensureCode()
        p.store.update { it.copy(takeoverPending = true) }

        server.answer = { FakeBackupServer.Answer(500, "application/json", """{"error":"SERVER_ERROR"}""".toByteArray()) }
        assertEquals(UploadOutcome.FAILED, p.cloud.maybeUpload(true, T0))
        assertEquals(listOf("takeover"), server.ops())
        var state = p.state()
        assertEquals(T0, state.pendingSince)
        assertTrue(state.takeoverPending)
        assertNull(state.lastAttemptAt)

        // A server that asks for a newer Grit: the flag is set, still no upload, and the first pending time is kept.
        server.answer = { FakeBackupServer.Answer(426, "application/json", """{"error":"UPDATE_GRIT"}""".toByteArray()) }
        assertEquals(UploadOutcome.UPDATE_NEEDED, p.cloud.maybeUpload(true, T0 + MINUTE))
        assertEquals(listOf("takeover", "takeover"), server.ops())
        state = p.state()
        assertTrue(state.updateNeeded)
        assertEquals(T0, state.pendingSince)
        assertTrue(state.takeoverPending)
    }

    @Test
    fun cloudTakeoverPendingNotFoundUploadsAnyway() = runBlocking {
        // Restored from a backup that was deleted since: the claim finds nothing, and the upload makes the backup again.
        val p = phones.phone()
        p.addSession("2026-12-01")
        val state = p.store.ensureCode()
        p.store.update { it.copy(takeoverPending = true) }
        server.now = T0

        assertEquals(UploadOutcome.UPLOADED, p.cloud.maybeUpload(false, T0))
        val keys = CloudCrypto.deriveKeys(state.code!!)
        assertEquals(
            listOf(
                FakeBackupServer.Call("takeover", state.device, keys.backupId, null),
                FakeBackupServer.Call("upload", state.device, keys.backupId, null),
            ),
            server.calls.toList(),
        )
        val after = p.state()
        assertFalse(after.takeoverPending)
        assertNull(after.pendingSince)
        assertEquals(state.code, after.code)

        // This phone is the backup's current device: its next upload is accepted.
        p.addSession("2026-12-02")
        server.now = T0 + 61 * MINUTE
        assertEquals(UploadOutcome.UPLOADED, p.cloud.maybeUpload(false, T0 + 61 * MINUTE))
    }

    @Test
    fun cloudUploadConcurrentCallsUploadOnce() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-12-01")
        val release = CountDownLatch(1)
        server.hold = release
        val first = async(start = CoroutineStart.UNDISPATCHED) { p.cloud.maybeUpload(true, T0) }
        server.awaitCalls(1)
        val second = async(start = CoroutineStart.UNDISPATCHED) { p.cloud.maybeUpload(true, T0) }
        val third = async(start = CoroutineStart.UNDISPATCHED) { p.cloud.maybeUpload(false, T0) }
        server.hold = null
        release.countDown()
        assertEquals(List(3) { UploadOutcome.UPLOADED }, awaitAll(first, second, third))
        assertEquals(1, server.uploads().size)
        assertNull(p.cloud.uploadInFlight())

        // Once it has finished, the next call runs on its own.
        assertEquals(UploadOutcome.UNCHANGED, p.cloud.maybeUpload(true, T0 + MINUTE))
    }

    @Test
    fun cloudUploadForcedDuringUnforcedRunRunsForcedAfter() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-12-01")
        server.now = T0
        val release = CountDownLatch(1)
        server.hold = release
        val unforced = async(start = CoroutineStart.UNDISPATCHED) { p.cloud.maybeUpload(false, T0) }
        server.awaitCalls(1)

        // A session is finished while the launch run is uploading: its forced run is not lost in the unforced one.
        p.addSession("2026-12-02")
        val forced = async(start = CoroutineStart.UNDISPATCHED) { p.cloud.maybeUpload(true, T0 + MINUTE) }
        val forcedToo = async(start = CoroutineStart.UNDISPATCHED) { p.cloud.maybeUpload(true, T0 + MINUTE) }
        val unforcedToo = async(start = CoroutineStart.UNDISPATCHED) { p.cloud.maybeUpload(false, T0 + MINUTE) }
        Thread.sleep(50)
        assertEquals(1, server.calls.size) // the forced run waits for the running one
        server.now = T0 + MINUTE
        server.hold = null
        release.countDown()

        assertEquals(UploadOutcome.UPLOADED, unforced.await())
        assertEquals(UploadOutcome.UPLOADED, unforcedToo.await()) // the running run's result
        assertEquals(UploadOutcome.UPLOADED, forced.await())
        assertEquals(UploadOutcome.UPLOADED, forcedToo.await())
        assertEquals(2, server.uploads().size) // one chained forced run, shared
        assertEquals(p.hash(T0), p.state().lastHash)
        assertNull(p.cloud.uploadInFlight())

        // The forced run held the second session: within the hour, nothing is left to upload.
        assertEquals(UploadOutcome.UNCHANGED, p.cloud.maybeUpload(false, T0 + 2 * MINUTE))
    }

    @Test
    fun cloudUploadDisabledSeamNoRequest() = runBlocking {
        val p = phones.phone(enabled = false)
        p.addSession("2026-12-01")
        assertEquals(UploadOutcome.DISABLED, p.cloud.maybeUpload(true, T0))
        assertEquals(emptyList<FakeBackupServer.Call>(), server.calls)
        assertEquals(CloudState(), p.state())
        assertTrue(p.prefs.data.first().asMap().isEmpty())
    }

    @Test
    fun cloudUploadOffNoRequest() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-12-01")
        p.store.update { it.copy(on = false, takeoverPending = true) }
        assertEquals(UploadOutcome.OFF, p.cloud.maybeUpload(true, T0))
        assertEquals(emptyList<FakeBackupServer.Call>(), server.calls)
        assertNull(p.state().pendingSince)
    }

    @Test
    fun cloudUploadTakeoverPendingClaimsEvenWhenUnchangedOrThrottled() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-12-01")
        server.now = T0
        assertEquals(UploadOutcome.UPLOADED, p.cloud.maybeUpload(false, T0))

        // Unchanged: the claim is still made.
        p.store.update { it.copy(takeoverPending = true) }
        assertEquals(UploadOutcome.UNCHANGED, p.cloud.maybeUpload(false, T0 + MINUTE))
        assertEquals(listOf("upload", "takeover"), server.ops())
        assertFalse(p.state().takeoverPending)

        // Throttled: the claim is still made, the upload waits.
        p.addSession("2026-12-02")
        p.store.update { it.copy(takeoverPending = true) }
        assertEquals(UploadOutcome.THROTTLED, p.cloud.maybeUpload(false, T0 + 2 * MINUTE))
        assertEquals(listOf("upload", "takeover", "takeover"), server.ops())
        val state = p.state()
        assertFalse(state.takeoverPending)
        assertEquals(T0 + 2 * MINUTE, state.pendingSince)
    }

    /**
     * A run that dies of an Error (not an Exception) still answers: FAILED, and the next run starts. BackupService is
     * final, so the Error comes from the empty-log check, which runs in the same try as the export.
     */
    @Test
    fun cloudUploadErrorInTheRunStillAnswersFailed() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-12-01")
        var dies = true
        val cloud = CloudBackupService(
            p.backup, p.store, server.api(),
            isNewUser = { if (dies) throw Error("broken") else false },
            enabled = true, scope = p.scope,
        )
        assertEquals(UploadOutcome.FAILED, withTimeout(5_000) { cloud.maybeUpload(true, T0) })
        assertNull(cloud.uploadInFlight())
        dies = false
        assertEquals(UploadOutcome.UPLOADED, withTimeout(5_000) { cloud.maybeUpload(true, T0) })
    }
}
