package com.powertracker.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.powertracker.data.AdviceRepository
import com.powertracker.data.AppSettings
import com.powertracker.data.BackupService
import com.powertracker.data.SettingsRepository
import com.powertracker.domain.injury.Joint
import com.powertracker.domain.model.Advice
import com.powertracker.domain.model.AdvicePayload
import com.powertracker.domain.model.AdviceType
import com.powertracker.domain.model.Category
import com.powertracker.domain.model.Exercise
import com.powertracker.domain.model.PlanItem
import com.powertracker.domain.plates.PlateLoader
import com.powertracker.testing.TestDatabase
import com.powertracker.ui.coach.CoachContent
import com.powertracker.ui.coach.CoachState
import com.powertracker.ui.coach.INJURY_ADVICE
import com.powertracker.ui.coach.InjuryNote
import com.powertracker.ui.design.assertTextsFitInEveryWindow
import com.powertracker.ui.plan.DaySection
import com.powertracker.ui.plan.INJURIES_NOTE
import com.powertracker.ui.plan.PlanContent
import com.powertracker.ui.plan.PlanRow
import com.powertracker.ui.plan.PlanUiState
import com.powertracker.ui.plan.SettingsContent
import com.powertracker.ui.plan.SettingsScreen
import com.powertracker.ui.plan.SwapAroundContent
import com.powertracker.ui.theme.PowertrackerTheme
import com.powertracker.ui.today.SetEditor
import com.powertracker.ui.today.TodayActions
import com.powertracker.ui.today.TodayContent
import com.powertracker.ui.today.TodayItem
import com.powertracker.ui.today.TodayState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Working around an injury (1.29), on the four screens: Settings marks a joint; Today and Plan mark what loads it; Plan
 * offers a way round; Coach says what in the plan it touches. The rules are in the domain's tests and [InjuryTest].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h2400dp-xxhdpi")
