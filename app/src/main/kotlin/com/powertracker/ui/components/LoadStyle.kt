package com.powertracker.ui.components

import com.powertracker.domain.library.Equipment
import com.powertracker.domain.library.Library
import com.powertracker.domain.model.Exercise
import com.powertracker.domain.model.LoadUnit
import com.powertracker.domain.stack.PlateStack

/**
 * How an exercise's weight field is interpreted and labelled on screen (1.27):
 * - [ASSISTED]: counterweight machine ("Assisted pull-up", "Assisted dip") where less weight is stronger.
 * - [BODYWEIGHT]: bodyweight-first catalogue lift ("Chest dip", "Pull-up") where 0 = BW and > 0 = added kg.
 * - [DUMBBELL]: dumbbell-first catalogue lift where weight is per dumbbell (each hand).
 * - [STANDARD]: barbell, cable, machine, kettlebell, etc.
 */
enum class ExerciseLoadStyle { STANDARD, BODYWEIGHT, DUMBBELL, ASSISTED }

/** Matches `WarmUp.isAssisted`: the word "assisted" in the exercise name (machine counterweight). */
fun isAssistedName(name: String): Boolean {
    val n = Library.normalise(name)
    return n == "assisted" || n.startsWith("assisted ") || " assisted" in n || "-assisted" in n
}

fun loadStyleOf(exercise: Exercise): ExerciseLoadStyle = loadStyleOf(exercise.name, exercise.isBuiltIn)

fun loadStyleOf(name: String, isBuiltIn: Boolean): ExerciseLoadStyle {
    if (isAssistedName(name)) return ExerciseLoadStyle.ASSISTED
    if (!isBuiltIn) return ExerciseLoadStyle.STANDARD
    val first = Library.find(name)?.equipment?.firstOrNull()
    return when (first) {
        Equipment.BODYWEIGHT -> ExerciseLoadStyle.BODYWEIGHT
        Equipment.DUMBBELL -> ExerciseLoadStyle.DUMBBELL
        else -> ExerciseLoadStyle.STANDARD
    }
}

/** Subtle helper line shown on Today's open card for bodyweight, dumbbell, and assisted exercises. */
fun loadHint(style: ExerciseLoadStyle, unit: LoadUnit = LoadUnit.KG): String? = when {
    style == ExerciseLoadStyle.ASSISTED -> "Assistance weight · less is stronger"
    unit == LoadUnit.PLATES -> null
    style == ExerciseLoadStyle.BODYWEIGHT -> "0 = bodyweight, or enter added kg"
    style == ExerciseLoadStyle.DUMBBELL -> "Weight per dumbbell (each hand)"
    else -> null
}

/** Formats the load portion of a set row ("BW", "BW + 10", "30 assist", "plate 6 assist", or "150"). */
fun formatLoadValue(weightKg: Double, unit: LoadUnit = LoadUnit.KG, style: ExerciseLoadStyle = ExerciseLoadStyle.STANDARD): String = when {
    unit == LoadUnit.PLATES -> {
        val base = PlateStack.text(weightKg)
        if (style == ExerciseLoadStyle.ASSISTED) "$base assist" else base
    }
    style == ExerciseLoadStyle.BODYWEIGHT -> if (weightKg <= 0.0) "BW" else "BW + ${formatKg(weightKg)}"
    style == ExerciseLoadStyle.ASSISTED -> "${formatKg(weightKg)} assist"
    else -> formatKg(weightKg)
}

/** Spoken load phrase for TalkBack. */
fun spokenLoadValue(weightKg: Double, unit: LoadUnit = LoadUnit.KG, style: ExerciseLoadStyle = ExerciseLoadStyle.STANDARD): String = when {
    unit == LoadUnit.PLATES -> {
        val base = PlateStack.spoken(weightKg)
        if (style == ExerciseLoadStyle.ASSISTED) "$base assistance" else base
    }
    style == ExerciseLoadStyle.BODYWEIGHT -> if (weightKg <= 0.0) "bodyweight" else "bodyweight plus ${formatKg(weightKg)} kg"
    style == ExerciseLoadStyle.ASSISTED -> "${formatKg(weightKg)} kg assistance"
    else -> "${formatKg(weightKg)} kg"
}
