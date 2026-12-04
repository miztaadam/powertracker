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
import com.powertracker.ui.cloud.SAVED_IT
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertTrue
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
    }

    @Test
    fun aNewInstall_opensOnTheCodeScreen_thenTheGuide() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(10_000) { compose.onAllNodesWithText(CODE_TITLE).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodes(hasTestTag("guide")).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText(SAVED_IT).performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("guide")).fetchSemanticsNodes().isNotEmpty() }
    }
}
