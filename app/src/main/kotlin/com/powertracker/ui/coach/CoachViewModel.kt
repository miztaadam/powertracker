package com.powertracker.ui.coach

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.powertracker.data.AdviceRepository
import com.powertracker.data.AppSettings
import com.powertracker.data.SettingsRepository
import com.powertracker.data.TrainingRepository
import com.powertracker.data.setInjury
import com.powertracker.domain.injury.Injuries
import com.powertracker.domain.injury.Joint
import com.powertracker.domain.coach.AccessoryMap
import com.powertracker.domain.coach.Coach
import com.powertracker.domain.coach.Coaching
import com.powertracker.domain.coach.PhysiqueCoach
import com.powertracker.domain.coach.WeakPointRule
import com.powertracker.domain.history.HistoryStats
import com.powertracker.domain.library.Library
import com.powertracker.domain.model.AccessoryPrescription
import com.powertracker.domain.model.Advice
import com.powertracker.domain.model.AdvicePayload
import com.powertracker.domain.model.AdviceStatus
import com.powertracker.domain.model.AdviceType
import com.powertracker.domain.model.Exercise
import com.powertracker.domain.model.MainLift
import com.powertracker.domain.model.MissPoint
import com.powertracker.domain.model.PlanItem
import com.powertracker.domain.model.TrainingMode
import com.powertracker.domain.model.on
import com.powertracker.platform.systemToday
import com.powertracker.ui.library.SAVE_FAILED
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toJavaDayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** One lift as a share of another, against the typical range for that pair. */
data class RatioUi(val numerator: MainLift, val denominator: MainLift, val valuePct: Int, val lowPct: Int, val highPct: Int)

/** The figures a card shows under its reason; one shape per advice type. */
sealed interface CardDetail {
    /** [trend] is the best weekly e1RM for up to the last six trained weeks, oldest first. */
    data class Stall(val trend: List<Float>, val e1rmKg: Double?, val prescriptions: List<AccessoryPrescription>) : CardDetail

    data class Deload(val volumePct: Int, val loadPct: Int) : CardDetail

    data class ReEntry(val loadPct: Int) : CardDetail

    /** [additions] is what Apply would add to the plan; [muscles] goes with [missPoint]. */
    data class WeakPoint(
        val ratio: RatioUi?,
        val missPoint: MissPoint?,
        val muscles: List<String>,
        val additions: List<AccessoryPrescription>,
    ) : CardDetail

    /**
     * More work for a lagging body part (stage 3, bodybuilding side): what Add to plan would change. [choices] (1.28) is
     * the selection a card that adds an exercise offers, the coach's pick first ([PhysiqueCoach.moreWorkChoices], worked
     * out from the plan as it is now); with fewer than two the card is the one-exercise card it always was.
     */
    data class MoreWork(val payload: AdvicePayload.MoreWork, val choices: List<String> = emptyList()) : CardDetail

    /** A stuck exercise and the alternatives to swap it for (stage 3, bodybuilding side). */
    data class Swap(val payload: AdvicePayload.Swap) : CardDetail

    /** A skipped planned exercise (1.13): its alternatives to swap it for, or none (Dismiss only), on either side. */
    data class Skip(val payload: AdvicePayload.Skipped) : CardDetail
}

data class CoachCard(val advice: Advice, val detail: CardDetail)

data class CoachState(
    val loading: Boolean = true,
    val cards: List<CoachCard> = emptyList(),
    /** The welcome-back card for the side the app is on, shown above the advice (bodybuilding mode spec §7.7). */
    val welcomeBack: Boolean = false,
    /** A bodybuilding check-in is due (stage 3): its card leads the feed. Never on the powerlifting side. */
    val checkInDue: Boolean = false,
    /** 1.29: one note per joint marked as injured, in the joints' own order, over the advice. */
    val injuries: List<InjuryNote> = emptyList(),
)

/**
 * A joint marked as injured (1.29) and what it touches in the plan of the side the app is on: the planned exercises
 * that load it, by name, in plan order. [swappable] is how many of them have an alternative that loads no marked joint.
 */
