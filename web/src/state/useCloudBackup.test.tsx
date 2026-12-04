import { renderHook, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { listCopies, takeOver } from '../cloud/api'
import { deriveKeys } from '../cloud/crypto'
import { ensureCode, readCloudState, writeCloudState, type CloudState } from '../cloud/state'
import { maybeUpload } from '../cloud/uploader'
import type { GritDb } from '../db/db'
import { cloudOn, fakeCloudServer, settleUploads, uploadAs } from '../test/cloudServer'
import { TODAY, startSession, todayFixture } from '../test/todayFixture'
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
  await settleUploads(db)
  await fx.dispose()
  vi.unstubAllGlobals()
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

  it('setOn_offAndDelete_stopsUploadsFirst_staysOnWhenUnreachable', async () => {
    cloudOn()
    const server = fakeCloudServer(NOW)
    await startSession(db, TODAY)
    // What the phone holds when the server is asked to delete.
    let onAtDelete: boolean | null = null
    const serve = globalThis.fetch
    vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
      if (url.endsWith('/delete')) onAtDelete = (await readCloudState(db)).on
      return serve(url, init)
    })
    const { result } = renderHook(() => useCloudBackup(db, () => NOW))
    await waitFor(() => expect(result.current.state).not.toBeNull())

    // Off while an upload runs: that upload finishes first, then the delete, with nothing able to start after it.
    const running = maybeUpload(db, { force: true, nowMs: NOW })
    expect(await result.current.setOn(false, true)).toBe('ok')
    expect(await running).toBe('uploaded')
    expect(onAtDelete).toBe(false)
    expect(server.ops()).toEqual(['upload', 'delete'])
    expect(await maybeUpload(db, { force: true, nowMs: NOW })).toBe('off')
    expect((await readCloudState(db)).on).toBe(false)

    // Off with no signal: the switch goes back on, and the screen says the server could not be reached.
    await writeCloudState(db, { on: true })
    server.up = false
    expect(await result.current.setOn(false, true)).toBe('unreachable')
    expect((await readCloudState(db)).on).toBe(true)

    // Off without deleting: just off.
    server.up = true
    const asked = server.calls.length
    expect(await result.current.setOn(false, false)).toBe('ok')
    expect((await readCloudState(db)).on).toBe(false)
    expect(server.calls.length).toBe(asked)
  })

  it('setOn_offAndDelete_fromAPhoneTakenOver_keepsTheLiveBackup_startsANewCode', async () => {
    cloudOn()
    const server = fakeCloudServer(NOW)
    await startSession(db, TODAY)
    const { result } = renderHook(() => useCloudBackup(db, () => NOW))
    await waitFor(() => expect(result.current.state).not.toBeNull())
    expect(await maybeUpload(db, { force: true, nowMs: NOW })).toBe('uploaded')
    const before = await readCloudState(db)
    const keys = await deriveKeys(before.code!)
    // Another phone restored from this code and claimed it.
    expect((await takeOver(keys, 'the-other-phone')).ok).toBe(true)

    // This phone turns its backup off and deletes: the server refuses, the live backup stays, and for this phone that is
    // done: nothing of its own is on the server. It takes the taken-over path, and the switch stays off.
    expect(await result.current.setOn(false, true)).toBe('ok')
    expect(server.ops()).toEqual(['upload', 'takeover', 'delete'])
    expect(server.calls.at(-1)!.device).toBe(before.device)
    expect((await listCopies(keys)).ok).toBe(true)
    const after = await readCloudState(db)
    expect(after.on).toBe(false)
    expect(after.code).not.toBe(before.code)
    expect(after.takenOver).toBe(true)
    expect(after.screenSeen).toBe(false)
    expect(after.lastHash).toBeNull()
    expect(after.lastSuccessAt).toBeNull()
    // No 7-day card later for a phone whose switch is off and which has nothing on the server.
    expect(after.pendingSince).toBeNull()
  })

  it('setOn_offAndDelete_restoredPhone_claimsFirst_thenDeletes', async () => {
    cloudOn()
    const server = fakeCloudServer(NOW)
    await startSession(db, TODAY)
    const code = (await readCloudState(db)).code!
    // The backup was made by another phone (another device id), and this phone has just restored from it.
    await writeCloudState(db, { device: 'the-old-phone' })
    await uploadAs(db, code, NOW)
    await writeCloudState(db, { device: 'this-phone', takeoverPending: true })
    const { result } = renderHook(() => useCloudBackup(db, () => NOW))
    await waitFor(() => expect(result.current.state).not.toBeNull())

    expect(await result.current.setOn(false, true)).toBe('ok')
    expect(server.calls.slice(-2)).toEqual([
      { op: 'takeover', device: 'this-phone' },
      { op: 'delete', device: 'this-phone' },
    ])
    expect(await listCopies(await deriveKeys(code))).toEqual({ ok: false, error: 'NOT_FOUND' })
    const after = await readCloudState(db)
    expect(after).toMatchObject({ on: false, code, takeoverPending: false, takenOver: false, lastHash: null, lastSuccessAt: null })
  })

  it('setOn_offAndDelete_restoredPhone_backupAlreadyGone_isDone', async () => {
    cloudOn()
    const server = fakeCloudServer(NOW)
    await writeCloudState(db, { takeoverPending: true })
    const { result } = renderHook(() => useCloudBackup(db, () => NOW))
    await waitFor(() => expect(result.current.state).not.toBeNull())
    expect(await result.current.setOn(false, true)).toBe('ok')
    // The claim finds nothing: there is nothing to delete.
    expect(server.ops()).toEqual(['takeover'])
    expect(await readCloudState(db)).toMatchObject({ on: false, takeoverPending: false })

    // A claim that cannot be sent: the switch goes back on, as for any delete that did not get through.
    await writeCloudState(db, { on: true, takeoverPending: true })
    server.up = false
    expect(await result.current.setOn(false, true)).toBe('unreachable')
    expect(await readCloudState(db)).toMatchObject({ on: true, takeoverPending: true })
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
