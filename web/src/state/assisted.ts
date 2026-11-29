import type { LoadUnit } from '../db/schema'

export type AssistedSetLike = {
  weightKg: number
  reps: number
  failed: boolean
}

/**
 * On an assisted machine (Assisted pull-up, Assisted dip), LESS counterweight means MORE strength.
 * Returns true if `a` is strictly stronger than `b`: lower assistance weight, or equal weight with more reps.
 */
export function isAssistedBetter(a: { weightKg: number; reps: number }, b: { weightKg: number; reps: number }): boolean {
  if (a.weightKg !== b.weightKg) return a.weightKg < b.weightKg
  return a.reps > b.reps
}

/** Picks the strongest non-failed set on an assisted machine (lowest assistance weight, then most reps). */
export function assistedBestSet<T extends AssistedSetLike>(sets: readonly T[]): T | null {
  let best: T | null = null
  for (const s of sets) {
    if (s.failed) continue
    if (best == null || isAssistedBetter(s, best)) best = s
  }
  return best
}

/**
 * Whether `candidate` is a new PR for an assisted exercise against all prior non-failed sets on the same side.
 * Requires at least one prior non-failed set so the very first session isn't flagged as a PR.
 */
export function isAssistedNewPr(priorSets: readonly AssistedSetLike[], candidate: AssistedSetLike): boolean {
  if (candidate.failed) return false
  const priorBest = assistedBestSet(priorSets)
  if (!priorBest) return false
  return isAssistedBetter(candidate, priorBest)
}

/**
 * When the coach earned a progression bump on an assisted exercise (increasing weight from `lastWeightKg`
 * to `suggestedWeightKg`), invert the bump so assistance goes DOWN by the same delta (floored at 0).
 */
export function invertAssistedTarget(
  lastWeightKg: number,
  suggestedWeightKg: number,
  unit: LoadUnit,
  plateStep: number,
  weightStepKg: number,
): number {
  if (suggestedWeightKg <= lastWeightKg) return suggestedWeightKg
  const delta = suggestedWeightKg - lastWeightKg
  const step = unit === 'PLATES' ? plateStep : weightStepKg
  const drop = Math.max(delta, step)
  const next = Math.max(0, lastWeightKg - drop)
  // Round cleanly to 2 decimals to avoid floating-point drift.
  return Math.round(next * 100) / 100
}