class InjuryScreensTest {
    /** Outermost: the database closes after the compose rule has torn the screen down, and once no query is running. */
    @get:Rule(order = 0)
    val database = TestDatabase()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val today = LocalDate(2026, 11, 11)
    private var scale by mutableFloatStateOf(1f)

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = scale)) { PowertrackerTheme { content() } }
    }

    private fun shown(text: String) = compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    // ---- Settings ----

    @Test
    fun settings_eachBodyPartIsAChip_aTapAsksToMarkIt_andAMarkedOneToTakeTheMarkOff() {
        var settings by mutableStateOf(AppSettings(injured = setOf(Joint.SHOULDER)))
        val asked = mutableListOf<Pair<Joint, Boolean>>()
        show { SettingsContent(settings, onUpdate = {}, onExport = {}, onRestore = {}, onBack = {}, onInjury = { joint, on -> asked += joint to on }) }
        compose.onNodeWithText("INJURIES", ignoreCase = true).performScrollTo().assertExists()
        for (joint in Joint.entries) compose.onNodeWithTag("injury-${joint.name}").assertExists()
        assertEquals(listOf("Neck", "Shoulder", "Elbow", "Wrist", "Lower back", "Hip", "Knee", "Ankle"), Joint.entries.map { it.label })
        compose.onNodeWithTag("injury-SHOULDER").assertIsOn()
        compose.onNodeWithTag("injury-KNEE").assertIsOff()
        compose.onNodeWithText(INJURIES_NOTE).assertExists()
        assertTrue(INJURIES_NOTE.endsWith("check with a doctor or physiotherapist."))

        compose.onNodeWithTag("injury-KNEE").performScrollTo().performClick()
        compose.onNodeWithTag("injury-SHOULDER").performClick()
        assertEquals(listOf(Joint.KNEE to true, Joint.SHOULDER to false), asked)
    }

    @Test
    fun settings_withoutAnyoneToStoreIt_hasNoInjuriesSection() {
        show { SettingsContent(AppSettings(), onUpdate = {}, onExport = {}, onRestore = {}, onBack = {}) }
        compose.onNodeWithText("Rest timer", ignoreCase = true).assertExists()
        assertEquals(false, shown(INJURIES_NOTE))
    }

    @Test
    fun settings_theRealScreen_storesTheMark() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsRepository(context)
        runBlocking { settings.update { AppSettings() } }
        compose.setContent { SettingsScreen(settings, BackupService(database.db, settings), onBack = {}, today = { today }, advice = AdviceRepository(database.db)) }
        compose.onNodeWithTag("injury-WRIST").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { settings.settings.first() }.injured == setOf(Joint.WRIST) }
        compose.onNodeWithTag("injury-WRIST").assertIsOn()
        compose.onNodeWithTag("injury-WRIST").performClick()
        compose.waitUntil(5_000) { runBlocking { settings.settings.first() }.injured.isEmpty() }
        runBlocking { settings.update { AppSettings() } }
    }

    // ---- Today ----

    private fun todayItem(id: Long, name: String, injured: List<Joint>) = TodayItem(
        exercise = Exercise(id, name, Category.ACCESSORY, null, emptyList(), true),
        planned = PlanItem(id, DayOfWeek.WEDNESDAY, id, 3, 10, 8.0, id.toInt()),
        suggestion = null, sets = emptyList(), editor = SetEditor(100.0, 10, 8.0), targetSets = 3,
        perSide = PlateLoader.perSide(100.0, changePlates = false), lastWeightKg = 100.0, injured = injured,
    )

    private fun todayState() = TodayState(
        today, loading = false, sessionId = 1,
        items = listOf(
            todayItem(1, "Bulgarian split squat", listOf(Joint.LOWER_BACK, Joint.HIP, Joint.KNEE)),
            todayItem(2, "Leg extension", listOf(Joint.KNEE)),
            todayItem(3, "Lat pulldown", emptyList()),
        ),
    )

    @Test
    fun today_theOpenCardSaysWhatItLoads_andThatTheWeightIsHeld_andAFoldedRowHasTheMark() {
        show { TodayContent(todayState(), TodayActions()) }
        compose.onNodeWithText("Loads your lower back, hip and knee · weight held").assertExists()
        // The folded leg extension has its own mark; the pulldown, which loads none of them, has none.
        compose.onNodeWithText("Loads your knee", useUnmergedTree = true).assertExists()
        assertEquals(2, compose.onAllNodesWithText("Loads your", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    // ---- Plan ----

    private val pressRow = PlanRow(PlanItem(12, DayOfWeek.WEDNESDAY, 3, 3, 10, 8.0, 2), "Leg press", injured = listOf(Joint.ANKLE), alternatives = listOf("Leg extension", "Single-leg leg extension"))

    private fun planState() = PlanUiState(
        sections = listOf(
            DaySection(
                DayOfWeek.WEDNESDAY,
                listOf(
                    PlanRow(PlanItem(10, DayOfWeek.WEDNESDAY, 1, 5, 5, 8.0, 0), "Squat", injured = listOf(Joint.ANKLE)),
                    PlanRow(PlanItem(11, DayOfWeek.WEDNESDAY, 2, 3, 5, 8.0, 1), "Bench"),
                    pressRow,
                ),
            ),
        ),
    )

    @Test
    fun plan_aRowSaysWhatItLoads_andOffersTheSwapOnlyWhereThereIsOne() {
        var swapping: PlanRow? = null
        show { PlanContent(planState(), onOpenSettings = {}, onAdd = {}, onEdit = {}, onMove = { _, _ -> }, onDelete = {}, onSetBaseline = {}, onSwapAround = { swapping = it }) }
        // Spoken with the row, and drawn over the name.
        compose.onNodeWithText("Squat  5 × 5 @ 8, loads your ankle").assertExists()
        compose.onNodeWithText("Leg press  3 × 10 @ 8, loads your ankle").assertExists()
        compose.onNodeWithText("Bench  3 × 5 @ 8").assertExists()
        assertEquals(2, compose.onAllNodesWithText("LOADS YOUR ANKLE", useUnmergedTree = true).fetchSemanticsNodes().size)

        // A main lift is never swapped out: the squat's menu has no such item.
        compose.onAllNodesWithContentDescription("More")[0].performClick()
        compose.onNodeWithText("Edit").assertExists()
        assertEquals(false, shown("Swap to work around it"))
        compose.onNodeWithText("Edit").performClick()

        compose.onAllNodesWithContentDescription("More")[2].performClick()
        compose.onNodeWithText("Swap to work around it").performClick()
        assertEquals(pressRow, swapping)
    }

    @Test
    fun plan_theSwapSheet_saysWhy_andOffersEachAlternative() {
        var chosen: String? = null
        show { SwapAroundContent(pressRow, onSwap = { chosen = it }) }
        compose.onNodeWithText("Swap Leg press").assertExists()
        compose.onNodeWithText("Loads your ankle. These train the same body part and do not.").assertExists()
        compose.onNodeWithText("Swap for Leg extension").assertExists()
        compose.onNodeWithText("Swap for Single-leg leg extension").performClick()
        assertEquals("Single-leg leg extension", chosen)
    }

    // ---- Coach ----

    private val notes = listOf(
        InjuryNote(Joint.NECK, emptyList(), 0),
        InjuryNote(Joint.ANKLE, listOf("Squat", "Leg press"), 1),
        InjuryNote(Joint.KNEE, listOf("Leg extension"), 0),
    )

    @Test
    fun coach_oneCardPerJoint_saysWhatLoadsIt_andHealedAsksToTakeTheMarkOff() {
        var healed: Joint? = null
        show { CoachContent(CoachState(loading = false, injuries = notes), onApply = {}, onDismiss = {}, onHealed = { healed = it }) }
        compose.onNodeWithText("Working around your neck").assertExists()
        compose.onNodeWithText("Nothing in your plan on this side loads it. The coach suggests nothing that does. $INJURY_ADVICE").assertExists()
        compose.onNodeWithText("Working around your ankle").assertExists()
        compose.onNodeWithText("2 exercises in your plan load it: Squat and Leg press. Their weight is held, and the coach suggests nothing that loads it. To swap one, open its ⋮ menu on Plan. $INJURY_ADVICE").assertExists()
        compose.onNodeWithText("Leg extension loads it. Its weight is held, and the coach suggests nothing that loads it. $INJURY_ADVICE").assertExists()
        assertEquals("For an injury, check with a doctor or physiotherapist.", INJURY_ADVICE)
        // They are no suggestions: the count over the feed leaves them out, there is no empty state beside them, and no Dismiss.
        compose.onNodeWithText("NOTHING OPEN", ignoreCase = true).assertExists()
        assertEquals(false, shown("No advice right now. Keep logging."))
        assertEquals(0, compose.onAllNodesWithText("Dismiss").fetchSemanticsNodes().size)

        compose.onAllNodesWithText("Healed")[1].performClick()
        assertEquals(Joint.ANKLE, healed)
    }

    // ---- a small phone, and large text ----

    /** Every text on the screen ([only]: every one of those texts, each of which must be there) is whole at each text size. */
    private fun everyTextWhole(what: String, only: Set<String>? = null) {
        for (s in listOf(1f, 1.3f, 2f)) {
            scale = s
            compose.waitForIdle()
            try {
                val checked = compose.assertTextsFitInEveryWindow(compose.onRoot().fetchSemanticsNode().boundsInRoot.width) { only == null || it in only }
                if (only != null) assertEquals(only, checked.toSet())
            } catch (e: AssertionError) {
                throw AssertionError("$what, text × $s: ${e.message}", e)
            }
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h2400dp-xhdpi")
    fun at320dp_theMarksAndTheCardsAreWhole_atEveryTextSize_onPlanTodayAndCoach() {
        var screen by mutableStateOf(0)
        show {
            when (screen) {
                0 -> PlanContent(planState(), onOpenSettings = {}, onAdd = {}, onEdit = {}, onMove = { _, _ -> }, onDelete = {}, onSetBaseline = {})
                1 -> SwapAroundContent(pressRow, onSwap = {})
                2 -> TodayContent(todayState(), TodayActions())
                else -> CoachContent(CoachState(loading = false, injuries = notes.take(2)), onApply = {}, onDismiss = {})
            }
        }
        for ((i, what) in listOf("Plan", "the swap sheet", "Today", "Coach").withIndex()) {
            screen = i
            everyTextWhole(what)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h4000dp-xhdpi")
    fun at320dp_theInjuryChipsAndTheirNoteAreWhole_atEveryTextSize() {
        show { SettingsContent(AppSettings(injured = setOf(Joint.LOWER_BACK)), onUpdate = {}, onExport = {}, onRestore = {}, onBack = {}, onInjury = { _, _ -> }) }
        // Each chip's label and the note, by name: no other text on Settings can stand in for them, and the rest of
        // Settings is not this test's (its weekday chips are cut at this width, as they were before 1.29).
        everyTextWhole("Settings' injuries", only = (Joint.entries.map { it.label } + INJURIES_NOTE).toSet())
        for (text in Joint.entries.map { it.label } + INJURIES_NOTE) assertTrue("$text is drawn", shown(text))
    }
}
