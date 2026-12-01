package com.powertracker.ui.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.powertracker.data.AppSettings
import com.powertracker.data.PlanSnapshot
import com.powertracker.data.SettingsRepository
import com.powertracker.data.TrainingRepository
import com.powertracker.domain.coach.PhysiqueCoach
import com.powertracker.domain.injury.Injuries
import com.powertracker.domain.injury.Joint
import com.powertracker.domain.injury.JointLoad
import com.powertracker.domain.library.Kind
import com.powertracker.domain.library.Library
import com.powertracker.domain.model.Baseline
import com.powertracker.domain.model.Category
import com.powertracker.domain.model.Exercise
import com.powertracker.domain.model.MainLift
import com.powertracker.domain.model.PlanItem
import com.powertracker.domain.model.TrainingHistory
import com.powertracker.domain.model.TrainingMode
import com.powertracker.domain.model.liftLabel
import com.powertracker.domain.plan.SupersetHalf
import com.powertracker.domain.plan.Supersets
import com.powertracker.domain.progress.ProgressMath
import com.powertracker.domain.validation.InputValidator
import com.powertracker.ui.progress.toHalfKg
import com.powertracker.platform.systemToday
import com.powertracker.ui.library.PickerEntry
import com.powertracker.ui.library.SAVE_FAILED
import com.powertracker.ui.library.recentExerciseIds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

/**
 * One plan item on the Plan tab. [superset] is which half of a superset it is (1.24), null when it is in none;
 * [partnerName] is then the other half's exercise. [canLink] is whether "Superset with the one above" is offered.
 */
data class PlanRow(
    val item: PlanItem,
    val exerciseName: String,
    val superset: SupersetHalf? = null,
    val partnerName: String? = null,
    val canLink: Boolean = false,
    /** 1.29: the joints, among those marked as injured, that the exercise loads; empty for none. */
    val injured: List<Joint> = emptyList(),
    /** 1.29: the exercises to swap it for that load none of them ([Injuries.alternatives]); empty for a main lift and when nothing fits. */
    val alternatives: List<String> = emptyList(),
)

/** The catalogue's strict press as a Known bests row before it has a row of its own: stored nowhere (id 0). */
internal val CATALOGUE_STRICT_PRESS: Exercise =
    requireNotNull(Library.find(liftLabel(MainLift.STRICT_PRESS))) { "Strict press is missing from the catalogue" }
        .let { Exercise(0, it.name, it.category, it.parentLift, it.muscles, isBuiltIn = true) }

/** Each stored row's best ([ProgressMath.knownBest] of its lift, to the half kilo, as Progress rounds), by id. */
internal fun knownBests(rows: List<Exercise>, history: TrainingHistory): Map<Long, Double> {
    val byLift = rows.mapNotNull { it.mainLift }.distinct().associateWith { ProgressMath.knownBest(history, it)?.toHalfKg() }
    return rows.filter { it.id != 0L }.mapNotNull { row -> row.mainLift?.let(byLift::get)?.let { row.id to it } }.toMap()
}

data class DaySection(val day: DayOfWeek, val rows: List<PlanRow>)

data class PlanUiState(
    val sections: List<DaySection> = emptyList(),
    /** Non-archived exercises, for the picker. */
    val exercises: List<Exercise> = emptyList(),
    /** Exercise ids, most recently logged first, for the picker's "Your exercises". */
    val recentIds: List<Long> = emptyList(),
    /**
     * The main lifts' own exercises (squat, bench, deadlift and, once it has a row, strict press), for "Set a known best".
     * With the strict press switch on and no strict press row yet, the catalogue's strict press ([CATALOGUE_STRICT_PRESS],
     * id 0) comes last: its Set best makes its row.
     */
    val mainExercises: List<Exercise> = emptyList(),
    /**
     * The best e1RM of each row's lift to the half kilo ([ProgressMath.knownBest]: the higher of the typed best and the
     * best logged), by exercise id. A row with no best has no entry and shows no line.
     */
    val bests: Map<Long, Double> = emptyMap(),
    val defaultRpe: Double = 8.0,
    /** The days the lifter trains on this side, from Settings; a day can have plan items without being one. */
    val trainingDays: Set<DayOfWeek> = emptySet(),
    /** The side whose plan this is: the one the app is on. */
    val mode: TrainingMode = TrainingMode.POWERLIFTING,
    /** False only for the screen's first frame, before the stored plan is read: nothing is called empty until then. */
    val loaded: Boolean = true,
) {
    /** This side has no plan items: the screen offers a template (both sides) and the builder (bodybuilding). */
    val emptyPlan: Boolean get() = loaded && sections.all { it.rows.isEmpty() }

    /** The bodybuilding side has no plan yet: the screen invites the lifter to fill it, day by day. */
    val emptySide: Boolean get() = mode == TrainingMode.BODYBUILDING && emptyPlan
}