data class InjuryNote(val joint: Joint, val affected: List<String>, val swappable: Int)

class CoachViewModel(
    private val training: TrainingRepository,
    private val advice: AdviceRepository,
    private val settings: SettingsRepository,
    private val today: () -> LocalDate = ::systemToday,
) : ViewModel() {

    private val _messages = Channel<String>(Channel.BUFFERED)

    /** One-line confirmations for a snackbar ("Added 2 exercises to Wednesday"). */
    val messages: Flow<String> = _messages.receiveAsFlow()

    private val _applied = Channel<Long>(Channel.BUFFERED)

    /** The id of each advice once its Apply or Swap is stored: one per apply, never for a tap that applied nothing. */
    val applied: Flow<Long> = _applied.receiveAsFlow()

    /**
     * Advice being applied or dismissed. Its card leaves the feed at once, so it cannot be tapped
     * twice and does not redraw while its accessories land in the plan; it comes back if the work fails.
     */
    private val busy = MutableStateFlow(emptySet<Long>())

    /**
     * The feed is the advice of the side the app is on, with every deload, and every easing back in from a break this
     * side was trained before ([Coaching.feedFor]).
     */
    val state: StateFlow<CoachState> =
        combine(combine(advice.open(), busy, training.checkIns(), ::Triple), training.history(), training.plans(), training.exercises(), settings.settings) { (open, busy, checkIns), history, plans, exercises, s ->
            val mode = s.trainingMode
            val plan = plans.of(mode)
            // The cards' trends and ratios are powerlifting figures: bodybuilding sessions do not touch them (spec §5.3).
            val stats = HistoryStats(history.on(TrainingMode.POWERLIFTING))
            val date = today()
            val byId = exercises.associateBy { it.id }
            val cards = Coaching.feedFor(open, mode, history)
                .filter { it.type in FEED_ORDER && it.id !in busy && !expired(it, date) }
                .sortedWith(compareBy<Advice> { FEED_ORDER.indexOf(it.type) }.thenByDescending { it.createdAt }.thenByDescending { it.id })
                .mapNotNull { a -> detail(a, stats, date, plan, exercises, plans.bodybuilding, s.injured)?.let { CoachCard(a, it) } }
                // 1.29: a card with nothing left to offer around a joint marked as injured is not shown; it comes back with the mark off.
                .filter { card -> Injuries.shows(card.advice.payload, byId, s.injured, (card.detail as? CardDetail.MoreWork)?.choices.orEmpty()) }
            val injuries = Joint.entries.filter { it in s.injured }.map { joint ->
                val affected = Injuries.affected(plan, byId, mode, setOf(joint))
                // Around every joint marked, not this one alone: what Plan offers.
                InjuryNote(joint, affected.map { it.exercise.name }, affected.count { Injuries.alternatives(it.exercise, plan, byId, mode, s.injured).isNotEmpty() })
            }
            CoachState(
                loading = false, cards = cards, injuries = injuries, welcomeBack = Coaching.welcomeBack(s.leftOn(mode), date, plan.isNotEmpty(), Coaching.firstSessionOn(mode, history)),
                checkInDue = mode == TrainingMode.BODYBUILDING && Coaching.checkInDue(history, plans.bodybuilding, checkIns, date),
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CoachState())

    /** The welcome-back card was answered, either way: the side the app is on is marked as not left. */
    fun answerWelcomeBack() {
        viewModelScope.launch { settings.clearLeftOn(settings.settings.first().trainingMode) }
    }

    /** An OPEN deload or re-entry stops counting after 14 days (see [Coach.openExpired]), so it leaves the feed too. */
    private fun expired(advice: Advice, date: LocalDate): Boolean = Coach.openExpired(advice.type, advice.createdAt, date)

    private fun detail(advice: Advice, stats: HistoryStats, date: LocalDate, plan: List<PlanItem>, exercises: List<Exercise>, bodybuilding: List<PlanItem>, injured: Set<Joint>): CardDetail? =
        when (val payload = advice.payload) {
            is AdvicePayload.Accessories -> {
                val trend = advice.lift?.let { stats.weeklyTrend(it, date) }.orEmpty().takeLast(TREND_WEEKS)
                val current = advice.lift?.let { stats.currentE1rm(it, date) } ?: trend.lastOrNull()?.e1rmKg
                CardDetail.Stall(trend.map { it.e1rmKg.toFloat() }, current, payload.items)
            }
            is AdvicePayload.Deload -> CardDetail.Deload(percent(payload.volumeFactor), percent(payload.loadFactor))
            is AdvicePayload.ReEntry -> CardDetail.ReEntry(percent(payload.loadFactor))
            is AdvicePayload.WeakPoint -> CardDetail.WeakPoint(
                ratio = ratio(payload.lift, stats, date, flaggedOnly = payload.missPoint != null),
                missPoint = payload.missPoint,
                muscles = AccessoryMap.muscles(payload.lift, payload.missPoint),
                additions = weakPointAdditions(payload, plan, exercises),
            )
            is AdvicePayload.MoreWork -> CardDetail.MoreWork(payload, PhysiqueCoach.moreWorkChoices(payload, bodybuilding, exercises.associateBy { it.id }, injured))
            // A swap for an exercise no longer in the plan has nothing left to swap.
            // 1.29: a stored card's alternatives are read around the joints marked as injured.
            is AdvicePayload.Swap -> if (plan.any { it.exerciseId == payload.exerciseId }) CardDetail.Swap(payload.copy(alternatives = Injuries.offered(payload.alternatives, injured))) else null
            is AdvicePayload.Target -> null
            // Likewise a skip card, swap or not, once its exercise has left this side's plan.
            is AdvicePayload.Skipped -> if (plan.any { it.exerciseId == payload.exerciseId }) CardDetail.Skip(payload.copy(alternatives = Injuries.offered(payload.alternatives, injured))) else null
        }

    /**
     * The ratio that explains why [lift] was flagged: the first of its pairs that is out of range on
     * the side that makes [lift] the weak one. Unless [flaggedOnly], falls back to the lift's first
     * pair with figures, so a ratio flag always has its bar.
     */
    private fun ratio(lift: MainLift, stats: HistoryStats, date: LocalDate, flaggedOnly: Boolean): RatioUi? {
        val known = PAIRS.filter { lift == it.numerator || lift == it.denominator }.mapNotNull { pair ->
            val num = stats.currentE1rm(pair.numerator, date) ?: return@mapNotNull null
            val den = stats.currentE1rm(pair.denominator, date)?.takeIf { it > 0.0 } ?: return@mapNotNull null
            RatioUi(pair.numerator, pair.denominator, percent(num / den), percent(pair.range.start), percent(pair.range.endInclusive))
        }
        val flagged = known.firstOrNull {
            if (lift == it.numerator) it.valuePct < it.lowPct else it.valuePct > it.highPct
        }
        return flagged ?: known.firstOrNull().takeUnless { flaggedOnly }
    }

    /**
     * The first two options for the weak point that are not in the plan yet, dosed like a stall card's. An option is the
     * lifter's row of that name, else the catalogue entry, whose row Apply adds (strict press accessories are not seeded).
     */
    private fun weakPointAdditions(payload: AdvicePayload.WeakPoint, plan: List<PlanItem>, exercises: List<Exercise>): List<AccessoryPrescription> {
        val planned = plan.map { it.exerciseId }.toSet()
        return AccessoryMap.options(payload.lift, payload.missPoint)
            .mapNotNull { option ->
                val row = exercises.find(option.exerciseName)
                val name = row?.name ?: Library.find(option.exerciseName)?.name ?: return@mapNotNull null
                if (row != null && row.id in planned) null else name to option.heavy
            }
            .take(WEAK_POINT_ADDITIONS)
            .map { (name, heavy) -> if (heavy) AccessoryPrescription(name, 3, 3, 5) else AccessoryPrescription(name, 3, 8, 10) }
    }

    /** Carries out the advice: accessories go into the plan; a deload or re-entry only needs to be accepted. */
    fun apply(adviceId: Long) = once(adviceId) {
        val target = advice.open().first().firstOrNull { it.id == adviceId } ?: return@once
        val message = when (val payload = target.payload) {
            is AdvicePayload.Accessories -> addToPlan(target.lift, payload.items)
            is AdvicePayload.WeakPoint -> addToPlan(payload.lift, weakPointAdditions(payload, training.plan(settings.settings.first().trainingMode).first(), training.exercises().first()))
            is AdvicePayload.Deload -> "Deload week on — targets lightened for 7 days"
            is AdvicePayload.ReEntry -> "Easing back in for 7 days"
            is AdvicePayload.MoreWork -> {
                val plan = training.plan(TrainingMode.BODYBUILDING).first()
                val change = PhysiqueCoach.applyMoreWork(payload, plan, training.exercises().first().associateBy { it.id })
                // Applied even when the plan changed since and nothing fitted: the message says so and the card goes.
                training.inTransaction {
                    training.applyPlanChange(change)
                    advice.setStatus(adviceId, AdviceStatus.APPLIED)
                }
                _applied.send(adviceId)
                _messages.send(change.message)
                return@once
            }
            is AdvicePayload.Target, is AdvicePayload.Swap, is AdvicePayload.Skipped -> return@once
        }
        advice.setStatus(adviceId, AdviceStatus.APPLIED)
        _applied.send(adviceId)
        _messages.send(message)
    }

    /**
     * Swaps a stuck exercise for [choice], one of its alternatives, on every day it is planned. When the plan changed
     * since so that the swap no longer fits, nothing changes, the message says why and the card stays, so another
     * alternative can still be chosen.
     *
     * Also the choice on a lagging body part's card (1.28): [choice], one of its selection, is added in the place of the
     * coach's own pick. One that no longer fits adds nothing, and the card stays with the selection as it is now.
     */
    fun swap(adviceId: Long, choice: String) = once(adviceId) {
        val target = advice.open().first().firstOrNull { it.id == adviceId } ?: return@once
        val exercises = training.exercises().first().associateBy { it.id }
        val injured = settings.settings.first().injured
        // 1.29: never one that loads a joint marked as injured, whatever a stored card lists.
        if (target.payload !is AdvicePayload.MoreWork && !Injuries.allows(choice, injured)) {
            busy.update { it - adviceId }
            return@once
        }
        val change = when (val payload = target.payload) {
            is AdvicePayload.Swap -> PhysiqueCoach.applySwap(payload, choice, training.plan(TrainingMode.BODYBUILDING).first(), exercises)
            // A skip card swaps on its own side: the side the exercise was skipped on.
            is AdvicePayload.Skipped -> Coaching.applySkipSwap(payload, choice, target.mode, training.plan(target.mode).first(), exercises)
            is AdvicePayload.MoreWork -> PhysiqueCoach.applyMoreWork(payload, training.plan(TrainingMode.BODYBUILDING).first(), exercises, choice, injured)
            else -> return@once
        }
        if (change.changed) {
            training.inTransaction {
                training.applyPlanChange(change)
                advice.setStatus(adviceId, AdviceStatus.APPLIED)
            }
            _applied.send(adviceId)
        } else {
            busy.update { it - adviceId }
        }
        _messages.send(change.message)
    }

    fun dismiss(adviceId: Long) = once(adviceId) { advice.setStatus(adviceId, AdviceStatus.DISMISSED) }

    /**
     * Takes the mark off [joint] (1.29): the coach stops working around it, and today's open targets are worked out
     * again ([setInjury]). [messages] says so, or that it could not be saved.
     */
    fun healed(joint: Joint) {
        viewModelScope.launch {
            val message = try {
                setInjury(settings, advice, joint, false, today())
                healedMessage(joint)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SAVE_FAILED
            }
            _messages.send(message)
        }
    }

    private fun once(adviceId: Long, block: suspend () -> Unit) {
        if (adviceId in busy.value) return
        busy.update { it + adviceId }
        viewModelScope.launch {
            // Kept hidden on success: the stored status reaches the feed a moment after this returns.
            try {
                block()
            } catch (e: CancellationException) {
                busy.update { it - adviceId }
                throw e
            } catch (e: Exception) {
                // A failed write must not crash the app: the card comes back and the lifter can try again.
                busy.update { it - adviceId }
                _messages.send(UPDATE_FAILED)
            }
        }
    }

    /**
     * Adds the prescriptions to the day that trains [lift], skipping any already there and any name that is neither a
     * row nor in the catalogue. A catalogue exercise without a row gets one, in the same transaction as the plan items.
     * Returns what to tell the lifter.
     */
    private suspend fun addToPlan(lift: MainLift?, prescriptions: List<AccessoryPrescription>): String {
        val exercises = training.exercises().first()
        val current = settings.settings.first()
        // The side the app is on: its own plan and days.
        val plan = training.plan(current.trainingMode).first()
        val day = dayFor(lift, plan, exercises, current)
        val onDay = plan.filter { it.weekday == day }
        val taken = onDay.map { it.exerciseId }.toMutableSet()
        var order = (onDay.maxOfOrNull { it.order } ?: -1) + 1
        val added = training.inTransaction {
            var count = 0
            for (p in prescriptions) {
                val exerciseId = exercises.find(p.exerciseName)?.id
                    ?: Library.find(p.exerciseName)?.let { training.resolveCatalogue(it.name) }
                    ?: continue
                if (!taken.add(exerciseId)) continue
                training.savePlanItem(PlanItem(0, day, exerciseId, sets = p.sets, reps = p.repsHigh, targetRpe = current.defaultRpe, order = order++, mode = current.trainingMode))
                count++
            }
            count
        }
        val dayName = day.toJavaDayOfWeek().getDisplayName(TextStyle.FULL, Locale.getDefault())
        return when (added) {
            0 -> "Already in your plan on $dayName"
            1 -> "Added 1 exercise to $dayName"
            else -> "Added $added exercises to $dayName"
        }
    }

    /** The earliest weekday that already trains the lift; else the first training day; else Monday. */
    private fun dayFor(lift: MainLift?, plan: List<PlanItem>, exercises: List<Exercise>, settings: AppSettings): DayOfWeek {
        val mainIds = exercises.filter { it.isMainLift && it.mainLift == lift }.map { it.id }.toSet()
        return plan.filter { it.exerciseId in mainIds }.minOfOrNull { it.weekday }
            ?: settings.activeTrainingDays.minOrNull()
            ?: DayOfWeek.MONDAY
    }

    private fun List<Exercise>.find(name: String): Exercise? = firstOrNull { !it.archived && it.name.equals(name, ignoreCase = true) }

    private class LiftPair(val numerator: MainLift, val denominator: MainLift, val range: ClosedFloatingPointRange<Double>)

    companion object {
        private val FEED_ORDER = listOf(
            AdviceType.DELOAD, AdviceType.RE_ENTRY, AdviceType.STALL, AdviceType.WEAK_POINT, AdviceType.MORE_WORK, AdviceType.SWAP,
            AdviceType.SKIP,
        )
        private const val TREND_WEEKS = 6
        private const val WEAK_POINT_ADDITIONS = 2
        private const val UPDATE_FAILED = "Couldn't update — try again"

        private val PAIRS = listOf(
            LiftPair(MainLift.SQUAT, MainLift.DEADLIFT, WeakPointRule.SQUAT_TO_DEADLIFT),
            LiftPair(MainLift.BENCH, MainLift.SQUAT, WeakPointRule.BENCH_TO_SQUAT),
        )

        private fun percent(factor: Double) = (factor * 100).roundToInt()

        fun factory(
            training: TrainingRepository,
            advice: AdviceRepository,
            settings: SettingsRepository,
            today: () -> LocalDate = ::systemToday,
        ): ViewModelProvider.Factory = viewModelFactory { initializer { CoachViewModel(training, advice, settings, today) } }
    }
}
