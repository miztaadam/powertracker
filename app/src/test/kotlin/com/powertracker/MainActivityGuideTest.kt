package com.powertracker

import android.app.Application
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.powertracker.data.AppSettings
import com.powertracker.data.SettingsRepository
import com.powertracker.data.cloud.CloudState
import com.powertracker.data.cloud.CloudStore
import com.powertracker.ui.cloud.CODE_TITLE
import com.powertracker.ui.cloud.CloudLaunch
import com.powertracker.ui.cloud.TAKEN_OVER_LEAD
import com.powertracker.ui.cloud.SAVED_IT
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import com.powertracker.platform.AppLock
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * MainActivity turns the guide's first-launch gate on (1.16) and the cloud backup's code screen (1.31): a new install
 * opens on the code screen, then the guide.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityGuideTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        // MainActivity queues the cloud backup's work; the test WorkManager keeps it queued (no network is ever met).
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        AppLock.reset()
        CloudLaunch.reset()
        runBlocking {
            val settings = SettingsRepository(app)
            settings.update { AppSettings() }
            settings.forgetGuideSeen()
            // A new install has no cloud backup state either (the store is one per process).
            CloudStore(settings.store).update { CloudState() }
        }
    }

    @After
    fun tearDown() {
        scenario?.close()
        AppLock.reset()
        CloudLaunch.reset()
    }

    @Test
    fun aNewInstall_opensOnTheCodeScreen_thenTheGuide() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(10_000) { compose.onAllNodesWithText(CODE_TITLE).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodes(hasTestTag("guide")).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText(SAVED_IT).performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("guide")).fetchSemanticsNodes().isNotEmpty() }
    }

    /**
     * The code screen is decided once per process: a rotation (a recreated activity, same process) never opens it mid-use,
     * while a new process (the flag reset stands for one) shows the new code a takeover left.
     */
    @Test
    fun codeGate_rotation_doesNotReopen_butNewProcessDoes() {
        val settings = SettingsRepository(app)
        val store = CloudStore(settings.store)
        runBlocking {
            settings.markGuideSeen()
            store.ensureCode()
            store.update { it.copy(screenSeen = true, codeSaved = true) }
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForIdle()
        assertFalse(compose.onAllNodesWithText(CODE_TITLE).fetchSemanticsNodes().isNotEmpty())

        // Another phone took the code over (found by a background upload).
        runBlocking { store.startNewCode(0L, takenOver = true) }
        scenario!!.recreate()
        compose.waitForIdle()
        Thread.sleep(300)
        compose.waitForIdle()
        assertFalse(compose.onAllNodesWithText(CODE_TITLE).fetchSemanticsNodes().isNotEmpty())

        // A new process: the code screen, with the lead.
        CloudLaunch.reset()
        scenario!!.recreate()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(TAKEN_OVER_LEAD).fetchSemanticsNodes().isNotEmpty() }
    }
}
