package com.powertracker.ui.coach

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.filled.HealthAndSafety
import com.powertracker.domain.injury.Joint
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingFlat
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.powertracker.domain.model.Advice
import com.powertracker.domain.model.AdvicePayload
import com.powertracker.domain.model.repsText
import com.powertracker.ui.components.AdviceCard
import com.powertracker.ui.components.Eyebrow
import com.powertracker.ui.components.PrimaryButton
import com.powertracker.ui.components.PtCard
import com.powertracker.ui.components.SecondaryButton
import com.powertracker.ui.components.formatRpe
import com.powertracker.ui.theme.Space
import com.powertracker.ui.theme.Tone
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

// The lagging-muscle coach's words on Coach (stage 3 plan, Task 2). The web app's Coach uses the same.
const val CHECK_IN_DUE_TITLE = "Time for your check-in"
const val CHECK_IN_DUE_LINE = "Four weeks on this plan. Mark the body parts that stand out; everything else stays on track."
const val CHECK_IN = "Check in"

/** "Monday". */
internal fun weekdayName(day: DayOfWeek): String = day.name.lowercase().replaceFirstChar { it.uppercase() }

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** "21 Oct", as the coach's swap reason writes it. */
internal fun shortDate(date: LocalDate): String = "${date.day} ${MONTHS[date.month.ordinal]}"

/** What Add to plan would do, one line per change: "One more set of Incline DB press on Monday (3 → 4)" or "Add Pec deck on Thursday, 3 × 8–12 @ 8". */
fun moreWorkLines(payload: AdvicePayload.MoreWork): List<String> {
    val new = payload.newExercise
    return if (new != null) {
        listOf("Add ${new.name} on ${weekdayName(new.weekday)}, ${new.sets} × ${repsText(new.repsLow, new.repsHigh)} @ ${formatRpe(new.rpe)}")
    } else {
        payload.addSets.map { "One more set of ${it.name} on ${weekdayName(it.weekday)} (${it.fromSets} → ${it.toSets})" }
    }
}

/** Over a selection of exercises (1.28): "Add one of these on Thursday, 3 × 8–12 @ 8". Each is added with the same numbers. */
fun moreWorkChoiceLine(payload: AdvicePayload.MoreWork): String {
    val new = requireNotNull(payload.newExercise) { "a card that adds sets has no selection" }
    return "Add one of these on ${weekdayName(new.weekday)}, ${new.sets} × ${repsText(new.repsLow, new.repsHigh)} @ ${formatRpe(new.rpe)}"
}

/**
 * A button that names an exercise ("Add …", "Swap for …") shows the name whole, on as many lines as it takes (1.28). On
 * one line, the default, "Swap for Cable overhead triceps extension" lost its last word without a mark on a phone
 * 360 dp wide at the usual text size.
 */
private const val NAME_LINES = Int.MAX_VALUE

/** A selection's button: "Add Pec deck". */
fun moreWorkChoiceButton(name: String): String = "Add $name"

/** "Chest: 12 → 14 sets a week". */
fun weeklyLine(payload: AdvicePayload.MoreWork): String = "${payload.group.label}: ${payload.weeklyBefore} → ${payload.weeklyAfter} sets a week"

/** "Leg extension hasn't moved in 3 weeks": whole weeks from the session it has not beaten to the day the coach saw it. */
fun swapTitle(advice: Advice, payload: AdvicePayload.Swap): String {
    val weeks = payload.since.daysUntil(advice.createdAt) / 7
    return "${payload.name} hasn't moved in $weeks ${if (weeks == 1) "week" else "weeks"}"
}

fun swapLine(payload: AdvicePayload.Swap): String =
    "Same weight and no more reps since ${shortDate(payload.since)}. Another exercise for ${payload.group.label.lowercase()} can get it moving."

