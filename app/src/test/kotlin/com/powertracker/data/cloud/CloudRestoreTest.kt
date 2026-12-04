package com.powertracker.data.cloud

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.powertracker.data.Backup
import com.powertracker.data.BackupService
import com.powertracker.data.SettingsRepository
import com.powertracker.data.cloud.CloudPhones.Companion.DAY
import com.powertracker.data.cloud.CloudPhones.Companion.T0
import com.powertracker.data.db.AppDatabase
import com.powertracker.domain.cloud.RecoveryCode
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Finding a backup by its code, and taking the code over after the restore (web `restoreFromCloud.test.ts`). */
@RunWith(RobolectricTestRunner::class)
class CloudRestoreTest {
    @get:Rule
    val phones = CloudPhones()
    private val server get() = phones.server

    /** Phone A: one more session before each upload, one upload on each of the given days (from T0). */
    private suspend fun phoneA(days: List<Int> = listOf(0)): Pair<CloudPhones.Phone, String> {
        val a = phones.phone()
        for ((i, d) in days.withIndex()) {
            a.addSession("2026-11-${10 + i}")
            server.now = T0 + d * DAY
            assertEquals(UploadOutcome.UPLOADED, a.cloud.maybeUpload(true, T0 + d * DAY))
        }
        return a to a.state().code!!
    }

    private suspend fun CloudPhones.Phone.found(input: String, day: String? = null): FoundBackup =
        when (val r = cloud.findBackup(input, day)) {
            is FindResult.Found -> r.backup
            is FindResult.Failed -> throw AssertionError("findBackup failed: ${r.error}")
        }

    private fun failed(error: FindError) = FindResult.Failed(error)
    private fun FindResult.errorOf(): FindError? = (this as? FindResult.Failed)?.error
    private fun dayOf(ms: Long) = FakeBackupServer.utcDay(ms)

    /** A backup file of the given version, sealed and uploaded under a new code. */
    private suspend fun sealedUnderNewCode(text: String): String {
        val code = CloudCrypto.newCode()
        val keys = CloudCrypto.deriveKeys(code)
        assertTrue(server.api().upload(keys, "some-phone", CloudCrypto.seal(keys, text)) is CloudResult.Ok)
        return code
    }

    private suspend fun versionNine(p: CloudPhones.Phone): String {
        val json = Json.parseToJsonElement(Backup.encode(p.backup.export(T0))).jsonObject
        return JsonObject(json + ("version" to JsonPrimitive(9))).toString()
    }

    @Test
    fun findBackupMalformedCodeNoRequest() = runBlocking {
        val b = phones.phone()
        for (input in listOf("", "   ", "GRIT-12345", "not a code at all", "GRIT-ILOU0-00000-00000-00000-00000-00000-0")) {
            assertEquals(input, failed(FindError.NO_BACKUP), b.cloud.findBackup(input))
        }
        assertEquals(emptyList<FakeBackupServer.Call>(), server.calls)

        // A real code with a tab, a newline and a no-break space inside it (pasted from a message) is found.
        val (_, code) = phoneA()
        val shown = RecoveryCode.display(code)
        val messy = "${shown.take(7)}\t${shown.substring(7, 15)}\n${shown.substring(15, 24)} ${shown.substring(24)}﻿"
        assertEquals(code, b.found(messy).code)
    }

    @Test
    fun findBackup404NoBackup() = runBlocking {
        val b = phones.phone()
        assertEquals(failed(FindError.NO_BACKUP), b.cloud.findBackup(RecoveryCode.display(CloudCrypto.newCode())))
        assertEquals(listOf("list"), server.ops())

        server.up = false
        assertEquals(failed(FindError.UNREACHABLE), b.cloud.findBackup(RecoveryCode.display(CloudCrypto.newCode())))
    }

