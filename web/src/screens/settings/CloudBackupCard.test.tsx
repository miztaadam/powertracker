import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ensureCode, readCloudState, writeCloudState } from '../../cloud/state'
import type { GritDb } from '../../db/db'
import { cloudOn, fakeCloudServer, settleUploads, uploadAs } from '../../test/cloudServer'
import { TODAY, startSession, todayFixture } from '../../test/todayFixture'
import { SettingsScreen } from './SettingsScreen'

let fx: ReturnType<typeof todayFixture>
let db: GritDb
/** 20:00 on the sample Wednesday. */
const NOW = new Date(`${TODAY}T20:00:00`).getTime()
const at = (isoDate: string, time: string) => new Date(`${isoDate}T${time}:00`).getTime()
const SWITCH = 'Back up automatically'
const ASK_DELETE = 'Also delete your backups from the server?'
const UNREACHABLE = "Couldn't reach the backup. Check your connection and try again."

beforeEach(async () => {
  cloudOn()
  fx = todayFixture()
  db = await fx.open()
  await ensureCode(db)
})
afterEach(async () => {
  cleanup()
  await settleUploads(db)
  await fx.dispose()
  vi.unstubAllGlobals()
})

const show = () => render(<SettingsScreen db={db} onBack={() => {}} today={() => TODAY} now={() => NOW} />)
const toggle = () => screen.findByRole('switch', { name: SWITCH })

describe('Settings, Cloud backup', () => {
  it('settingsCloud_lines', async () => {
    show()
    // Its own section, above the backup file's.
    const headers = (await screen.findAllByRole('heading', { level: 2 })).map((h) => h.textContent)
    expect(headers.indexOf('Cloud backup')).toBeGreaterThan(-1)
    expect(headers.indexOf('Backup file')).toBe(headers.indexOf('Cloud backup') + 1)
    expect(headers).not.toContain('Backup')
    expect(screen.getByText('Save your log as a file, or restore one from a file.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Show recovery code' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Restore from cloud backup' })).toBeInTheDocument()
    expect(await toggle()).toHaveAttribute('aria-checked', 'true')

    expect(await screen.findByText('Not saved yet')).toBeInTheDocument()
    await writeCloudState(db, { lastSuccessAt: at(TODAY, '18:04') })
    expect(await screen.findByText('Last saved today, 18:04')).toBeInTheDocument()
    await writeCloudState(db, { lastSuccessAt: at('2026-11-10', '18:04') })
    expect(await screen.findByText('Last saved yesterday, 18:04')).toBeInTheDocument()
    // Calendar days: 23:59 nine days back is nine days ago, not eight.
    await writeCloudState(db, { lastSuccessAt: at('2026-11-02', '23:59') })
    expect(await screen.findByText('Last saved 9 days ago')).toBeInTheDocument()
    await writeCloudState(db, { updateNeeded: true })
    expect(await screen.findByText('Update Grit to keep backing up')).toBeInTheDocument()
  })

  it('settingsCloud_switchOff_keep', async () => {
    await startSession(db, TODAY)
    const server = fakeCloudServer(NOW)
    show()
    await userEvent.click(await toggle())
    const ask = await screen.findByRole('dialog', { name: ASK_DELETE })
    await userEvent.click(within(ask).getByRole('button', { name: 'Keep them' }))
    await waitFor(() => expect(screen.getByRole('switch', { name: SWITCH })).toHaveAttribute('aria-checked', 'false'))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect((await readCloudState(db)).on).toBe(false)
    expect(server.calls).toEqual([])

    // Back on: it resumes under the same code, with an upload at once.
    const code = (await readCloudState(db)).code
    await userEvent.click(screen.getByRole('switch', { name: SWITCH }))
    await waitFor(() => expect(screen.getByRole('switch', { name: SWITCH })).toHaveAttribute('aria-checked', 'true'))
    expect(screen.queryByRole('dialog')).toBeNull()
    await settleUploads(db)
    expect(server.ops()).toEqual(['upload'])
    const state = await readCloudState(db)
    expect(state.code).toBe(code)
    expect(state.lastSuccessAt).toBe(NOW)
  })

  it('settingsCloud_switchOff_delete_unreachable_staysOn', async () => {
    await startSession(db, TODAY)
    const server = fakeCloudServer(NOW)
    await uploadAs(db, (await readCloudState(db)).code!, NOW)
    server.calls.length = 0
    server.up = false
    show()
    await userEvent.click(await toggle())
    await userEvent.click(within(await screen.findByRole('dialog', { name: ASK_DELETE })).getByRole('button', { name: 'Delete them' }))
    expect(await screen.findByText(UNREACHABLE)).toBeInTheDocument()
    // Off while it tried, so no upload could start; back on once the delete failed.
    await waitFor(() => expect(screen.getByRole('switch', { name: SWITCH })).toHaveAttribute('aria-checked', 'true'))
    expect((await readCloudState(db)).on).toBe(true)
    expect(server.ops()).toEqual(['delete'])

    // With the server there, Delete them deletes, and the switch goes off.
    server.up = true
    await userEvent.click(screen.getByRole('switch', { name: SWITCH }))
    await userEvent.click(within(await screen.findByRole('dialog', { name: ASK_DELETE })).getByRole('button', { name: 'Delete them' }))
    // The switch goes off at once; the delete's result follows.
    expect(await screen.findByText('Not saved yet')).toBeInTheDocument()
    expect(screen.getByRole('switch', { name: SWITCH })).toHaveAttribute('aria-checked', 'false')
    expect(server.ops()).toEqual(['delete', 'delete'])
    const state = await readCloudState(db)
    expect(state.on).toBe(false)
    // Nothing is left on the server: turned back on, the log goes up again, not skipped as unchanged.
    expect(state.lastHash).toBeNull()
  })
})