/** The check-in falling due, at the top of Coach on the bodybuilding side. It has no dismiss: a check-in with nothing marked is an answer. */
@Composable
fun CheckInDueCard(onCheckIn: () -> Unit, modifier: Modifier = Modifier) {
    PtCard(modifier.testTag("check-in-due")) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Eyebrow("Coach")
            Text(CHECK_IN_DUE_TITLE, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
            Text(CHECK_IN_DUE_LINE, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        PrimaryButton(CHECK_IN, onCheckIn, Modifier.fillMaxWidth())
    }
}

/**
 * A lagging body part's suggestion: the sets or the exercise it adds, and the body part's weekly sets before and after.
 * Where it adds an exercise and there are two or more to choose from ([choices], 1.28), the card lists them, the
 * coach's pick first, one button each in the stuck exercise's look, and [onChoose] adds the one tapped.
 */
@Composable
fun MoreWorkCard(
    advice: Advice,
    payload: AdvicePayload.MoreWork,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    choices: List<String> = emptyList(),
    onChoose: (String) -> Unit = {},
) {
    if (payload.newExercise != null && choices.size >= 2) {
        AdviceCard(
            tone = Tone.INFO, icon = Icons.Filled.AddCircle, tag = "More work",
            title = "${payload.group.label} is lagging", body = moreWorkChoiceLine(payload),
            modifier = modifier.testTag("more-work-${advice.id}"),
            secondaryAction = "Dismiss", onSecondary = onDismiss,
        ) {
            // Whichever is chosen, the body part's week is the same: each is added with the same sets.
            Text(weeklyLine(payload), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                for (name in choices) {
                    SecondaryButton(moreWorkChoiceButton(name), { onChoose(name) }, Modifier.fillMaxWidth(), compact = true, textMaxLines = NAME_LINES)
                }
            }
        }
        return
    }
    AdviceCard(
        tone = Tone.INFO, icon = Icons.Filled.AddCircle, tag = "More work",
        title = "${payload.group.label} is lagging", body = moreWorkLines(payload).joinToString("\n"),
        modifier = modifier.testTag("more-work-${advice.id}"),
        primaryAction = "Add to plan", onPrimary = onApply,
        secondaryAction = "Dismiss", onSecondary = onDismiss,
    ) {
        Text(weeklyLine(payload), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** The skip card's title (1.13): "Bench skipped". The coach's reason says why and what follows. */
fun skipTitle(payload: AdvicePayload.Skipped): String = "${payload.name} skipped"

/**
 * A skipped planned exercise, in the stuck exercise's look: one button per alternative, best first, then Dismiss. With
 * no alternatives (a main lift's pain card, or nothing left to swap to) it is Dismiss only.
 */
@Composable
fun SkipCard(advice: Advice, payload: AdvicePayload.Skipped, onSwap: (String) -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    AdviceCard(
        tone = Tone.WARNING, icon = Icons.Filled.SkipNext, tag = "Skipped",
        title = skipTitle(payload), body = advice.reason,
        modifier = modifier.testTag("skip-${advice.id}"),
        secondaryAction = "Dismiss", onSecondary = onDismiss,
        content = if (payload.alternatives.isEmpty()) null else {
            {
                Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    for (name in payload.alternatives) {
                        SecondaryButton("Swap for $name", { onSwap(name) }, Modifier.fillMaxWidth(), compact = true, textMaxLines = NAME_LINES)
                    }
                }
            }
        },
    )
}

/** A stuck exercise: one button per alternative, best first, then Dismiss. */
@Composable
fun SwapCard(advice: Advice, payload: AdvicePayload.Swap, onSwap: (String) -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    AdviceCard(
        tone = Tone.WARNING, icon = Icons.AutoMirrored.Filled.TrendingFlat, tag = "Stuck",
        title = swapTitle(advice, payload), body = swapLine(payload),
        modifier = modifier.testTag("swap-${advice.id}"),
        secondaryAction = "Dismiss", onSecondary = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
            for (name in payload.alternatives) {
                SecondaryButton("Swap for $name", { onSwap(name) }, Modifier.fillMaxWidth(), compact = true, textMaxLines = NAME_LINES)
            }
        }
    }
}

// ---- working around an injury (1.29); the web app's Coach uses the same words ----

/** "Squat", "Squat and Leg press", "Squat, Leg press and Lunge". */
private fun listed(names: List<String>): String =
    if (names.size <= 1) names.firstOrNull().orEmpty() else "${names.dropLast(1).joinToString(", ")} and ${names.last()}"

/** The line every injury card ends with: the form guides' own advice. */
const val INJURY_ADVICE = "For an injury, check with a doctor or physiotherapist."

/** "Working around your lower back". */
fun injuryTitle(note: InjuryNote): String = "Working around your ${note.joint.label.lowercase()}"

/** What an injury card says of the plan: which exercises load the joint, and what the coach does about it. */
fun injuryBody(note: InjuryNote): String {
    val n = note.affected.size
    if (n == 0) return "Nothing in your plan on this side loads it. The coach suggests nothing that does. $INJURY_ADVICE"
    val load = if (n == 1) "${note.affected.single()} loads it" else "$n exercises in your plan load it: ${listed(note.affected)}"
    val held = if (n == 1) "Its weight is held" else "Their weight is held"
    val swap = if (note.swappable > 0) " To swap one, open its ⋮ menu on Plan." else ""
    return "$load. $held, and the coach suggests nothing that loads it.$swap $INJURY_ADVICE"
}

/** The message after Healed: "Ankle is no longer marked as injured". */
fun healedMessage(joint: Joint): String = "${joint.label} is no longer marked as injured"

/** The button that takes an injury's mark off. */
const val HEALED = "Healed"

/**
 * A joint marked as injured, over the advice: what in the plan loads it and what the coach does about it. It is no
 * suggestion (the count over the feed leaves it out) and has no Dismiss: [HEALED] takes the mark off.
 */
@Composable
fun InjuryCard(note: InjuryNote, onHealed: () -> Unit, modifier: Modifier = Modifier) {
    AdviceCard(
        tone = Tone.WARNING, icon = Icons.Filled.HealthAndSafety, tag = "Injury",
        title = injuryTitle(note), body = injuryBody(note),
        modifier = modifier.testTag("injury-${note.joint.name}"),
        secondaryAction = HEALED, onSecondary = onHealed,
    )
}

