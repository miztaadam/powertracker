import { renderHook, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { ensureCode, readCloudState, writeCloudState, type CloudState } from '../cloud/state'
import type { GritDb } from '../db/db'
import { cloudOn } from '../test/cloudServer'
import { TODAY, todayFixture } from '../test/todayFixture'
import { lastSavedLine, useCloudBackup } from './useCloudBackup'

let fx: ReturnType<typeof todayFixture>
let db: GritDb
const NOW = new Date(`${TODAY}T08:30:00`).getTime()
const DAY = 86_400_000

beforeEach(async () => {
  fx = todayFixture()
  db = await fx.open()
  await ensureCode(db)
})
afterEach(async () => {
  await fx.dispose()
})

describe('useCloudBackup', () => {
  it('cards_dueByThePolicy_neverWithTheSeam', async () => {
    await writeCloudState(db, { screenSeen: true, pendingSince: NOW - 8 * DAY })
    // test/setup.ts sets the seam: the cloud backup is out of the way, so no card.
    const seamed = renderHook(() => useCloudBackup(db, () => NOW))
    await waitFor(() => expect(seamed.result.current.state).not.toBeNull())
    expect(seamed.result.current.saveCodeCardDue).toBe(false)
    expect(seamed.result.current.failingCardDue).toBe(false)
    seamed.unmount()

    cloudOn()
    const { result } = renderHook(() => useCloudBackup(db, () => NOW))
    await waitFor(() => expect(result.current.saveCodeCardDue).toBe(true))
    expect(result.current.failingCardDue).toBe(true)
    // "I've saved it": the card goes, followed live.
    await result.current.markSaved()
    await waitFor(() => expect(result.current.saveCodeCardDue).toBe(false))
    expect((await readCloudState(db)).screenSeen).toBe(true)
  })

  it('lastSavedLine_countsCalendarDays_inTheDevicesTime', () => {
    const state = (lastSuccessAt: number | null, updateNeeded = false): CloudState => ({
      code: null,
      device: null,
      on: true,
      screenSeen: true,
      codeSaved: true,
      takenOver: false,
      takeoverPending: false,
      lastSuccessAt,
      lastHash: null,
      pendingSince: null,
      lastAttemptAt: null,
      updateNeeded,
    })
    // Last night at 23:50 is yesterday, though fewer than nine hours ago.
    const lastNight = new Date(`2026-11-10T23:50:00`).getTime()
    expect(lastSavedLine(state(lastNight), NOW)).toBe('Last saved yesterday, 23:50')
    expect(lastSavedLine(state(new Date(`${TODAY}T07:05:00`).getTime()), NOW)).toBe('Last saved today, 07:05')
    expect(lastSavedLine(state(null), NOW)).toBe('Not saved yet')
    expect(lastSavedLine(null, NOW)).toBe('Not saved yet')
    expect(lastSavedLine(state(lastNight, true), NOW)).toBe('Update Grit to keep backing up')
  })
})
