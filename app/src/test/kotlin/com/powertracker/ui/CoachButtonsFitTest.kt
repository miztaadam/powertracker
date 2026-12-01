package com.powertracker.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.powertracker.domain.library.Library
import com.powertracker.domain.library.MuscleGroup
import com.powertracker.domain.model.Advice
import com.powertracker.domain.model.AdvicePayload
import com.powertracker.domain.model.AdviceType
import com.powertracker.domain.model.Category
import com.powertracker.domain.model.NewExercise
import com.powertracker.domain.model.SkipReason
import com.powertracker.domain.model.TrainingMode
import com.powertracker.ui.coach.CardDetail
import com.powertracker.ui.coach.CoachCard
import com.powertracker.ui.coach.CoachContent
import com.powertracker.ui.coach.CoachState
import com.powertracker.ui.design.assertTextsFitInEveryWindow
import com.powertracker.ui.theme.PowertrackerTheme
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Coach cards that offer exercises by name, one button each (a lagging body part's selection, 1.28; a stuck
 * exercise's and a skipped one's alternatives): with the longest names the catalogue can offer, every button's name is
 * whole on a small phone and at large text. A button's label is one line unless told otherwise, and one that needed two
 * was cut without a mark.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w320dp-h2400dp-xhdpi")
class CoachButtonsFitTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate(2026, 11, 30)

    /** The three longest accessory names in the catalogue: what a selection or a swap could have to show. */
    private val longest = Library.all().filter { it.category == Category.ACCESSORY }.map { it.name }.sortedByDescending { it.length }.take(3)

    private fun cards(): List<CoachCard> {
        val more = AdvicePayload.MoreWork(MuscleGroup.TRICEPS, emptyList(), NewExercise(DayOfWeek.WEDNESDAY, longest[0], 3, 8, 12, 8.0), 0, 3)
        val swap = AdvicePayload.Swap(5, longest[2], MuscleGroup.TRICEPS, LocalDate(2026, 11, 2), longest)
        val skip = AdvicePayload.Skipped(1, 6, longest[1], SkipReason.BUSY, longest)
        fun advice(type: AdviceType, payload: AdvicePayload, id: Long) = Advice(type, null, today, "Skipped twice in four weeks for no equipment.", 0, payload, id = id, mode = TrainingMode.BODYBUILDING)
        return listOf(
            CoachCard(advice(AdviceType.MORE_WORK, more, 1), CardDetail.MoreWork(more, longest)),
            CoachCard(advice(AdviceType.SWAP, swap, 2), CardDetail.Swap(swap)),
            CoachCard(advice(AdviceType.SKIP, skip, 3), CardDetail.Skip(skip)),
        )
    }

    private fun check() {
        var scale by mutableFloatStateOf(1f)
        // One card at a time: three of them at twice the text size are taller than the test's screen, and a card that
        // runs off its end would read as cut.
        var shown by mutableIntStateOf(0)
        val all = cards()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = scale)) {
                PowertrackerTheme { CoachContent(CoachState(loading = false, cards = listOf(all[shown])), onApply = {}, onDismiss = {}) }
            }
        }
        for (s in listOf(1f, 1.3f, 2f)) for (card in all.indices) {
            scale = s
            shown = card
            compose.waitForIdle()
            val width = compose.onRoot().fetchSemanticsNode().boundsInRoot.width
            val checked = try {
                compose.assertTextsFitInEveryWindow(width)
            } catch (e: AssertionError) {
                throw AssertionError("card $card at ${width / 2} dp, text × $s: ${e.message}", e)
            }
            val verb = if (card == 0) "Add" else "Swap for"
            for (name in longest) assertTrue("card $card at $s: \"$verb $name\" was checked", "$verb $name" in checked)
        }
    }

    @Test
    fun theLongestNames_areWhole_at320dp_atEveryTextSize() = check()

    @Test
    @Config(qualifiers = "w360dp-h2400dp-xhdpi")
    fun theLongestNames_areWhole_at360dp_atEveryTextSize() = check()

    @Test
    @Config(qualifiers = "w411dp-h2400dp-xxhdpi")
    fun theLongestNames_areWhole_at411dp_atEveryTextSize() = check()
}