    @Test
    fun findBackupNewestDecryptsAndDecodes() = runBlocking {
        val (a, code) = phoneA(listOf(0, 1, 2))
        server.calls.clear()
        val f = phones.phone().found(RecoveryCode.display(code))
        assertEquals(listOf("list", "download"), server.ops())
        assertEquals(code, f.code)
        assertEquals(CloudCrypto.deriveKeys(code).backupId, f.keys.backupId)
        assertEquals(listOf(2, 1, 0).map { dayOf(T0 + it * DAY) }, f.copies.map { it.day })
        assertEquals(f.copies[0], f.copy)
        assertEquals(T0 + 2 * DAY, f.copy.savedAt)
        assertEquals(Backup.encode(a.backup.export(T0 + 2 * DAY)), f.text)
        assertEquals(3, f.file.sessions.size)
    }

    @Test
    fun findBackupOlderDay() = runBlocking {
        val (_, code) = phoneA(listOf(0, 1, 2))
        val b = phones.phone()
        val day = dayOf(T0)
        server.calls.clear()
        val f = b.found(code, day)
        assertEquals(listOf("list" to null, "download" to day), server.calls.map { it.op to it.copy })
        assertEquals(f.copies[2], f.copy)
        assertEquals(T0, f.copy.savedAt)
        assertEquals(1, f.file.sessions.size)
        assertEquals(3, f.copies.size)

        // A day that is not one of the copies finds nothing, without downloading.
        server.calls.clear()
        assertEquals(failed(FindError.NO_BACKUP), b.cloud.findBackup(code, "2001-01-01"))
        assertEquals(listOf("list"), server.ops())
    }

    @Test
    fun findBackupNoCopiesNoBackup() = runBlocking {
        // A backup whose copies are all gone (an empty manifest) has nothing to restore.
        val code = CloudCrypto.newCode()
        server.answer = { op -> if (op == "list") FakeBackupServer.Answer(200, "application/json", """{"copies":[]}""".toByteArray()) else null }
        assertEquals(failed(FindError.NO_BACKUP), phones.phone().cloud.findBackup(code))
        assertEquals(listOf("list"), server.ops())
    }