/** How adding an exercise from the Exercises tab went. */
enum class PlanAdd {
    ADDED,

    /** The exercise is already on that day; nothing was added. */
    ALREADY_THERE,

    /** The write failed; nothing was changed. */
    FAILED,
}

class PlanViewModel(
    private val training: TrainingRepository,
    private val settings: SettingsRepository,
    /** Undo after a whole-plan replace ([undoPlanReplace]); a test can make it fail. Before [today], which tests pass last. */
    private val undoReplace: suspend (PlanSnapshot) -> Boolean = { snapshot -> undoPlanReplace(training, settings, snapshot) },
    private val today: () -> LocalDate = ::systemToday,
) : ViewModel() {

    private val _messages = Channel<String>(Channel.BUFFERED)

    /** One-line messages for the screen's snackbar: a save that failed ([SAVE_FAILED]). */
    val messages: Flow<String> = _messages.receiveAsFlow()

    /**
     * The snackbar's Undo after a template or builder save: puts [snapshot]'s plan, skip links and days back on its own
     * side, whichever side the app is on now. Not cut short by leaving Plan. A stale Undo does nothing; a failed one
     * changes nothing and says [UNDO_FAILED].
     */
    fun undo(snapshot: PlanSnapshot) {
        viewModelScope.launch {
            val ok = withContext(NonCancellable) { runCatching { undoReplace(snapshot) }.isSuccess }
            if (!ok) _messages.send(UNDO_FAILED)
        }
    }

    /** True while [addOnce] is saving; further calls are ignored until it has answered. */
    private val adding = MutableStateFlow(false)

    /** The side the app is on: each keeps its own plan and days (bodybuilding mode spec §6, §7.3). */
    val state: StateFlow<PlanUiState> = combine(training.plans(), training.history(), settings.settings) { plans, history, s ->
        build(s.trainingMode, plans.of(s.trainingMode), history, s)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlanUiState(loaded = false))

    private fun build(mode: TrainingMode, plan: List<PlanItem>, history: TrainingHistory, s: AppSettings): PlanUiState {
        val exercises = history.exercises.values.sortedBy { it.id }
        val names = exercises.associate { it.id to it.name }
        val byDay = plan.groupBy { it.weekday }
        val days = (s.activeTrainingDays + byDay.keys).sorted()
        val stored = exercises.filter { it.isMainLift }
        // The Progress switch on brings strict press, as the catalogue has it, until it has a row of its own.
        val main = if (s.showStrictPress && stored.none { it.mainLift == MainLift.STRICT_PRESS }) stored + CATALOGUE_STRICT_PRESS else stored
        // Supersets (1.24): each half names the other, and an item that could be linked to the one above offers it.
        val name = { id: Long -> names[id] ?: "Unknown exercise" }
        val halves = buildMap {
            for (pair in Supersets.pairs(plan)) {
                put(pair.first.id, SupersetHalf.FIRST to name(pair.second.exerciseId))
                put(pair.second.id, SupersetHalf.SECOND to name(pair.first.exerciseId))
            }
        }
        // Injuries (1.29): which planned exercises load a joint marked as injured, and what could take their place.
        val around = HashMap<Long, Pair<List<Joint>, List<String>>>()
        fun aroundOf(exerciseId: Long) = around.getOrPut(exerciseId) {
            val exercise = history.exercises[exerciseId]
            val loaded = exercise?.let { JointLoad.loaded(it, s.injured) }.orEmpty()
            loaded to (if (exercise != null && loaded.isNotEmpty()) Injuries.alternatives(exercise, plan, history.exercises, mode, s.injured) else emptyList())
        }
        return PlanUiState(
            sections = days.map { day ->
                DaySection(
                    day,
                    Supersets.ordered(byDay[day].orEmpty()).map {
                        val (loaded, alternatives) = aroundOf(it.exerciseId)
                        PlanRow(it, name(it.exerciseId), halves[it.id]?.first, halves[it.id]?.second, Supersets.canLink(plan, it.id), loaded, alternatives)
                    },
                )
            },
            exercises = exercises.filter { !it.archived },
            recentIds = recentExerciseIds(history),
            mainExercises = main,
            bests = knownBests(main, history),
            defaultRpe = s.defaultRpe,
            trainingDays = s.activeTrainingDays,
            mode = mode,
        )
    }

    /**
     * What picking [entry] for [day] fills the add form with, stored nowhere (id 0): 3 × 5 for a compound lift,
     * 3 × 10 for an accessory, at the default RPE; on the bodybuilding side 3 × 8–12 @ 8 for anything.
     */
    fun draft(day: DayOfWeek, entry: PickerEntry): PlanItem =
        newItem(state.value.mode, day, entry, state.value.defaultRpe, nextOrder(day))

    /**
     * Adds [entry] at the end of [day] with the numbers chosen in the add form. A catalogue exercise gets its row, if
     * it has none yet, in the same transaction. [repsHigh] is the top of a range (bodybuilding side), never below
     * [reps]; fixed reps keep it null. [onAdded] runs once it is stored, after the write, not inside it.
     *
     * The side and the place at the end of the day are read from what is stored, not from [state]: a form restored
     * after the process was killed can be on screen before [state] has its first value. If the write fails, nothing is
     * stored and [onFailed] runs instead of [onAdded]: by default [messages] says so ([saySaveFailed]). The add form
     * passes its own, which says it over the form, and has Plan say it only if the form has gone (as Change does).
     */
    fun add(day: DayOfWeek, entry: PickerEntry, sets: Int, reps: Int, rpe: Double, repsHigh: Int?, onAdded: () -> Unit = {}, onFailed: () -> Unit = ::saySaveFailed) {
        write(onFailed, onDone = onAdded, say = false) {
            val mode = settings.settings.first().trainingMode
            val order = (training.plan(mode).first().filter { it.weekday == day }.maxOfOrNull { it.order } ?: -1) + 1
            val item = newItem(mode, day, entry, rpe, order)
                .copy(sets = sets, reps = reps, targetRpe = rpe, repsHigh = repsHigh?.coerceAtLeast(reps))
            training.savePlanItem(item, entry.catalogueName)
        }
    }

    /**
     * Adding from the Exercises tab, where the day is chosen after the exercise: [draft]'s defaults and the
     * same single transaction, but an exercise already on [day] is left alone, and [onResult] hears how
     * it went, once. A second call before that (a double tap) does nothing. Read from what is stored at
     * the moment of the call, so it does not depend on this view model's screen being shown.
     */
    fun addOnce(day: DayOfWeek, entry: PickerEntry, onResult: (PlanAdd) -> Unit) {
        if (!adding.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            val result = try {
                // After whatever else this tap set off: a second tap in the same frame meets the guard, however fast the store answers.
                yield()
                val mode = settings.settings.first().trainingMode
                val onDay = training.plan(mode).first().filter { it.weekday == day }
                // The row a catalogue name would be saved to (the oldest live one, as CatalogueResolver picks it), if it has one yet.
                val name = entry.catalogueName
                val rowId = if (name == null) entry.exerciseId else training.exercises().first().filter { !it.archived && it.name.equals(name, ignoreCase = true) }.minOfOrNull { it.id }
                if (rowId != null && onDay.any { it.exerciseId == rowId }) {
                    PlanAdd.ALREADY_THERE
                } else {
                    val order = (onDay.maxOfOrNull { it.order } ?: -1) + 1
                    training.savePlanItem(newItem(mode, day, entry.copy(exerciseId = rowId), settings.settings.first().defaultRpe, order), name)
                    PlanAdd.ADDED
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A failed write must not crash the app: nothing was saved, and the lifter is told.
                PlanAdd.FAILED
            } finally {
                adding.value = false
            }
            onResult(result)
        }
    }

    private fun newItem(mode: TrainingMode, day: DayOfWeek, entry: PickerEntry, defaultRpe: Double, order: Int) = when (mode) {
        TrainingMode.POWERLIFTING ->
            PlanItem(0, day, entry.exerciseId ?: 0, entry.defaultSets, entry.defaultReps, defaultRpe.coerceIn(MIN_RPE, MAX_RPE), order)
        // The owner's numbers for this side: 3 sets of 8–12 at RPE 8 (bodybuilding mode spec §2, §7.3).
        TrainingMode.BODYBUILDING ->
            PlanItem(0, day, entry.exerciseId ?: 0, BODYBUILDING_SETS, BODYBUILDING_REPS_LOW, BODYBUILDING_RPE, order, mode, BODYBUILDING_REPS_HIGH)
    }

    /**
     * Updates [existing] in place. [exercise] is set when the exercise itself was changed. [repsHigh] is the top of a
     * range (bodybuilding side); fixed reps keep it null.
     */
    fun save(existing: PlanItem, exercise: PickerEntry?, sets: Int, reps: Int, rpe: Double, repsHigh: Int? = existing.repsHigh) {
        val item = existing.copy(
            exerciseId = exercise?.exerciseId ?: existing.exerciseId, sets = sets, reps = reps, targetRpe = rpe,
            repsHigh = repsHigh?.coerceAtLeast(reps),
        )
        write { training.savePlanItem(item, exercise?.catalogueName) }
    }

    private fun nextOrder(day: DayOfWeek): Int =
        (state.value.sections.firstOrNull { it.day == day }?.rows?.maxOfOrNull { it.item.order } ?: -1) + 1

    fun delete(item: PlanItem) {
        write { training.deletePlanItem(item.id) }
    }

    /**
     * Links [item] to the one above it as a superset, or takes the link off the pair it is the second half of (1.24).
     * A link that cannot be made (nothing above it, the same exercise, either already in a pair) changes nothing.
     */
    fun setSuperset(item: PlanItem, linked: Boolean) {
        write { training.setSuperset(item.id, linked) }
    }

    /**
     * Swaps [item]'s exercise for [choice], one of its row's alternatives (1.29: a way round a joint marked as injured),
     * on every day of its side that has it, sets and reps kept. Read and written in one transaction, so it is worked out
     * on the plan as stored now; [messages] then says what happened: the swap, that the plan changed meanwhile and
     * nothing was swapped, or that it could not be saved. Not cut short by leaving Plan.
     */
    fun swapAround(item: PlanItem, choice: String) {
        viewModelScope.launch {
            val message = try {
                withContext(NonCancellable) {
                    training.inTransaction {
                        val exercises = training.exercises().first().associateBy { it.id }
                        val exercise = exercises[item.exerciseId] ?: return@inTransaction PhysiqueCoach.NOTHING_SWAPPED
                        val change = Injuries.swap(exercise, choice, training.plan(item.mode).first(), exercises, item.mode, settings.settings.first().injured)
                        if (change.changed) training.applyPlanChange(change)
                        change.message
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SAVE_FAILED
            }
            _messages.send(message)
        }
    }

    /**
     * Swaps [item] with its neighbour in the given direction (-1 up, +1 down): both orders in one transaction, or neither.
     * A superset the move breaks is unlinked (1.24): the moved item's own, and one it was moved into.
     */
    fun move(item: PlanItem, direction: Int) {
        val rows = state.value.sections.firstOrNull { it.day == item.weekday }?.rows ?: return
        val i = rows.indexOfFirst { it.item.id == item.id }
        val other = rows.getOrNull(i + direction)?.item ?: return
        if (i < 0) return
        write {
            training.inTransaction {
                training.keepingLinks(item.mode) {
                    training.savePlanItem(item.copy(order = other.order))
                    training.savePlanItem(other.copy(order = item.order))
                }
            }
        }
    }

    /**
     * Creates a custom exercise and reports it as a picker entry, ready for the add form or [save]. A name the
     * catalogue knows (a name or an alias, ignoring case) is not made again: the catalogue's entry is
     * reported instead, tied to its oldest live row if it has one, and gets its row like any other
     * catalogue exercise when it is saved. If the save fails, [onCreated] is not called and [onFailed] runs: by default
     * [messages] says so. A caller whose window says it ([HeldFailures]) passes its own, and Plan's snackbar is then
     * told only of a failure no window of its own put on screen ([saySaveFailed]).
     */
    fun addCustomExercise(name: String, category: Category, parentLift: MainLift?, muscles: List<String>, onFailed: () -> Unit = ::saySaveFailed, onCreated: (PickerEntry) -> Unit) {
        val trimmed = name.trim()
        val known = Library.find(trimmed)
        if (known != null) {
            val row = state.value.exercises.filter { !it.archived && it.name.equals(known.name, ignoreCase = true) }.minByOrNull { it.id }
            onCreated(PickerEntry(known.name, known.muscles, known.kind, known, row?.id))
            return
        }
        viewModelScope.launch {
            val id = try {
                training.addExercise(Exercise(0, trimmed, category, parentLift, muscles, isBuiltIn = false))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A failed write must not crash the app: nothing was saved, no form opens, and the lifter is told.
                onFailed()
                return@launch
            }
            onCreated(PickerEntry(trimmed, muscles, if (category == Category.ACCESSORY) Kind.ACCESSORY else Kind.COMPOUND, library = null, exerciseId = id))
        }
    }

    /** Says "Couldn't save — try again." in Plan's snackbar: a failure that no window over Plan has put on screen. */
    fun saySaveFailed() {
        _messages.trySend(SAVE_FAILED)
    }

    /**
     * Ignores values the dialog would not accept (non-finite, 0 or below, above 500 kg). Id 0 is the catalogue's strict
     * press, stored nowhere yet ([CATALOGUE_STRICT_PRESS]): its row is found, restored or made as any catalogue pick's
     * is, in the same transaction as the best.
     */
    fun setBaseline(mainExerciseId: Long, e1rmKg: Double) {
        if (!InputValidator.isValidBaselineKg(e1rmKg)) return
        write {
            if (mainExerciseId == 0L) {
                training.inTransaction {
                    val id = training.resolveCatalogue(CATALOGUE_STRICT_PRESS.name)
                    training.setBaseline(Baseline(id, e1rmKg, today()))
                }
            } else {
                training.setBaseline(Baseline(mainExerciseId, e1rmKg, today()))
            }
        }
    }

    /**
     * Runs one of Plan's writes ([add], [save], [delete], [move], [setBaseline]). A failure must not crash the app: it is
     * caught, [messages] says so (unless [say] is false: [onFailed] says it then) and [onFailed] runs. Cancelling is passed
     * on. [onDone] runs once the write has worked, outside the catch: whatever it does after the store can never be told
     * as a failed save.
     */
    private fun write(onFailed: () -> Unit = {}, onDone: () -> Unit = {}, say: Boolean = true, block: suspend () -> Unit) {
        viewModelScope.launch {
            val stored = try {
                block()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (stored) {
                onDone()
            } else {
                if (say) _messages.send(SAVE_FAILED)
                onFailed()
            }
        }
    }

    companion object {
        const val MIN_RPE = 6.0
        const val MAX_RPE = 10.0
        const val BODYBUILDING_SETS = 3
        const val BODYBUILDING_REPS_LOW = 8
        const val BODYBUILDING_REPS_HIGH = 12
        const val BODYBUILDING_RPE = 8.0

        fun factory(training: TrainingRepository, settings: SettingsRepository, today: () -> LocalDate = ::systemToday): ViewModelProvider.Factory =
            viewModelFactory { initializer { PlanViewModel(training, settings, today = today) } }
    }
}
