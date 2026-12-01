package com.powertracker.domain.injury

import com.powertracker.domain.coach.PhysiqueCoach
import com.powertracker.domain.coach.PlanChange
import com.powertracker.domain.coach.SkipCoach
import com.powertracker.domain.library.Library
import com.powertracker.domain.model.AdvicePayload
import com.powertracker.domain.model.Exercise
import com.powertracker.domain.model.PlanItem
import com.powertracker.domain.model.Skip
import com.powertracker.domain.model.TrainingHistory
import com.powertracker.domain.model.TrainingMode
import com.powertracker.domain.model.on
import kotlinx.datetime.LocalDate

/** A planned exercise that loads an injured joint: the [joints] of the injured ones it loads, in the enum's order. */
data class Affected(val exercise: Exercise, val joints: List<Joint>)

/**
 * Working around an injury (1.29): what the coach does with the joints the lifter has marked as injured
 * ([com.powertracker.domain.coach.CoachSettings.injured]), by [JointLoad]'s table of which exercise loads which joint.
 *
 * - **No increase.** An exercise that loads an injured joint is held as a pain skip holds one ([held]): where the
 *   coach would add weight or a rep, the target repeats instead; a decrease still applies.
 * - **Never suggested.** No new exercise, swap alternative or selection names one ([allows]); a card stored before the
 *   injury was marked is read through [offered] and [shows] when it is drawn.
 * - **Not a stall.** A lift held on purpose has not stalled: no stall or weak-point card for a main lift that loads
 *   an injured joint, no stuck card for an accessory that does, and no extra set on one.
 * - **A way round.** [alternatives] are the exercises to swap an affected accessory for, none of which loads an
 *   injured joint; a main lift is never swapped out, as nowhere else in the coach.
 *
 * None of this is medical advice, and nothing here says an exercise is safe for an injury: the apps say what loads the
 * joint and keep [Library.SAFETY_LINE].
 */
object Injuries {
    /** Whether the coach may name [exercise]: it loads none of [injured]. */
    fun allows(exercise: Exercise, injured: Set<Joint>): Boolean = !JointLoad.loads(exercise, injured)

    /** As [allows], for a catalogue exercise by [name]; a name not in the catalogue is allowed (nothing is known of it). */
    fun allows(name: String, injured: Set<Joint>): Boolean =
        injured.isEmpty() || Library.find(name)?.let { e -> JointLoad.of(e).none { it in injured } } ?: true

    /**
     * Whether the coach holds [exerciseId]'s weight on [today]: a pain skip holds it ([SkipCoach.held]), or it loads
     * one of [injured].
     */
    fun held(exerciseId: Long, skips: List<Skip>, history: TrainingHistory, today: LocalDate, injured: Set<Joint>): Boolean =
        SkipCoach.held(exerciseId, skips, history, today) || (history.exercises[exerciseId]?.let { JointLoad.loads(it, injured) } ?: false)

    /** The names of [alternatives] the coach may still offer: a stored card's list, read when it is drawn. */
    fun offered(alternatives: List<String>, injured: Set<Joint>): List<String> = alternatives.filter { allows(it, injured) }

    /**
     * Whether a stored card still has something to offer with [injured] marked. More work: not when it adds a set to
     * an exercise that loads one, nor when the exercise it adds does and [choices] (its selection as it is now) is
     * empty. A stuck exercise's swap: not when the exercise itself is held for an injury, nor with no alternative left.
     * A skip card stays: it says what happened, with or without alternatives. A stalled lift's accessories: not when
     * one of them loads a marked joint (they are added together). A weak point: not when its lift loads one. Every
     * other card (a deload, a re-entry) is not about one exercise. [exercises] is not read for those last two.
     */
    fun shows(payload: AdvicePayload, exercises: Map<Long, Exercise>, injured: Set<Joint>, choices: List<String> = emptyList()): Boolean {
        if (injured.isEmpty()) return true
        return when (payload) {
            is AdvicePayload.MoreWork -> {
                val new = payload.newExercise
                payload.addSets.none { add -> exercises[add.exerciseId]?.let { JointLoad.loads(it, injured) } ?: false } &&
                    (new == null || allows(new.name, injured) || choices.isNotEmpty())
            }
            is AdvicePayload.Swap -> (exercises[payload.exerciseId]?.let { allows(it, injured) } ?: true) && offered(payload.alternatives, injured).isNotEmpty()
            // A stalled lift's accessories are added together, so the card is whole or not there: one that loads a
            // marked joint keeps it back.
            is AdvicePayload.Accessories -> payload.items.all { allows(it.exerciseName, injured) }
            // A weak point to build up is its lift; one that loads a marked joint is held, not built up.
            is AdvicePayload.WeakPoint -> JointLoad.LIFTS.getValue(payload.lift).none { it in injured }
            else -> true
        }
    }

    /**
     * [mode]'s planned exercises that load one of [injured], each once, in plan order (weekday, order): what the apps
     * mark and the Coach card counts.
     */
    fun affected(plan: List<PlanItem>, exercises: Map<Long, Exercise>, mode: TrainingMode, injured: Set<Joint>): List<Affected> {
        if (injured.isEmpty()) return emptyList()
        return plan.on(mode).sortedWith(compareBy({ it.weekday }, { it.order }, { it.id })).map { it.exerciseId }.distinct()
            .mapNotNull { id -> exercises[id] }
            .mapNotNull { e -> JointLoad.loaded(e, injured).takeIf { it.isNotEmpty() }?.let { Affected(e, it) } }
    }

    /**
     * Up to [PhysiqueCoach.ALTERNATIVES] exercises to swap [exercise] for on [mode]'s side of [plan], best first, none
     * of which loads one of [injured]: for the same body part, the same kind of movement first, not already in the plan,
     * done with equipment the plan uses ([PhysiqueCoach.swapAlternatives]). Empty for a main lift, which is never
     * swapped out, and when nothing fits.
     */
    fun alternatives(exercise: Exercise, plan: List<PlanItem>, exercises: Map<Long, Exercise>, mode: TrainingMode, injured: Set<Joint>): List<String> {
        if (exercise.isMainLift) return emptyList()
        return PhysiqueCoach.swapAlternatives(exercise, plan.on(mode), exercises, mode, injured).take(PhysiqueCoach.ALTERNATIVES).map { it.name }
    }

    /**
     * [exercise] swapped for [choice], one of its [alternatives] as they are now, in every [mode] plan item that holds
     * it ([PhysiqueCoach.swap]: weekday, order, sets, reps and RPE kept). A choice no longer among them changes nothing.
     */
    fun swap(exercise: Exercise, choice: String, plan: List<PlanItem>, exercises: Map<Long, Exercise>, mode: TrainingMode, injured: Set<Joint>): PlanChange {
        val now = alternatives(exercise, plan, exercises, mode, injured)
        if (now.none { Library.normalise(it) == Library.normalise(choice) }) return PlanChange(emptyList(), emptyList(), emptyList(), PhysiqueCoach.NOTHING_SWAPPED, false)
        return PhysiqueCoach.swap(exercise.id, exercise.name, now, choice, mode, plan, exercises)
    }
}
