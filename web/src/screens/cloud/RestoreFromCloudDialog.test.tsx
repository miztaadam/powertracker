import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { uploadCopy } from '../../cloud/api'
import { deriveKeys, newCode, seal } from '../../cloud/crypto'
import { ensureCode, readCloudState } from '../../cloud/state'
import type { GritDb } from '../../db/db'
import { grit } from '../../domain'
import { cloudOn, fakeCloudServer, settleUploads, uploadAs } from '../../test/cloudServer'
import { TODAY, addDays, startSession, todayFixture } from '../../test/todayFixture'
import { RestoreFromCloudDialog } from './RestoreFromCloudDialog'

let fx: ReturnType<typeof todayFixture>
let other: ReturnType<typeof todayFixture>
let db: GritDb
/** The other phone, whose backup is restored here. */
let theirs: GritDb
const NOW = new Date(`${TODAY}T20:00:00`).getTime()
const DAY = 86_400_000
const NO_BACKUP = 'No backup found for this code. Check it and try again.'
const UNREACHABLE = "Couldn't reach the backup. Check your connection and try again."

beforeEach(async () => {
  cloudOn()
  fx = todayFixture()
  other = todayFixture()
  db = await fx.open()
  theirs = await other.open()
  await ensureCode(db)
})
afterEach(async () => {
  cleanup()
  await settleUploads(db)
  await settleUploads(theirs)
  await fx.dispose()
  await other.dispose()
  vi.unstubAllGlobals()
})

