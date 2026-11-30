package com.powertracker.ui.components

import com.powertracker.domain.model.LoadUnit
import com.powertracker.domain.model.LoggedSet
import kotlin.math.max
import kotlin.math.round

/**
 * Assisted-machine progression and PR rules (1.27): on an assisted pull-up/dip machine,
 * LESS counterweight means MORE strength.
 */
object AssistedMath {
    /** True if [a] is strictly stronger than [b]: lower assistance weight, or equal weight with more reps. */
    fun isBetter(a: LoggedSet, b: LoggedSet): Boolean =
        if (a.weightKg != b.weightKg) a.weightKg < b.weightKg else a.reps > b.reps

    /** Strongest non-failed set on an assisted machine (lowest assistance weight, then most reps). */
    fun bestSet(sets: List<LoggedSet>): LoggedSet? {
        var best: LoggedSet? = null
        for (s in sets) {
            if (s.failed) continue
            if (best == null || isBetter(s, best)) best = s
        }
        return best
    }

    /**
     * Whether [candidate] is a new PR for an assisted exercise against all prior non-failed sets on the same side.
     * Requires at least one prior non-failed set so the very first session isn't flagged as a PR.
     */
    fun isNewPr(priorSets: List<LoggedSet>, candidate: LoggedSet): Boolean {
        if (candidate.failed) return false
        val priorBest = bestSet(priorSets) ?: return false
        return isBetter(candidate, priorBest)
    }

    /**
     * When the coach earned a progression bump on an assisted exercise (increasing weight from [lastWeightKg]
     * to [suggestedWeightKg]), invert the bump so assistance goes DOWN by the same delta (floored at 0).
     */
    fun invertTarget(
        lastWeightKg: Double,
        suggestedWeightKg: Double,
        unit: LoadUnit,
        plateStep: Double,
        weightStepKg: Double,
    ): Double {
        if (suggestedWeightKg <= lastWeightKg) return suggestedWeightKg
        val delta = suggestedWeightKg - lastWeightKg
        val step = if (unit == LoadUnit.PLATES) plateStep else weightStepKg
        val drop = max(delta, step)
        val next = max(0.0, lastWeightKg - drop)
        return round(next * 100.0) / 100.0
    }
}
