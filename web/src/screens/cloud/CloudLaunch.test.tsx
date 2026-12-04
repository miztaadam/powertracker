import { cleanup, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { newCode } from '../../cloud/crypto'
import { ensureCode, readCloudState, writeCloudState } from '../../cloud/state'
import { maybeUpload } from '../../cloud/uploader'
import type { GritDb } from '../../db/db'
import { cloudOn, fakeCloudServer, settleUploads, uploadAs } from '../../test/cloudServer'
import { TODAY, addDays, startSession, todayFixture } from '../../test/todayFixture'
import { CloudLaunch } from './CloudLaunch'
import { TAKEN_OVER_LEAD } from './CodeDialog'

let fx: ReturnType<typeof todayFixture>
let other: ReturnType<typeof todayFixture>
let db: GritDb
/** The other phone, which restores with this phone's code. */
let theirs: GritDb
const NOW = new Date(`${TODAY}T20:00:00`).getTime()

beforeEach(async () => {
  cloudOn()
  fx = todayFixture()
  other = todayFixture()
  db = await fx.open()
  theirs = await other.open()
})
afterEach(async () => {
  cleanup()
  await settleUploads(db)
  await settleUploads(theirs)
  await fx.dispose()
  await other.dispose()
  vi.unstubAllGlobals()
})

describe('the cloud backup at launch', () => {
  it('cloudLaunch_takeoverDuringUse_opensNoDialog_untilTheNextLaunch', async () => {
    fakeCloudServer(NOW)
    const code = newCode()
    await startSession(db, TODAY)
    await uploadAs(db, code, NOW - 60_000)
    await writeCloudState(db, { screenSeen: true, codeSaved: true })
    // The other phone restores with this phone's code, and claims it.
    await ensureCode(theirs)
    await writeCloudState(theirs, { code, takeoverPending: true })
    await startSession(theirs, TODAY)
    expect(await maybeUpload(theirs, { force: true, nowMs: NOW })).toBe('uploaded')

    const settled = vi.fn()
    render(<CloudLaunch db={db} onSettled={settled} />)
    await waitFor(() => expect(settled).toHaveBeenCalledOnce())
    await settleUploads(db)

    // In use: this phone's next backup is refused (409) and starts a new code. No dialog interrupts the lifter.
    await writeCloudState(db, { lastHash: null })
    expect(await maybeUpload(db, { force: true, nowMs: NOW })).toBe('takenOver')
    const state = await readCloudState(db)
    expect(state.code).not.toBe(code)
    expect(state.takenOver).toBe(true)
    await new Promise((done) => setTimeout(done, 100))
    expect(screen.queryByRole('dialog')).toBeNull()
    cleanup()

    // The next launch shows the new code, with the takeover lead.
    render(<CloudLaunch db={db} onSettled={() => {}} />)
    expect(await screen.findByText(TAKEN_OVER_LEAD)).toBeInTheDocument()
    expect(screen.getByRole('dialog', { name: 'Your cloud backup is on' })).toBeInTheDocument()
  })

  it('cloudLaunch_pageHiddenUpload_onlyItAsksForKeepalive', async () => {
    const server = fakeCloudServer(NOW)
    const keepalive: boolean[] = []
    const serve = globalThis.fetch
    vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
      keepalive.push(init.keepalive === true)
      return serve(url, init)
    })
    await ensureCode(db)
    await writeCloudState(db, { screenSeen: true, codeSaved: true })
    await startSession(db, TODAY)
    render(<CloudLaunch db={db} onSettled={() => {}} />)
    // The launch's upload: an ordinary request.
    await waitFor(() => expect(server.ops()).toEqual(['upload']))
    await settleUploads(db)
    // The page is hidden: its upload may outlive the page. (A changed log, and no attempt this hour, so it goes.)
    await startSession(db, addDays(TODAY, -1))
    await writeCloudState(db, { lastAttemptAt: null })
    try {
      Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'hidden' })
      document.dispatchEvent(new Event('visibilitychange'))
      await waitFor(() => expect(server.ops()).toEqual(['upload', 'upload']))
      await settleUploads(db)
    } finally {
      delete (document as { visibilityState?: unknown }).visibilityState
    }
    expect(keepalive).toEqual([false, true])
  })

  it('cloudLaunch_unreadableState_settlesWithNoDialog', async () => {
    // The guide's gate waits for onSettled: a database that cannot be read must not keep it waiting.
    db.close()
    const settled = vi.fn()
    render(<CloudLaunch db={db} onSettled={settled} />)
    await waitFor(() => expect(settled).toHaveBeenCalledOnce())
    expect(screen.queryByRole('dialog')).toBeNull()
  })
})
