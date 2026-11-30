package com.powertracker.ui.components

import com.powertracker.domain.model.LoadUnit
import com.powertracker.domain.model.LoggedSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadStyleAndAssistedTest {
    private fun set(weightKg: Double, reps: Int, failed: Boolean = false) =
        LoggedSet(exerciseId = 1L, weightKg = weightKg, reps = reps, rpe = 8.0, failed = failed, missPoint = null, isTopSet = false)

    @Test
    fun loadStyle_classifiesBodyweightDumbbellAssistedAndStandard() {
        assertEquals(ExerciseLoadStyle.BODYWEIGHT, loadStyleOf("Chest dip", true))
        assertEquals(ExerciseLoadStyle.BODYWEIGHT, loadStyleOf("Pull-up", true))
        assertEquals(ExerciseLoadStyle.DUMBBELL, loadStyleOf("Dumbbell bench press", true))
        assertEquals(ExerciseLoadStyle.ASSISTED, loadStyleOf("Assisted dip", true))
        assertEquals(ExerciseLoadStyle.ASSISTED, loadStyleOf("Assisted pull-up", true))
        assertEquals(ExerciseLoadStyle.ASSISTED, loadStyleOf("Band-assisted pull-up", true))
        assertEquals(ExerciseLoadStyle.ASSISTED, loadStyleOf("My assisted row", false))
        assertEquals(ExerciseLoadStyle.STANDARD, loadStyleOf("Bench", true))
    }

    @Test
    fun loadFormatting_formatsAndSpeaksBwAndAssistCleanly() {
        assertEquals("BW", formatLoadValue(0.0, LoadUnit.KG, ExerciseLoadStyle.BODYWEIGHT))
        assertEquals("BW + 10", formatLoadValue(10.0, LoadUnit.KG, ExerciseLoadStyle.BODYWEIGHT))
        assertEquals("30 assist", formatLoadValue(30.0, LoadUnit.KG, ExerciseLoadStyle.ASSISTED))
        assertEquals("plate 6 assist", formatLoadValue(6.0, LoadUnit.PLATES, ExerciseLoadStyle.ASSISTED))
        assertEquals("150", formatLoadValue(150.0, LoadUnit.KG, ExerciseLoadStyle.STANDARD))

        assertEquals("bodyweight", spokenLoadValue(0.0, LoadUnit.KG, ExerciseLoadStyle.BODYWEIGHT))
        assertEquals("bodyweight plus 12.5 kg", spokenLoadValue(12.5, LoadUnit.KG, ExerciseLoadStyle.BODYWEIGHT))
        assertEquals("25 kg assistance", spokenLoadValue(25.0, LoadUnit.KG, ExerciseLoadStyle.ASSISTED))

        assertEquals("0 = bodyweight, or enter added kg", loadHint(ExerciseLoadStyle.BODYWEIGHT, LoadUnit.KG))
        assertEquals("Weight per dumbbell (each hand)", loadHint(ExerciseLoadStyle.DUMBBELL, LoadUnit.KG))
        assertEquals("Assistance weight · less is stronger", loadHint(ExerciseLoadStyle.ASSISTED, LoadUnit.KG))
        assertNull(loadHint(ExerciseLoadStyle.STANDARD, LoadUnit.KG))
    }

    @Test
    fun assistedMath_treatsLowerAssistanceAsStronger() {
        assertTrue(AssistedMath.isBetter(set(25.0, 8), set(30.0, 12)))
        assertTrue(AssistedMath.isBetter(set(30.0, 10), set(30.0, 8)))
        assertFalse(AssistedMath.isBetter(set(35.0, 12), set(30.0, 8)))

        val best = AssistedMath.bestSet(listOf(set(20.0, 6, failed = true), set(30.0, 10), set(25.0, 8), set(25.0, 10)))
        assertEquals(set(25.0, 10), best)

        val prior = listOf(set(30.0, 10))
        assertFalse(AssistedMath.isNewPr(emptyList(), set(30.0, 10)))
        assertTrue(AssistedMath.isNewPr(prior, set(27.5, 8)))
        assertTrue(AssistedMath.isNewPr(prior, set(30.0, 11)))
        assertFalse(AssistedMath.isNewPr(prior, set(32.5, 12)))
        assertFalse(AssistedMath.isNewPr(prior, set(20.0, 8, failed = true)))

        assertEquals(27.5, AssistedMath.invertTarget(30.0, 32.5, LoadUnit.KG, 1.0, 2.5), 0.001)
        assertEquals(0.0, AssistedMath.invertTarget(2.5, 5.0, LoadUnit.KG, 1.0, 2.5), 0.001)
        assertEquals(5.0, AssistedMath.invertTarget(6.0, 7.0, LoadUnit.PLATES, 1.0, 2.5), 0.001)
        assertEquals(30.0, AssistedMath.invertTarget(30.0, 30.0, LoadUnit.KG, 1.0, 2.5), 0.001)
    }
}
