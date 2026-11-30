import { describe, expect, it } from 'vitest'
import { assistedBestSet, invertAssistedTarget, isAssistedBetter, isAssistedNewPr } from './assisted'

describe('assisted-machine math (less weight = stronger)', () => {
  it('treats lower assistance weight or more reps at equal weight as stronger', () => {
    expect(isAssistedBetter({ weightKg: 25, reps: 8 }, { weightKg: 30, reps: 12 })).toBe(true)
    expect(isAssistedBetter({ weightKg: 30, reps: 10 }, { weightKg: 30, reps: 8 })).toBe(true)
    expect(isAssistedBetter({ weightKg: 35, reps: 12 }, { weightKg: 30, reps: 8 })).toBe(false)
    expect(isAssistedBetter({ weightKg: 30, reps: 8 }, { weightKg: 30, reps: 8 })).toBe(false)
  })

  it('picks the lowest non-failed assistance set as best', () => {
    const sets = [
      { weightKg: 20, reps: 6, failed: true },
      { weightKg: 30, reps: 10, failed: false },
      { weightKg: 25, reps: 8, failed: false },
      { weightKg: 25, reps: 10, failed: false },
    ]
    expect(assistedBestSet(sets)).toEqual({ weightKg: 25, reps: 10, failed: false })
  })

  it('detects new PRs only when beating prior non-failed assistance', () => {
    const prior = [{ weightKg: 30, reps: 10, failed: false }]
    expect(isAssistedNewPr([], { weightKg: 30, reps: 10, failed: false })).toBe(false)
    expect(isAssistedNewPr(prior, { weightKg: 27.5, reps: 8, failed: false })).toBe(true)
    expect(isAssistedNewPr(prior, { weightKg: 30, reps: 11, failed: false })).toBe(true)
    expect(isAssistedNewPr(prior, { weightKg: 32.5, reps: 12, failed: false })).toBe(false)
    expect(isAssistedNewPr(prior, { weightKg: 20, reps: 8, failed: true })).toBe(false)
  })

  it('inverts coach progression increases into assistance decreases floored at 0', () => {
    expect(invertAssistedTarget(30, 32.5, 'KG', 1, 2.5)).toBe(27.5)
    expect(invertAssistedTarget(2.5, 5, 'KG', 1, 2.5)).toBe(0)
    expect(invertAssistedTarget(1, 3.5, 'KG', 1, 2.5)).toBe(0)
    expect(invertAssistedTarget(6, 7, 'PLATES', 1, 2.5)).toBe(5)
    // A deload/hold (suggested <= last) is left alone.
    expect(invertAssistedTarget(30, 30, 'KG', 1, 2.5)).toBe(30)
  })
})