/** As Settings hosts it: shown until it closes. */
function Host({ onClose }: { onClose: (outcome: 'restored' | 'closed') => void }) {
  const [open, setOpen] = useState(true)
  return open ? (
    <RestoreFromCloudDialog
      db={db}
      onClose={(outcome) => {
        setOpen(false)
        onClose(outcome)
      }}
    />
  ) : null
}
const show = (onClose: (outcome: 'restored' | 'closed') => void = () => {}) => render(<Host onClose={onClose} />)
const dialog = () => within(screen.getByRole('dialog'))
async function find(code: string) {
  const field = await screen.findByRole('textbox', { name: 'Recovery code' })
  await userEvent.clear(field)
  await userEvent.type(field, code)
  await userEvent.click(screen.getByRole('button', { name: 'Find backup' }))
}
/** 24-hour time, as the dialog shows it. */
const hhmm = (ms: number) => {
  const d = new Date(ms)
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

describe('Restore from cloud backup', () => {
  it('restoreDialog_wrongCode_message', async () => {
    const server = fakeCloudServer(NOW)
    const before = await readCloudState(db)
    show()
    expect(screen.getByRole('dialog', { name: 'Restore from cloud backup' })).toBeInTheDocument()

    // Not a code at all: nothing is asked of the server.
    await find('not a code')
    expect(await screen.findByText(NO_BACKUP)).toBeInTheDocument()
    expect(server.calls).toEqual([])

    // A well-formed code with no backup.
    await find(grit.recoveryCodeDisplay(newCode()))
    await waitFor(() => expect(server.ops()).toEqual(['list']))
    expect(screen.getByText(NO_BACKUP)).toBeInTheDocument()

    // No signal.
    server.up = false
    await find(grit.recoveryCodeDisplay(newCode()))
    expect(await screen.findByText(UNREACHABLE)).toBeInTheDocument()
    expect(await readCloudState(db)).toEqual(before)
  })

  it('restoreDialog_newestUnopenable_offersTheOlderCopies', async () => {
    const server = fakeCloudServer(NOW - 2 * DAY)
    const code = newCode()
    await startSession(theirs, addDays(TODAY, -2))
    await uploadAs(theirs, code, NOW - 2 * DAY)
    // Today's copy is damaged: it does not open with this code.
    server.now = NOW - 30 * 60_000
    const keys = await deriveKeys(code)
    const damaged = await seal(await deriveKeys(newCode()), 'not this code')
    expect((await uploadCopy(keys, (await readCloudState(theirs)).device!, damaged)).ok).toBe(true)
    server.now = NOW
    show()

    await find(grit.recoveryCodeDisplay(code))
    expect(await screen.findByText("The newest copy can't be opened. Choose an older one.")).toBeInTheDocument()
    // Only the older copy is offered; chosen, its summary.
    const older = `${new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' }).format(new Date(NOW - 2 * DAY))}, ${hhmm(NOW - 2 * DAY)}`
    const newestLabel = `${new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' }).format(new Date(NOW - 30 * 60_000))}, ${hhmm(NOW - 30 * 60_000)}`
    expect(dialog().queryByRole('button', { name: newestLabel })).toBeNull()
    await userEvent.click(dialog().getByRole('button', { name: older }))
    expect(await screen.findByText(`Backup from ${older} · 1 workout`)).toBeInTheDocument()
  })

  it('restoreDialog_onlyCopyUnopenable_saysSoOnTheCodeStep', async () => {
    fakeCloudServer(NOW)
    const code = newCode()
    const keys = await deriveKeys(code)
    expect((await uploadCopy(keys, 'some-phone', await seal(await deriveKeys(newCode()), 'x'))).ok).toBe(true)
    show()
    await find(grit.recoveryCodeDisplay(code))
    // No older copy to choose: the code step's own message.
    expect(await screen.findByText(NO_BACKUP)).toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: 'Recovery code' })).toBeInTheDocument()
  })

  it('restoreDialog_restore_thenAdopts', async () => {
    const server = fakeCloudServer(NOW - 2 * DAY)
    const code = newCode()
    // Their log: one workout two days ago, then two by today; a copy kept for each day.
    await startSession(theirs, addDays(TODAY, -2))
    await uploadAs(theirs, code, NOW - 2 * DAY)
    await startSession(theirs, TODAY)
    server.now = NOW - 30 * 60_000
    await uploadAs(theirs, code, NOW - 30 * 60_000)
    server.calls.length = 0
    server.now = NOW
    // This phone has a log of its own, so the restore asks before replacing it.
    await startSession(db, addDays(TODAY, -7))
    const mine = (await readCloudState(db)).code
    const onClose = vi.fn()
    show(onClose)

    // Typed as a person would: lower case, spaces, the look-alike O for 0.
    await find(grit.recoveryCodeDisplay(code).toLowerCase().replaceAll('-', ' ').replaceAll('0', 'o'))
    const newest = `Backup from ${new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' }).format(new Date(NOW - 30 * 60_000))}, ${hhmm(NOW - 30 * 60_000)} · 2 workouts`
    expect(await screen.findByText(newest)).toBeInTheDocument()

    // An older copy: listed by day and time; chosen, its own summary.
    await userEvent.click(screen.getByRole('button', { name: 'Choose an older copy' }))
    const older = `${new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' }).format(new Date(NOW - 2 * DAY))}, ${hhmm(NOW - 2 * DAY)}`
    expect(dialog().getAllByRole('button').map((b) => b.textContent)).toEqual(expect.arrayContaining([older]))
    await userEvent.click(dialog().getByRole('button', { name: older }))
    expect(await screen.findByText(`Backup from ${older} · 1 workout`)).toBeInTheDocument()

    // Cancel at "Replace all data?": nothing restored, nothing taken over.
    await userEvent.click(screen.getByRole('button', { name: 'Restore' }))
    await userEvent.click(within(await screen.findByRole('dialog', { name: 'Replace all data?' })).getByRole('button', { name: 'Cancel' }))
    await waitFor(() => expect(onClose).toHaveBeenCalledWith('closed'))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect((await readCloudState(db)).code).toBe(mine)
    expect(await db.sessions.count()).toBe(1)
    expect(server.ops()).not.toContain('takeover')
    cleanup()

    // Restored: the log is theirs, and this phone takes the code over, then backs up under it.
    show(onClose)
    await find(grit.recoveryCodeDisplay(code))
    await screen.findByText(newest)
    await userEvent.click(screen.getByRole('button', { name: 'Restore' }))
    await userEvent.click(within(await screen.findByRole('dialog', { name: 'Replace all data?' })).getByRole('button', { name: 'Replace' }))
    await waitFor(() => expect(onClose).toHaveBeenLastCalledWith('restored'))
    expect(await db.sessions.count()).toBe(2)
    await settleUploads(db)
    const state = await readCloudState(db)
    expect(state.code).toBe(code)
    expect(state.codeSaved).toBe(true)
    expect(state.screenSeen).toBe(true)
    expect(state.takeoverPending).toBe(false)
    const device = state.device
    expect(server.calls.filter((c) => c.op === 'takeover' || c.op === 'upload')).toEqual([
      { op: 'takeover', device },
      { op: 'upload', device },
    ])
  })
})
