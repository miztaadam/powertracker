package com.powertracker.ui.cloud

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import com.powertracker.data.AdviceRepository
import com.powertracker.data.AppSettings
import com.powertracker.data.BackupService
import com.powertracker.data.SettingsRepository
import com.powertracker.data.TrainingRepository
import com.powertracker.data.cloud.CloudBackupService
import com.powertracker.data.cloud.CloudPhones
import com.powertracker.data.cloud.CloudState
import com.powertracker.data.cloud.CloudStore
import com.powertracker.data.cloud.FakeBackupServer
import com.powertracker.data.cloud.FindResult
import com.powertracker.data.cloud.CloudCrypto
import com.powertracker.data.cloud.UploadOutcome
import com.powertracker.data.db.SessionEntity
import com.powertracker.data.isNewUser
import com.powertracker.domain.cloud.RecoveryCode
import com.powertracker.testing.TestDatabase
import com.powertracker.ui.AppShell
import com.powertracker.ui.design.assertTextsFitInEveryWindow
import com.powertracker.ui.plan.ASK_DELETE_BACKUPS
import com.powertracker.ui.plan.AUTO_BACKUP
import com.powertracker.ui.plan.BACKUP_FILE_BODY
import com.powertracker.ui.plan.DELETE_THEM
import com.powertracker.ui.plan.KEEP_THEM
import com.powertracker.ui.plan.SettingsScreen
import com.powertracker.ui.theme.PowertrackerTheme
import com.powertracker.ui.today.TodayScreen
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog

/**
 * The cloud backup's screens on Android (1.31), as the web's screen tests have them: the code screen, Today's cards,
 * Settings' section and the restore from a code, against the server's rules on a local server; and the launch order.
 */
@RunWith(RobolectricTestRunner::class)
// The default screen: under a tall xxhdpi one, Robolectric never idles with a text field in a dialog (the restore's).
class CloudScreensTest {
    /** Outermost: the database closes after the compose rule has torn the screens down. */
    @get:Rule(order = 0)
    val database = TestDatabase()

    @get:Rule(order = 1)
    val phones = CloudPhones()

    @get:Rule(order = 2)
    val compose = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val server: FakeBackupServer get() = phones.server
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate(2026, 11, 11)
    private val now = at("2026-11-11", "18:04")

    private lateinit var settings: SettingsRepository
    private lateinit var scope: CoroutineScope
    private lateinit var file: File
    private lateinit var store: CloudStore
    private lateinit var backup: BackupService
    private lateinit var service: CloudBackupService
    private lateinit var cloud: CloudControls

    private fun at(date: String, time: String): Long = LocalDateTime.parse("${date}T$time").atZone(zone).toInstant().toEpochMilli()

    @Before
    fun setUp() {
        // Each test is a new process for the launch's code screen.
        CloudLaunch.reset()
        settings = SettingsRepository(app)
        // The settings store is one per process: each test starts as a new device.
        runBlocking {
            settings.update { AppSettings() }
            settings.forgetGuideSeen()
        }
        server.now = now
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        // This phone's own cloud state (in the app it is the settings store, one per process).
        file = File.createTempFile("cloud-screens", ".preferences_pb").also { it.delete() }
        store = CloudStore(PreferenceDataStoreFactory.create(scope = scope) { file })
        backup = BackupService(database.db, settings)
        service = cloudService(store)
        cloud = CloudControls(service, server.api(), scope)
    }

    @After
    fun tearDown() {
        runBlocking { while (true) (service.uploadInFlight() ?: break).join() }
        scope.cancel()
        file.delete()
        CloudLaunch.reset()
    }

    private fun cloudService(store: CloudStore) =
        CloudBackupService(backup, store, server.api(), isNewUser = { isNewUser(database.db.sessions(), database.db.plan()) }, enabled = true, scope = scope)

    private fun state(): CloudState = runBlocking { store.current() }
    private fun write(patch: (CloudState) -> CloudState) = runBlocking { store.update(patch) }
    private fun addSession(date: String) = runBlocking {
        database.db.sessions().insert(SessionEntity(date = kotlinx.datetime.LocalDate.parse(date), bodyweightKg = null, readiness = null))
    }

