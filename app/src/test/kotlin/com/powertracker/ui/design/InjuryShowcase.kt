package com.powertracker.ui.design

import androidx.compose.runtime.Composable
import com.powertracker.data.AppSettings
import com.powertracker.domain.injury.Joint
import com.powertracker.domain.injury.JointLoad
import com.powertracker.domain.model.Category
import com.powertracker.domain.model.Exercise
import com.powertracker.domain.model.PlanItem
import com.powertracker.domain.plates.PlateLoader
import com.powertracker.ui.coach.CoachContent
import com.powertracker.ui.coach.CoachState
import com.powertracker.ui.coach.InjuryNote
import com.powertracker.ui.plan.DaySection
import com.powertracker.ui.plan.PlanContent
import com.powertracker.ui.plan.PlanRow
import com.powertracker.ui.plan.PlanUiState
import com.powertracker.ui.plan.SettingsContent
import com.powertracker.ui.plan.SwapAroundContent
import com.powertracker.ui.today.SetEditor
import com.powertracker.ui.today.TodayActions
import com.powertracker.ui.today.TodayContent
import com.powertracker.ui.today.TodayItem
import com.powertracker.ui.today.TodayState
import kotlinx.datetime.DayOfWeek

/*
 * Working around an injury (1.29): one day with a sore shoulder marked in Settings, on the four screens. What each
 * exercise loads is the domain's answer, not written here, so the pictures cannot say what the app would not.
 */

private val INJURED = setOf(Joint.SHOULDER)

/** The day's three exercises: the bench and the overhead extension load the shoulder; the leg extension does not. */
private val DAY = listOf(
    Triple(Exercise(1, "Bench", Category.BENCH, null, emptyList(), isBuiltIn = true), 4 to 6, 100.0),
    Triple(Exercise(2, "Cable overhead triceps extension", Category.ACCESSORY, null, emptyList(), isBuiltIn = true), 3 to 12, 25.0),
    Triple(Exercise(3, "Leg extension", Category.ACCESSORY, null, emptyList(), isBuiltIn = true), 3 to 12, 60.0),
)

/** Triceps work that leaves the shoulder alone, in the order Plan's sheet offers it for the overhead extension. */
internal val AROUND_THE_SHOULDER = listOf("Rope pushdown", "Triceps pushdown", "Skull crusher")

private fun planItem(i: Int) = DAY[i].let { (exercise, dose, _) -> PlanItem(10L + i, DayOfWeek.WEDNESDAY, exercise.id, dose.first, dose.second, 8.0, i) }

private fun planRows() = DAY.indices.map { i ->
    require(AROUND_THE_SHOULDER.none { JointLoad.loads(Exercise(0, it, Category.ACCESSORY, null, emptyList(), isBuiltIn = true), INJURED) })
    val exercise = DAY[i].first
    val marks = JointLoad.loaded(exercise, INJURED)
    PlanRow(planItem(i), exercise.name, injured = marks, alternatives = if (marks.isNotEmpty() && exercise.category == Category.ACCESSORY) AROUND_THE_SHOULDER else emptyList())
}

/** Settings with the shoulder marked. */
@Composable
fun SettingsInjuryShowcase() {
    SettingsContent(AppSettings(changePlates = true, injured = INJURED), onUpdate = {}, onExport = {}, onRestore = {}, onBack = {}, onInjury = { _, _ -> })
}

/** Today: the open bench card says what it loads and that its weight is held; the folded overhead extension has the mark. */
@Composable
fun TodayInjuryShowcase() {
    val items = DAY.indices.map { i ->
        val (exercise, dose, weight) = DAY[i]
        TodayItem(
            exercise = exercise, planned = planItem(i), suggestion = null, sets = emptyList(), editor = SetEditor(weight, dose.second, 8.0),
            targetSets = dose.first, perSide = PlateLoader.perSide(weight, changePlates = false), lastWeightKg = weight,
            injured = JointLoad.loaded(exercise, INJURED),
        )
    }
    TodayContent(TodayState(SHOWCASE_DATE, loading = false, sessionId = 1, items = items), TodayActions())
}

/** Plan: the two rows that load the shoulder say so over their names. */
@Composable
fun PlanInjuryShowcase() {
    val state = PlanUiState(sections = listOf(DaySection(DayOfWeek.WEDNESDAY, planRows())), mainExercises = listOf(DAY[0].first))
    PlanContent(state, onOpenSettings = {}, onAdd = {}, onEdit = {}, onMove = { _, _ -> }, onDelete = {}, onSetBaseline = {})
}

/** Plan's "Swap to work around it" sheet for the overhead extension. */
@Composable
fun PlanInjurySwapShowcase() = SheetShowcase(behind = { PlanInjuryShowcase() }) { SwapAroundContent(planRows()[1], onSwap = {}) }

/** Coach: the injury's own card, with what in the plan loads the shoulder and the way back out. */
@Composable
fun CoachInjuryShowcase() {
    val affected = planRows().filter { it.injured.isNotEmpty() }
    CoachContent(
        CoachState(loading = false, injuries = listOf(InjuryNote(Joint.SHOULDER, affected.map { it.exerciseName }, affected.count { it.alternatives.isNotEmpty() }))),
        onApply = {}, onDismiss = {},
    )
}