    @Test
    fun findBackupTooNew() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-11-10")
        val code = sealedUnderNewCode(versionNine(p))
        // The copies come with the answer, so an older one can be chosen.
        val r = p.cloud.findBackup(code) as FindResult.Failed
        assertEquals(FindError.TOO_NEW, r.error)
        assertEquals(listOf(dayOf(server.now)), r.copies?.map { it.day })
        assertEquals(listOf("upload", "list", "download"), server.ops())
        // A copy chosen by its day that cannot be opened: just the error.
        assertEquals(failed(FindError.TOO_NEW), p.cloud.findBackup(code, dayOf(server.now)))
    }

    @Test
    fun findBackupWrongKeyEnvelopeCorrupt() = runBlocking {
        val p = phones.phone()
        p.addSession("2026-11-10")
        val code = CloudCrypto.newCode()
        val other = CloudCrypto.deriveKeys(CloudCrypto.newCode())
        // Stored under this code's id, but locked with another code's key.
        val envelope = CloudCrypto.seal(other, Backup.encode(p.backup.export(T0)))
        assertTrue(server.api().upload(CloudCrypto.deriveKeys(code), "some-phone", envelope) is CloudResult.Ok)
        assertEquals(FindError.CORRUPT, p.cloud.findBackup(code).errorOf())

        // Unlocked, but not a backup.
        assertEquals(FindError.CORRUPT, p.cloud.findBackup(sealedUnderNewCode("""{"version":8}""")).errorOf())
    }

    @Test
    fun findBackupNewestUnopenableGivesTheCopiesOlderOneStillRestores() = runBlocking {
        val (a, code) = phoneA(listOf(0, 1))
        val keys = CloudCrypto.deriveKeys(code)
        // The newest copy, a day later, is damaged.
        server.now = T0 + 2 * DAY
        val damaged = CloudCrypto.seal(CloudCrypto.deriveKeys(CloudCrypto.newCode()), "not this code")
        assertTrue(server.api().upload(keys, a.state().device!!, damaged) is CloudResult.Ok)
        val days = listOf(2, 1, 0).map { dayOf(T0 + it * DAY) }

        val b = phones.phone()
        val r = b.cloud.findBackup(code) as FindResult.Failed
        assertEquals(FindError.CORRUPT, r.error)
        assertEquals(days, r.copies?.map { it.day })
        // An older copy is found and opens.
        assertEquals(2, b.found(code, days[1]).file.sessions.size)
        // Other errors come without copies.
        server.up = false
        assertEquals(failed(FindError.UNREACHABLE), b.cloud.findBackup(code))
    }

    @Test
    fun cloudRestoreRefusedKeepsState() = runBlocking {
        val b = phones.phone()
        b.addSession("2026-12-01")
        b.store.ensureCode()
        val before = b.state()

        val p = phones.phone()
        p.addSession("2026-11-10")
        val code = sealedUnderNewCode(versionNine(p))
        server.calls.clear()

        assertEquals(FindError.TOO_NEW, b.cloud.findBackup(code).errorOf())
        assertEquals(before, b.state())
        assertFalse(server.ops().contains("takeover"))
        assertFalse(server.ops().contains("upload"))
    }

    @Test
    fun adoptRestoredCodeSetsStateAndClaims() = runBlocking {
        val (a, aCode) = phoneA(listOf(0, 1))
        val aDevice = a.state().device

        // Phone B has its own code and backup, and a change not yet uploaded; it restores phone A's backup.
        val b = phones.phone()
        b.addSession("2026-12-01")
        server.now = T0 + DAY
        assertEquals(UploadOutcome.UPLOADED, b.cloud.maybeUpload(true, T0 + DAY))
        b.store.update { it.copy(pendingSince = T0 + DAY + 1, takenOver = true) }
        val own = b.state()
        assertNotNull(own.lastHash)
        assertNotNull(own.pendingSince)

        val f = b.found(RecoveryCode.display(aCode))
        b.backup.restore(f.file)
        server.calls.clear()
        server.now = T0 + 3 * DAY
        val release = CountDownLatch(1)
        server.hold = release
        val forced = b.cloud.adoptRestoredCode(f, T0 + 3 * DAY)

        // Set at once, before the forced run has answered.
        assertEquals(
            own.copy(
                code = aCode,
                takeoverPending = true,
                codeSaved = true,
                screenSeen = true,
                takenOver = false,
                lastHash = null,
                lastSuccessAt = f.copy.savedAt,
                pendingSince = null,
            ),
            b.state(),
        )

        server.hold = null
        release.countDown()
        assertEquals(UploadOutcome.UPLOADED, forced.await())
        assertEquals(
            listOf(
                Triple("takeover", own.device, f.keys.backupId),
                Triple("upload", own.device, f.keys.backupId),
            ),
            server.calls.map { Triple(it.op, it.device, it.id) },
        )
        val state = b.state()
        assertFalse(state.takeoverPending)
        assertEquals(T0 + 3 * DAY, state.lastSuccessAt)
        assertNull(state.pendingSince)
        assertNotNull(state.lastHash)

        // The uploaded copy is the restored log.
        val latest = b.found(aCode)
        assertEquals(T0 + 3 * DAY, latest.copy.savedAt)
        assertEquals(f.file.sessions, latest.file.sessions)

        // Phone A is now taken over: its next upload starts a new code.
        a.addSession("2026-12-02")
        server.now = T0 + 4 * DAY
        assertEquals(UploadOutcome.TAKEN_OVER, a.cloud.maybeUpload(true, T0 + 4 * DAY))
        assertEquals(aDevice, a.state().device)
    }

    @Test
    fun adoptRestoredCodeOfflineThenLaterClaimsBeforeUploading() = runBlocking {
        val (_, aCode) = phoneA()
        val b = phones.phone()
        val f = b.found(aCode)
        b.backup.restore(f.file)

        server.calls.clear()
        server.up = false
        assertEquals(UploadOutcome.FAILED, b.cloud.adoptRestoredCode(f, T0 + DAY).await())
        var state = b.state()
        assertEquals(aCode, state.code)
        assertNotNull(state.device)
        assertTrue(state.takeoverPending)
        assertEquals(T0 + DAY, state.pendingSince)
        assertEquals(T0, state.lastSuccessAt)
        assertEquals(listOf<String>(), server.ops()) // no network: nothing reached the server

        // Back online, a later ordinary run claims first, then uploads once.
        server.up = true
        server.now = T0 + 2 * DAY
        assertEquals(UploadOutcome.UPLOADED, b.cloud.maybeUpload(false, T0 + 2 * DAY))
        assertEquals(listOf("takeover" to state.device, "upload" to state.device), server.calls.map { it.op to it.device })
        state = b.state()
        assertFalse(state.takeoverPending)
        assertNull(state.pendingSince)
        assertEquals(T0 + 2 * DAY, state.lastSuccessAt)
    }

    @Test
    fun adoptRestoredCodeWaitsForInFlightUpload() = runBlocking {
        val (_, aCode) = phoneA()

        // Phone B backs up under its own code X, which a third phone then takes over.
        val b = phones.phone()
        b.addSession("2026-12-01")
        assertEquals(UploadOutcome.UPLOADED, b.cloud.maybeUpload(true, T0))
        val own = b.state()
        assertTrue(server.api().takeOver(CloudCrypto.deriveKeys(own.code!!), "a-third-phone") is CloudResult.Ok)

        // B's next upload is held open: it will answer TAKEN_OVER.
        val release = CountDownLatch(1)
        server.hold = release
        b.addSession("2026-12-02")
        server.calls.clear()
        val running = async(start = CoroutineStart.UNDISPATCHED) { b.cloud.maybeUpload(true, T0 + DAY) }
        server.awaitCalls(1)

        // Meanwhile B restores A's backup and adopts its code.
        server.hold = null
        val f = b.found(aCode)
        b.backup.restore(f.file)
        server.calls.clear()
        val adopting = async(kotlinx.coroutines.Dispatchers.IO) { b.cloud.adoptRestoredCode(f, T0 + DAY) }
        Thread.sleep(100)
        assertFalse(adopting.isCompleted) // it waits for the running upload
        assertEquals(own.code, b.state().code)

        // The adopt's own run cannot claim yet (the server is busy), so the claim stays pending.
        server.answer = { op -> if (op == "takeover") FakeBackupServer.Answer(500, "application/json", """{"error":"SERVER_ERROR"}""".toByteArray()) else null }
        release.countDown()
        assertEquals(UploadOutcome.TAKEN_OVER, running.await())
        assertEquals(UploadOutcome.FAILED, adopting.await().await())
        var state = b.state()
        assertEquals(aCode, state.code)
        assertTrue(state.takeoverPending)
        assertFalse(state.takenOver)
        assertTrue(state.codeSaved)
        // (The held upload was counted before the restore.) Only the adopt's claim followed, under the restored code.
        assertEquals(listOf("takeover" to f.keys.backupId), server.calls.map { it.op to it.id })

        // The next run claims the restored code, then uploads under it.
        server.answer = null
        server.calls.clear()
        server.now = T0 + 2 * DAY
        assertEquals(UploadOutcome.UPLOADED, b.cloud.maybeUpload(false, T0 + 2 * DAY))
        assertEquals(
            listOf(Triple("takeover", f.keys.backupId, own.device), Triple("upload", f.keys.backupId, own.device)),
            server.calls.map { Triple(it.op, it.id, it.device) },
        )
        state = b.state()
        assertEquals(aCode, state.code)
        assertFalse(state.takeoverPending)
    }

    @Test
    fun fileRestoreKeepsCloudState() = runBlocking {
        // In the app the cloud state shares the settings store; a backup file never carries it, and a restore keeps it.
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsRepository(context)
        val db = AppDatabase.inMemory(context)
        val store = CloudStore(settings.store)
        try {
            val backup = BackupService(db, settings)
            store.ensureCode()
            store.update { it.copy(screenSeen = true, codeSaved = true, lastHash = "ab", lastSuccessAt = T0, pendingSince = T0, updateNeeded = true) }
            val before = store.current()

            val text = Backup.encode(backup.export(T0))
            assertFalse(text.contains("cloud"))
            assertFalse(text.contains(before.code!!))
            assertFalse(text.contains(before.device!!))

            backup.restore((Backup.decode(text) as com.powertracker.data.BackupResult.Ok).file)
            assertEquals(before, store.current())
        } finally {
            settings.store.edit { prefs -> prefs.asMap().keys.filter { it.name.startsWith("cloud:") }.forEach { prefs.remove(it) } }
            db.close()
        }
    }
}