    private fun shown(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun awaitShown(text: String) = try {
        compose.waitUntil(5_000) { shown(text) }
    } catch (e: Throwable) {
        val texts = compose.onAllNodes(androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.isRoot()).not(), useUnmergedTree = true)
            .fetchSemanticsNodes().mapNotNull { n -> n.config.firstOrNull { it.key == androidx.compose.ui.semantics.SemanticsProperties.Text }?.value?.toString() }
        throw AssertionError("not shown: $text; on screen: $texts", e)
    }
    private fun awaitGone(text: String) = compose.waitUntil(5_000) { !shown(text) }
    private fun awaitState(test: (CloudState) -> Boolean) = compose.waitUntil(5_000) { test(state()) }
    private fun click(text: String) = compose.onNode(hasText(text), useUnmergedTree = false).performClick()

    /** System Back on the dialog on top, as the phone's Back gesture sends it. */
    private fun backOnDialog() {
        compose.runOnUiThread { (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun show(content: @Composable () -> Unit) = compose.setContent { PowertrackerTheme { content() } }

    @Composable
    private fun Today() = TodayScreen(
        TrainingRepository(database.db), AdviceRepository(database.db), settings, onOpenCoach = {}, today = { today },
        cloud = cloud, backup = backup, now = { now },
    )

    private var starts by mutableIntStateOf(0)

    /** The app as MainActivity starts it, the cloud step on or off; [restart] starts it again. */
    private fun shell(cloudOnFirstLaunch: Boolean, guide: Boolean = false, controls: CloudControls = cloud) = show {
        key(starts) {
            AppShell(
                TrainingRepository(database.db), AdviceRepository(database.db), settings, backup,
                guideOnFirstLaunch = guide, cloudOnFirstLaunch = cloudOnFirstLaunch, cloud = controls,
            )
        }
    }

    /** The next launch: a new process (the code screen is decided once per process) and a new shell. */
    private fun restart() {
        CloudLaunch.reset()
        compose.runOnUiThread { starts++ }
        compose.waitForIdle()
    }

    // ---- The code screen ----

    @Test
    fun codeDialogSaveCodeSharesText() {
        val code = runBlocking { store.ensureCode() }.code!!
        show { CodeScreen(code, takenOver = false, onSaved = {}, onDismiss = {}) }
        val display = RecoveryCode.display(code)
        assertTrue(shown(CODE_TITLE))
        assertTrue(shown(CODE_BODY))
        // The code in two whole halves, said as one.
        compose.onNodeWithTag("cloud-code").assertContentDescriptionEquals(display)
        assertEquals(listOf(display.take(17), display.drop(17)), codeHalves(code))
        assertTrue(shown(display.take(17)) && shown(display.drop(17)))
        assertFalse(shown(TAKEN_OVER_LEAD))
        // Offered only at launch.
        assertFalse(shown(RESTORE_FROM_IT))

        click(SAVE_CODE)
        val chooser = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        assertEquals("My Grit backup code: $display", send.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun codeDialogSavedHidesCard() {
        runBlocking { store.ensureCode() }
        // Closed without "I've saved it" at launch: the card asks for the code to be saved.
        write { it.copy(screenSeen = true) }
        show { Today() }
        awaitShown(SAVE_CODE_CARD)
        click(SHOW_CODE)
        awaitShown(CODE_TITLE)
        click(SAVED_IT)
        awaitGone(SAVE_CODE_CARD)
        assertFalse(shown(CODE_TITLE))
        assertTrue(state().codeSaved)
    }

    @Test
    fun codeDialogEscapeMarksSeenNotSaved() {
        shell(cloudOnFirstLaunch = true)
        awaitShown(CODE_TITLE)
        backOnDialog()
        awaitGone(CODE_TITLE)
        awaitState { it.screenSeen }
        assertFalse(state().codeSaved)
        // Skipped: Today asks for the code to be saved.
        awaitShown(SAVE_CODE_CARD)
    }

    @Test
    fun codeDialogTakenOverShowsLead() {
        runBlocking { store.ensureCode() }
        write { it.copy(takenOver = true) }
        shell(cloudOnFirstLaunch = true)
        awaitShown(TAKEN_OVER_LEAD)
        click(SAVED_IT)
        awaitGone(CODE_TITLE)
        // Said once: the lead is not on the code the next time it is shown.
        awaitState { !it.takenOver && it.codeSaved }
        // Shown again from Settings or Today, it reads the state: no lead.
        restart()
        compose.waitForIdle()
        assertFalse(shown(CODE_TITLE))
        assertFalse(shown(TAKEN_OVER_LEAD))
    }

    @Test
    fun takeoverDuringUseOpensNoDialog() {
        runBlocking { store.ensureCode() }
        write { it.copy(screenSeen = true, codeSaved = true) }
        shell(cloudOnFirstLaunch = true)
        compose.waitForIdle()
        assertFalse(shown(CODE_TITLE))

        // An upload in the background finds another phone took the code over: a new code, and nothing opens now.
        val old = state().code
        runBlocking { store.startNewCode(now, takenOver = true) }
        compose.waitForIdle()
        Thread.sleep(300)
        compose.waitForIdle()
        assertFalse(shown(CODE_TITLE))
        assertFalse(shown(TAKEN_OVER_LEAD))
        assertNotEquals(old, state().code)

        // The next launch shows it, with the lead.
        restart()
        awaitShown(TAKEN_OVER_LEAD)
        compose.onNodeWithTag("cloud-code").assertContentDescriptionEquals(RecoveryCode.display(state().code!!))
    }

    /** A small phone with large text: every word of the code screen, the code and its buttons whole (its content, as drawn in its window). */
    @Test
    @org.robolectric.annotation.Config(qualifiers = "w320dp-h1600dp-xhdpi")
    fun codeScreenAt320dpIsWholeAtEveryTextSize() {
        var scale by mutableStateOf(1f)
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, fontScale = scale)) {
                PowertrackerTheme { CodeScreenContent("7KQ4M2XD9PNA3HVEW8TN5RB6C", takenOver = true, onSave = {}, onSaved = {}, onRestore = {}) }
            }
        }
        for (s in listOf(1f, 1.3f, 2f)) {
            scale = s
            compose.waitForIdle()
            try {
                compose.assertTextsFitInEveryWindow(compose.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().first().boundsInRoot.width)
            } catch (e: AssertionError) {
                throw AssertionError("text × $s: ${e.message}", e)
            }
        }
    }

    // ---- The launch order ----

    @Test
    fun appShellCloudGateOffByDefault() {
        shell(cloudOnFirstLaunch = false)
        compose.waitForIdle()
        Thread.sleep(200)
        compose.waitForIdle()
        assertFalse(shown(CODE_TITLE))
        // Nothing of the cloud backup was written: no code, no device.
        assertEquals(CloudState(), state())
    }

    @Test
    fun appShellCodeScreenBeforeTheGuide() {
        shell(cloudOnFirstLaunch = true, guide = true)
        awaitShown(CODE_TITLE)
        assertTrue(shown(RESTORE_FROM_IT))
        // The guide's gate waits for the code screen.
        assertFalse(tagged("guide"))
        click(SAVED_IT)
        compose.waitUntil(5_000) { tagged("guide") }
        assertFalse(shown(CODE_TITLE))
        // The marks are written in the background as the screen closes: wait for them.
        awaitState { it.codeSaved && it.screenSeen }
    }

    @Test
    fun appShellRestoreFromIt_opensTheRestore() {
        shell(cloudOnFirstLaunch = true, guide = true)
        awaitShown(CODE_TITLE)
        click(RESTORE_FROM_IT)
        awaitShown(FIND_BACKUP)
        assertFalse(shown(CODE_TITLE))
        // Written in the background as the code screen closes: wait for it.
        awaitState { it.screenSeen }
        assertFalse(tagged("guide"))
        // Cancelled: the guide's gate decides, and this new user is shown the guide.
        click("Cancel")
        compose.waitUntil(5_000) { tagged("guide") }
    }

    @Test
    fun launchGateUnreadableState_letsTheGuideDecide() {
        val broken = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow { throw IOException("unreadable") }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = throw IOException("unwritable")
        }
        shell(cloudOnFirstLaunch = true, guide = true, controls = CloudControls(cloudService(CloudStore(broken)), server.api(), scope))
        compose.waitUntil(5_000) { tagged("guide") }
        assertFalse(shown(CODE_TITLE))
    }

    // ---- Settings ----

    private var settingsOpen by mutableStateOf(true)
    private fun settingsScreen() = show { if (settingsOpen) SettingsScreen(settings, backup, onBack = {}, today = { today }, now = { now }, cloud = cloud) }
    private fun switch() = compose.onNodeWithTag("cloud-switch").performScrollTo()
    /** The switch's own action: a snackbar over the row would take a touch. */
    private fun flip() = switch().performSemanticsAction(SemanticsActions.OnClick)

    @Test
    fun settingsCloudLines() {
        settingsScreen()
        // Its own section, above the backup file's, which has its new words.
        compose.onNodeWithText("CLOUD BACKUP", ignoreCase = true).performScrollTo().assertExists()
        compose.onNodeWithText("BACKUP FILE", ignoreCase = true).performScrollTo().assertExists()
        // The old "Backup" header is gone.
        assertEquals(0, compose.onAllNodesWithText("Backup", ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        assertTrue(shown(BACKUP_FILE_BODY))
        assertFalse(shown("Your log lives only on this phone. Export a file now and then so you can restore it."))
        assertTrue(shown("Show recovery code"))
        assertTrue(shown("Restore from cloud backup"))
        assertTrue(shown(AUTO_BACKUP))
        switch().assertIsOn()
        val cloudTop = compose.onNodeWithTag("cloud-section").fetchSemanticsNode().positionInRoot.y
        val fileTop = compose.onNodeWithText("BACKUP FILE", ignoreCase = true).fetchSemanticsNode().positionInRoot.y
        assertTrue(cloudTop < fileTop)

        awaitShown("Not saved yet")
        write { it.copy(lastSuccessAt = at("2026-11-11", "18:04")) }
        awaitShown("Last saved today, 18:04")
        write { it.copy(lastSuccessAt = at("2026-11-10", "18:04")) }
        awaitShown("Last saved yesterday, 18:04")
        // Calendar days: 23:59 nine days back is nine days ago, not eight.
        write { it.copy(lastSuccessAt = at("2026-11-02", "23:59")) }
        awaitShown("Last saved 9 days ago")
        write { it.copy(updateNeeded = true) }
        awaitShown(UPDATE_GRIT_LINE)
    }

    @Test
    fun settingsCloudSwitchOffKeep() {
        addSession("2026-11-11")
        runBlocking { store.ensureCode() }
        settingsScreen()
        flip()
        awaitShown(ASK_DELETE_BACKUPS)
        click(KEEP_THEM)
        awaitState { !it.on }
        switch().assertIsOff()
        assertFalse(shown(ASK_DELETE_BACKUPS))
        assertEquals(emptyList<FakeBackupServer.Call>(), server.calls)

        // Back on: it resumes under the same code, with an upload at once.
        val code = state().code
        flip()
        awaitState { it.on && it.lastSuccessAt != null }
        switch().assertIsOn()
        assertFalse(shown(ASK_DELETE_BACKUPS))
        assertEquals(listOf("upload"), server.ops())
        assertEquals(code, state().code)
        assertEquals(now, state().lastSuccessAt)
    }

    @Test
    fun settingsCloudSwitchOffDeleteUnreachableStaysOn() {
        addSession("2026-11-11")
        runBlocking { store.ensureCode() }
        assertEquals(UploadOutcome.UPLOADED, runBlocking { service.maybeUpload(true, now) })
        server.calls.clear()
        server.up = false
        settingsScreen()
        flip()
        awaitShown(ASK_DELETE_BACKUPS)
        click(DELETE_THEM)
        awaitShown(CLOUD_UNREACHABLE)
        awaitState { it.on }
        switch().assertIsOn()
        // No network: the request never left the phone.
        assertEquals(emptyList<String>(), server.ops())
        assertNotEquals(null, state().lastHash)

        // With the server there, Delete them deletes, and the switch goes off.
        server.up = true
        flip()
        awaitShown(ASK_DELETE_BACKUPS)
        click(DELETE_THEM)
        awaitState { !it.on && it.lastHash == null }
        switch().assertIsOff()
        assertEquals(listOf("delete"), server.ops())
        // Nothing is left on the server: turned back on, the log goes up again, not skipped as unchanged.
        assertNull(state().lastSuccessAt)
        awaitShown("Not saved yet")
    }

    /**
     * Delete them, then the screen goes (a rotation, Back) while the server is still answering: the delete still ends,
     * and with nobody watching. A server that cannot delete puts the switch back on all the same.
     */
    @Test
    fun settingsCloudSwitchOffDelete_survivesScreenRecreation() {
        addSession("2026-11-11")
        runBlocking { store.ensureCode() }
        assertEquals(UploadOutcome.UPLOADED, runBlocking { service.maybeUpload(true, now) })
        server.calls.clear()

        // The server cannot delete: on comes back, though the screen is gone.
        val held = java.util.concurrent.CountDownLatch(1)
        server.hold = held
        server.answer = { op -> if (op == "delete") FakeBackupServer.Answer(503, "application/json", """{"error":"UNAVAILABLE"}""".toByteArray()) else null }
        settingsScreen()
        flip()
        awaitShown(ASK_DELETE_BACKUPS)
        click(DELETE_THEM)
        server.awaitCalls(1)
        compose.runOnUiThread { settingsOpen = false }
        compose.waitForIdle()
        held.countDown()
        awaitState { it.on }
        assertNotEquals(null, state().lastHash)

        // The server deletes: off, and nothing left, though the screen is gone.
        server.answer = null
        val held2 = java.util.concurrent.CountDownLatch(1)
        server.hold = held2
        server.calls.clear()
        compose.runOnUiThread { settingsOpen = true }
        flip()
        awaitShown(ASK_DELETE_BACKUPS)
        click(DELETE_THEM)
        server.awaitCalls(1)
        compose.runOnUiThread { settingsOpen = false }
        compose.waitForIdle()
        held2.countDown()
        awaitState { !it.on && it.lastHash == null }
        server.hold = null
        val list = runBlocking { cloud.service.findBackup(state().code!!, null) }
        assertTrue("the server keeps no copy", list is FindResult.Failed)
    }

    /** Switched on, the switch is free again once on is written: the upload it starts is not waited for. */
    @Test
    fun settingsCloudSwitchOn_returnsBeforeTheUpload() {
        addSession("2026-11-11")
        runBlocking { store.ensureCode() }
        write { it.copy(on = false) }
        val held = java.util.concurrent.CountDownLatch(1)
        server.hold = held
        try {
            // The answer comes while the upload is still held.
            val answer = runBlocking { kotlinx.coroutines.withTimeout(3_000) { cloud.setOn(true, false, now).await() } }
            assertEquals(SwitchResult.OK, answer)
            server.awaitCalls(1)
            assertTrue(state().on)

            // And on screen: off at once is asked, while the upload is still held.
            write { it.copy(on = false) }
            settingsScreen()
            flip()
            awaitState { it.on }
            flip()
            awaitShown(ASK_DELETE_BACKUPS)
            click(KEEP_THEM)
            awaitState { !it.on }
        } finally {
            held.countDown()
        }
    }

    /**
     * A switch-off with Delete them while a restore runs waits for it: the delete is of the restored backup's code (this
     * phone's from then), after the restore and its claim, never of the code the restore replaced.
     */
    @Test
    fun switchOffDuringRestore_deletesTheAdoptedCodeAfterIt() {
        val theirs = phones.phone()
        runBlocking {
            theirs.addSession("2026-11-11")
            assertEquals(UploadOutcome.UPLOADED, theirs.cloud.maybeUpload(true, now))
        }
        val code = runBlocking { theirs.state() }.code!!
        val mine = runBlocking { store.ensureCode() }.code!!
        val found = (runBlocking { service.findBackup(code) } as FindResult.Found).backup
        server.calls.clear()
        val held = java.util.concurrent.CountDownLatch(1)
        server.hold = held
        val restored: kotlinx.coroutines.Deferred<Boolean>
        val off: kotlinx.coroutines.Deferred<SwitchResult>
        try {
            // Both asked at once, the restore first.
            restored = cloud.restoreAndAdopt(backup, found, found.file, now)
            off = cloud.setOn(false, true, now)
            // The first request (the restore's claim) waits at the server meanwhile.
            server.awaitCalls(1)
        } finally {
            held.countDown()
        }
        runBlocking {
            assertTrue(restored.await())
            assertEquals(SwitchResult.OK, off.await())
        }
        server.hold = null
        val adopted = CloudCrypto.deriveKeys(code).backupId
        val deletes = server.calls.filter { it.op == "delete" }
        assertEquals(listOf(adopted), deletes.map { it.id })
        assertFalse(server.calls.any { it.id == CloudCrypto.deriveKeys(mine).backupId })
        // The claim went first: the delete came after the restore's takeover.
        assertTrue(server.ops().indexOf("takeover") in 0 until server.ops().indexOf("delete"))
        assertEquals(code, state().code)
        assertFalse(state().on)
    }

    /**
     * Delete them on a phone whose code another phone has taken over: the server refuses, the other phone's backup stays,
     * and for this phone that is done (nothing of its own is on the server). It takes the taken-over path: a new code,
     * its screen at a later launch, no line on Settings, and the switch stays off.
     */
    @Test
    fun switchOffDelete_takenOver_keepsTheLiveBackup_newCode() {
        addSession("2026-11-11")
        runBlocking { store.ensureCode() }
        assertEquals(UploadOutcome.UPLOADED, runBlocking { service.maybeUpload(true, now) })
        val before = state()
        val keys = CloudCrypto.deriveKeys(before.code!!)
        assertTrue(runBlocking { server.api().takeOver(keys, "the-other-phone") } is com.powertracker.data.cloud.CloudResult.Ok)
        server.calls.clear()

        assertEquals(SwitchResult.OK, runBlocking { cloud.setOn(false, true, now).await() })
        assertEquals(listOf("delete"), server.ops())
        assertEquals(before.device, server.calls.single().device)
        assertTrue(runBlocking { server.api().list(keys) } is com.powertracker.data.cloud.CloudResult.Ok)
        val after = state()
        assertFalse(after.on)
        assertNotEquals(before.code, after.code)
        assertTrue(after.takenOver)
        assertFalse(after.screenSeen)
        assertNull(after.lastHash)
        assertNull(after.lastSuccessAt)
        // No 7-day card later for a phone whose switch is off and which has nothing on the server.
        assertNull(after.pendingSince)

        // On Settings: the switch is off and nothing says the server could not be reached.
        settingsScreen()
        switch().assertIsOff()
        assertFalse(shown(CLOUD_UNREACHABLE))
    }

    /** A phone that restored with a code and has not claimed it yet claims it, then deletes: the backup is gone. */
    @Test
    fun switchOffDelete_restoredNotYetClaimed_claimsThenDeletes() {
        val theirs = phones.phone()
        runBlocking {
            theirs.addSession("2026-11-11")
            assertEquals(UploadOutcome.UPLOADED, theirs.cloud.maybeUpload(true, now))
        }
        val code = runBlocking { theirs.state() }.code!!
        val device = runBlocking { store.ensureCode() }.device
        write { it.copy(code = code, takeoverPending = true) }
        server.calls.clear()

        assertEquals(SwitchResult.OK, runBlocking { cloud.setOn(false, true, now).await() })
        assertEquals(listOf("takeover" to device, "delete" to device), server.calls.map { it.op to it.device })
        assertEquals(
            com.powertracker.data.cloud.CloudResult.Failed(com.powertracker.data.cloud.CloudError.NOT_FOUND),
            runBlocking { server.api().list(CloudCrypto.deriveKeys(code)) },
        )
        assertFalse(state().on)
        assertFalse(state().takeoverPending)
        assertEquals(code, state().code)

        // The backup already gone: the claim finds nothing, and there is nothing to delete.
        write { it.copy(on = true, takeoverPending = true) }
        server.calls.clear()
        assertEquals(SwitchResult.OK, runBlocking { cloud.setOn(false, true, now).await() })
        assertEquals(listOf("takeover"), server.ops())
        assertFalse(state().takeoverPending)

        // A claim that cannot be sent: the switch goes back on.
        write { it.copy(on = true, takeoverPending = true) }
        server.up = false
        assertEquals(SwitchResult.UNREACHABLE, runBlocking { cloud.setOn(false, true, now).await() })
        assertTrue(state().on)
        assertTrue(state().takeoverPending)
    }

    // ---- Today ----

    @Test
    fun todayCardsSaveCodeAndFailing() {
        runBlocking { store.ensureCode() }
        var screen by mutableStateOf(0)
        show { key(screen) { Today() } }
        fun again() {
            compose.runOnUiThread { screen++ }
            compose.waitForIdle()
        }

        // The code screen not closed yet: it is still to come, so no card.
        compose.waitForIdle()
        assertFalse(shown(SAVE_CODE_CARD))

        // Closed without saving: the card, with the code a tap away.
        write { it.copy(screenSeen = true) }
        again()
        awaitShown(SAVE_CODE_CARD)
        assertTrue(shown(SHOW_CODE))
        assertFalse(shown(FAILING_CARD))

        // Saved: no card. Pending for six days: still quiet.
        write { it.copy(codeSaved = true, pendingSince = now - 6 * CloudPhones.DAY) }
        again()
        awaitGone(SAVE_CODE_CARD)
        assertFalse(shown(FAILING_CARD))

        // Seven days: the failing card. Try now uploads, and the card goes.
        write { it.copy(pendingSince = now - 7 * CloudPhones.DAY) }
        addSession("2026-11-11")
        again()
        awaitShown(FAILING_CARD)
        assertTrue(shown(EXPORT_A_BACKUP_FILE))
        click(TRY_NOW)
        awaitGone(FAILING_CARD)
        assertEquals(listOf("upload"), server.ops())
        assertNull(state().pendingSince)

        // Switched off: neither card, whatever is pending.
        write { it.copy(on = false, codeSaved = false, pendingSince = now - 30 * CloudPhones.DAY) }
        again()
        compose.waitForIdle()
        assertFalse(shown(SAVE_CODE_CARD))
        assertFalse(shown(FAILING_CARD))
    }

    /**
     * Android has no file-backup reminder (the web's 14-day card), so there is nothing for the cloud backup to replace:
     * with it off, Today shows no backup card at all, and with it on only the cloud's own.
     */
    @Test
    fun backupReminderOnlyWhenCloudOff() {
        runBlocking { store.ensureCode() }
        addSession("2026-11-01")
        write { it.copy(on = false, screenSeen = true, pendingSince = now - 30 * CloudPhones.DAY) }
        show { Today() }
        compose.waitForIdle()
        assertFalse(shown(FAILING_CARD))
        assertFalse(shown(SAVE_CODE_CARD))
        write { it.copy(on = true) }
        awaitShown(FAILING_CARD)
        assertTrue(shown(SAVE_CODE_CARD))
    }

    // ---- Restore ----

    private var closed = mutableListOf<Boolean>()
    private var restoreOpen by mutableStateOf(true)

    private fun restoreDialog() = show {
        if (restoreOpen) {
            RestoreFromCloud(cloud, backup, now = { now }, onClose = { restored ->
                restoreOpen = false
                closed += restored
            })
        }
    }

    private fun find(code: String) {
        compose.onNodeWithTag("recovery-code").performTextClearance()
        compose.onNodeWithTag("recovery-code").performTextInput(code)
        click(FIND_BACKUP)
    }

    /** "1 Dec 2026, 18:04", worked out here rather than by the screen's own function. */
    private fun label(ms: Long): String {
        val t = java.time.Instant.ofEpochMilli(ms).atZone(zone)
        return "${t.toLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault()))}, " +
            String.format(Locale.ROOT, "%02d:%02d", t.hour, t.minute)
    }

    /** The restore and the code's adoption are one piece of work: the dialog going at the tap does not stop either. */
    @Test
    fun restoreDialog_recreatedMidRestore_stillAdoptsTheCode() {
        val theirs = phones.phone()
        runBlocking {
            theirs.addSession("2026-11-09")
            theirs.addSession("2026-11-11")
            assertEquals(UploadOutcome.UPLOADED, theirs.cloud.maybeUpload(true, now))
        }
        val code = runBlocking { theirs.state() }.code!!
        addSession("2026-11-04")
        runBlocking { store.ensureCode() }
        restoreDialog()
        find(RecoveryCode.display(code))
        awaitShown("Backup from ${label(now)} · 2 workouts")
        click(RESTORE)
        awaitShown("Replace all data?")
        // "Replace", and in the same moment the dialog goes, as in a rotation.
        val replace = compose.onNode(hasText("Replace"), useUnmergedTree = false).fetchSemanticsNode()
        compose.runOnUiThread {
            replace.config[SemanticsActions.OnClick].action!!.invoke()
            restoreOpen = false
        }
        // Whether the dialog heard the answer first depends on the frame; the restore and the adoption do not.
        compose.waitUntil(5_000) { state().code == code }
        assertEquals(2, runBlocking { database.db.sessions().all().size })
    }

    @Test
    fun restoreDialogWrongCodeMessage() {
        runBlocking { store.ensureCode() }
        val before = state()
        restoreDialog()
        assertTrue(shown(RESTORE_TITLE))
        assertTrue(shown(RECOVERY_CODE_LABEL))

        // Not a code at all: nothing is asked of the server.
        find("not a code")
        awaitShown(NO_BACKUP_FOUND)
        assertEquals(emptyList<FakeBackupServer.Call>(), server.calls)

        // A well-formed code with no backup.
        find(RecoveryCode.display(com.powertracker.data.cloud.CloudCrypto.newCode()))
        compose.waitUntil(5_000) { server.ops() == listOf("list") }
        awaitShown(NO_BACKUP_FOUND)

        // No signal.
        server.up = false
        find(RecoveryCode.display(com.powertracker.data.cloud.CloudCrypto.newCode()))
        awaitShown(CLOUD_UNREACHABLE)
        assertEquals(before, state())
        assertEquals(emptyList<Boolean>(), closed)
    }

    /** The newest copy does not open: the older copies are offered in its place, and one of them restores. */
    @Test
    fun restoreDialogNewestUnopenableOffersTheOlderCopies() {
        val theirs = phones.phone()
        val older = now - 2 * CloudPhones.DAY
        val newest = now - 30 * CloudPhones.MINUTE
        val code = runBlocking {
            theirs.addSession("2026-11-09")
            server.now = older
            assertEquals(UploadOutcome.UPLOADED, theirs.cloud.maybeUpload(true, older))
            val code = theirs.state().code!!
            // Today's copy is damaged: it does not open with this code.
            server.now = newest
            val damaged = CloudCrypto.seal(CloudCrypto.deriveKeys(CloudCrypto.newCode()), "not this code")
            assertTrue(server.api().upload(CloudCrypto.deriveKeys(code), theirs.state().device!!, damaged) is com.powertracker.data.cloud.CloudResult.Ok)
            code
        }
        server.now = now
        restoreDialog()
        find(RecoveryCode.display(code))
        awaitShown(NEWEST_UNOPENABLE)
        // Only the older copy is offered; chosen, its summary.
        assertTrue(shown(label(older)))
        assertFalse(shown(label(newest)))
        click(label(older))
        awaitShown("Backup from ${label(older)} · 1 workout")
    }

    @Test
    fun restoreDialogRestoreThenAdopts() {
        val theirs = phones.phone()
        val older = now - 2 * CloudPhones.DAY
        val newest = now - 30 * CloudPhones.MINUTE
        runBlocking {
            theirs.addSession("2026-11-09")
            server.now = older
            assertEquals(UploadOutcome.UPLOADED, theirs.cloud.maybeUpload(true, older))
            theirs.addSession("2026-11-11")
            server.now = newest
            assertEquals(UploadOutcome.UPLOADED, theirs.cloud.maybeUpload(true, newest))
        }
        val code = runBlocking { theirs.state() }.code!!
        server.calls.clear()
        server.now = now
        // This phone has a log of its own, so the restore asks before replacing it.
        addSession("2026-11-04")
        val mine = runBlocking { store.ensureCode() }.code
        restoreDialog()

        // Typed as a person would: lower case, spaces, the look-alike O for 0.
        find(RecoveryCode.display(code).lowercase().replace('-', ' ').replace('0', 'o'))
        awaitShown("Backup from ${label(newest)} · 2 workouts")

        // An older copy: listed by day and time; chosen, its own summary.
        click(CHOOSE_OLDER_COPY)
        awaitShown(label(older))
        assertTrue(shown(label(newest)))
        click(label(older))
        awaitShown("Backup from ${label(older)} · 1 workout")

        // Cancel at "Replace all data?": nothing restored, nothing taken over.
        click(RESTORE)
        awaitShown("Replace all data?")
        click("Cancel")
        compose.waitUntil(5_000) { closed == listOf(false) }
        assertFalse(shown("Replace all data?"))
        assertEquals(mine, state().code)
        assertEquals(1, runBlocking { database.db.sessions().all().size })
        assertFalse("takeover" in server.ops())

        // Restored: the log is theirs, and this phone takes the code over, then backs up under it.
        compose.runOnUiThread { restoreOpen = true }
        find(RecoveryCode.display(code))
        awaitShown("Backup from ${label(newest)} · 2 workouts")
        click(RESTORE)
        awaitShown("Replace all data?")
        click("Replace")
        compose.waitUntil(5_000) { closed == listOf(false, true) }
        assertEquals(2, runBlocking { database.db.sessions().all().size })
        compose.waitUntil(5_000) { server.ops().count { it == "upload" } == 1 }
        runBlocking { while (true) (service.uploadInFlight() ?: break).join() }
        val s = state()
        assertEquals(code, s.code)
        assertTrue(s.codeSaved)
        assertTrue(s.screenSeen)
        assertFalse(s.takeoverPending)
        assertEquals(
            listOf("takeover" to s.device, "upload" to s.device),
            server.calls.filter { it.op == "takeover" || it.op == "upload" }.map { it.op to it.device },
        )
    }
}
