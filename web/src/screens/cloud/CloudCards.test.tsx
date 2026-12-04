import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ensureCode, readCloudState, writeCloudState } from '../../cloud/state'
import type { GritDb } from '../../db/db'
import { cloudOn, fakeCloudServer, settleUploads } from '../../test/cloudServer'
import { TODAY, startSession, todayFixture } from '../../test/todayFixture'
import { CloudCards } from './CloudCards'

let fx: ReturnType<typeof todayFixture>
let db: GritDb
const NOW = new Date(`${TODAY}T18:04:00`).getTime()
const DAY = 86_400_000
const SAVE_CARD = "Save your backup code. You'll need it on a new phone."
const FAILING_CARD = "Your log hasn't been backed up for 7 days."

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

const show = () => render(<CloudCards db={db} today={TODAY} now={() => NOW} />)
/** Lets the cards read the state, so a card that is not shown has had its chance. */
const settled = () => new Promise((done) => setTimeout(done, 50))

describe('the cloud cards on Today', () => {
  it('todayCards_saveCode_and_failing', async () => {
    // The code screen not closed yet: it is still to come, so no card.
    show()
    await settled()
    expect(screen.queryByText(SAVE_CARD)).toBeNull()
    cleanup()

    // Closed without saving: the card, with the code a tap away.
    await writeCloudState(db, { screenSeen: true })
    show()
    expect(await screen.findByText(SAVE_CARD)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Show code' })).toBeInTheDocument()
    expect(screen.queryByText(FAILING_CARD)).toBeNull()
    cleanup()

    // Saved: no card. Pending for six days: still quiet.
    await writeCloudState(db, { codeSaved: true, pendingSince: NOW - 6 * DAY })
    show()
    await settled()
    expect(screen.queryByText(SAVE_CARD)).toBeNull()
    expect(screen.queryByText(FAILING_CARD)).toBeNull()
    cleanup()

    // Seven days: the failing card. Try now uploads, and the card goes.
    await writeCloudState(db, { pendingSince: NOW - 7 * DAY })
    await startSession(db, TODAY)
    const server = fakeCloudServer(NOW)
    show()
    expect(await screen.findByText(FAILING_CARD)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Export a backup file' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Try now' }))
    await waitFor(() => expect(screen.queryByText(FAILING_CARD)).toBeNull())
    expect(server.ops()).toEqual(['upload'])
    expect((await readCloudState(db)).pendingSince).toBeNull()
    cleanup()

    // Switched off: neither card, whatever is pending.
    await writeCloudState(db, { on: false, codeSaved: false, pendingSince: NOW - 30 * DAY })
    show()
    await settled()
    expect(screen.queryByText(SAVE_CARD)).toBeNull()
    expect(screen.queryByText(FAILING_CARD)).toBeNull()
  })
})
