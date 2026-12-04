import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import Dexie from 'dexie'
import { handleBackup, type BackupOp } from '../../api/_lib/backupServer'
import { memoryStore } from '../../api/_lib/memoryStore'
import { encodeBackup, exportBackup } from '../backup/backup'
import { ensureSeeded, openGritDb, type GritDb } from '../db/db'
import { takeOver } from './api'
import { contentHash, deriveKeys, open as openEnvelope } from './crypto'
import { CLOUD_KEY, ensureCode, readCloudState, writeCloudState } from './state'
import { maybeUpload, uploadInFlight } from './uploader'

const T0 = 1_793_000_000_000
const MINUTE = 60_000

let n = 0
const dbs: { db: GritDb; name: string }[] = []
async function openDb(): Promise<GritDb> {
  const name = `grit-cloud-upload-test-${++n}`
  const db = await openGritDb(name)
  dbs.push({ db, name })
  await ensureSeeded(db)
  return db
}
async function addSession(db: GritDb, date: string) {
  await db.sessions.add({ date, bodyweightKg: null, readiness: null })
}

type Call = { op: BackupOp; device: string | null; id: string | null }
/** The real server (`api/_lib/backupServer.ts`) on a memory store, behind a stubbed `fetch`. */
function fakeServer() {
  const store = memoryStore()
  const server = {
    now: T0,
    up: true,
    /** Answers instead of the server when set. */
    answer: null as null | ((op: BackupOp) => Response),
    /** While set, each request waits for it before it is answered. */
    hold: null as Promise<void> | null,
    calls: [] as Call[],
    uploads: () => server.calls.filter((c) => c.op === 'upload'),
  }
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    const op = url.replace('/api/backup/', '') as BackupOp
    const headers = new Headers(init.headers)
    server.calls.push({ op, device: headers.get('X-Grit-Device'), id: headers.get('X-Grit-Id') })
    if (server.hold) await server.hold
    if (!server.up) throw new TypeError('Failed to fetch')
    if (server.answer) return server.answer(op)
    // Node's Request does not take jsdom's AbortSignal: the signal stays with the client.
    const request = new Request(`https://grit.test${url}`, { method: init.method, headers: init.headers, body: init.body })
    return handleBackup(op, request, store, server.now, 'preview/')
  })
  return server
}

const hashOf = async (db: GritDb) => contentHash(encodeBackup({ ...(await exportBackup(db, T0)), exportedAt: 0 }))

beforeEach(() => {
  localStorage.removeItem(CLOUD_KEY)
})
afterEach(async () => {
  for (const { db, name } of dbs.splice(0)) {
    await uploadInFlight(db)
    db.close()
    await Dexie.delete(name)
  }
  vi.unstubAllGlobals()
  localStorage.removeItem(CLOUD_KEY)
})

describe('cloud uploader', () => {
  it('cloudUpload_emptyLog_uploadsNothing', async () => {
    const server = fakeServer()
    const db = await openDb()
    expect(await maybeUpload(db, { force: true, nowMs: T0 })).toBe('empty')
    expect(server.calls).toEqual([])
    expect((await readCloudState(db)).lastHash).toBeNull()

    // An upload that was due (the switch turned on, say) is not due for an empty log: no 7-day card for it.
    await writeCloudState(db, { pendingSince: T0 - 8 * 24 * 60 * MINUTE })
    expect(await maybeUpload(db, { force: true, nowMs: T0 })).toBe('empty')
    expect((await readCloudState(db)).pendingSince).toBeNull()
  })

  it('cloudUpload_unchanged_noRequest', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    expect(await maybeUpload(db, { force: true, nowMs: T0 })).toBe('uploaded')
    expect(server.calls).toHaveLength(1)

    await writeCloudState(db, { pendingSince: T0 + MINUTE })
    expect(await maybeUpload(db, { force: true, nowMs: T0 + 2 * MINUTE })).toBe('unchanged')
    expect(server.calls).toHaveLength(1)
    const state = await readCloudState(db)
    expect(state.pendingSince).toBeNull()
    expect(state.lastAttemptAt).toBe(T0)
  })

  it('cloudUpload_unchangedButLastSaveOver180DaysAgo_uploadsAnyway', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    expect(await maybeUpload(db, { force: false, nowMs: T0 })).toBe('uploaded')
    const days180 = 180 * 24 * 60 * MINUTE
    // 180 days on, the same log: nothing to send yet.
    server.now = T0 + days180
    expect(await maybeUpload(db, { force: false, nowMs: T0 + days180 })).toBe('unchanged')
    expect(server.uploads()).toHaveLength(1)
    // Past 180 days: sent again, so the clean-up (730 days without an upload) never reaches a phone left idle.
    server.now = T0 + days180 + 1
    expect(await maybeUpload(db, { force: false, nowMs: T0 + days180 + 1 })).toBe('uploaded')
    expect(server.uploads()).toHaveLength(2)
    expect((await readCloudState(db)).lastSuccessAt).toBe(T0 + days180 + 1)
    // And then not again until the log changes or another 180 days pass.
    expect(await maybeUpload(db, { force: true, nowMs: T0 + days180 + 2 })).toBe('unchanged')
  })

  it('cloudUpload_pageHidden_asksForKeepalive', async () => {
    const server = fakeServer()
    const keepalive: boolean[] = []
    const serve = globalThis.fetch
    vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
      keepalive.push(init.keepalive === true)
      return serve(url, init)
    })
    const db = await openDb()
    await addSession(db, '2026-12-01')
    expect(await maybeUpload(db, { force: true, nowMs: T0, pageHidden: true })).toBe('uploaded')
    await addSession(db, '2026-12-02')
    expect(await maybeUpload(db, { force: true, nowMs: T0 + MINUTE })).toBe('uploaded')
    expect(server.uploads()).toHaveLength(2)
    // A small log goes with keepalive only when the page is being hidden.
    expect(keepalive).toEqual([true, false])
  })

  it('cloudUpload_throttledWithinTheHour_unlessForced', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    expect(await maybeUpload(db, { force: false, nowMs: T0 })).toBe('uploaded')

    await addSession(db, '2026-12-02')
    expect(await maybeUpload(db, { force: false, nowMs: T0 + 30 * MINUTE })).toBe('throttled')
    expect(server.uploads()).toHaveLength(1)
    let state = await readCloudState(db)
    expect(state.pendingSince).toBe(T0 + 30 * MINUTE)
    expect(state.lastAttemptAt).toBe(T0)

    server.now = T0 + 31 * MINUTE
    expect(await maybeUpload(db, { force: true, nowMs: T0 + 31 * MINUTE })).toBe('uploaded')
    expect(server.uploads()).toHaveLength(2)

    await addSession(db, '2026-12-03')
    expect(await maybeUpload(db, { force: false, nowMs: T0 + 90 * MINUTE })).toBe('throttled')
    server.now = T0 + 92 * MINUTE
    expect(await maybeUpload(db, { force: false, nowMs: T0 + 92 * MINUTE })).toBe('uploaded')
    expect(server.uploads()).toHaveLength(3)
    state = await readCloudState(db)
    expect(state.lastAttemptAt).toBe(T0 + 92 * MINUTE)
  })

  it('cloudUpload_success_setsStateAndClearsPending', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    await writeCloudState(db, { updateNeeded: true, pendingSince: T0 - 5 * MINUTE })
    server.now = T0 + 7
    expect(await maybeUpload(db, { force: true, nowMs: T0 })).toBe('uploaded')

    const state = await readCloudState(db)
    expect(state.lastHash).toBe(await hashOf(db))
    expect(state.lastSuccessAt).toBe(T0 + 7) // the server's savedAt
    expect(state.lastAttemptAt).toBe(T0)
    expect(state.pendingSince).toBeNull()
    expect(state.updateNeeded).toBe(false)
    expect(server.uploads()).toEqual([{ op: 'upload', device: state.device, id: (await deriveKeys(state.code!)).backupId }])

    // What was uploaded is this log, with the real exportedAt, locked with this phone's code.
    const download = await fetch('/api/backup/download', {
      method: 'POST',
      headers: { 'X-Grit-Api': '1', 'X-Grit-Id': (await deriveKeys(state.code!)).backupId, 'X-Grit-Key': (await deriveKeys(state.code!)).writeKey },
    })
    const text = await openEnvelope(await deriveKeys(state.code!), new Uint8Array(await download.arrayBuffer()))
    expect(text).toBe(encodeBackup(await exportBackup(db, T0)))
  })

  it('cloudUpload_failure_keepsPendingSince', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    server.up = false
    expect(await maybeUpload(db, { force: true, nowMs: T0 })).toBe('failed')
    expect(await maybeUpload(db, { force: true, nowMs: T0 + 5 * MINUTE })).toBe('failed')
    let state = await readCloudState(db)
    expect(state.pendingSince).toBe(T0)
    expect(state.lastAttemptAt).toBe(T0 + 5 * MINUTE)
    expect(state.lastHash).toBeNull()
    expect(state.lastSuccessAt).toBeNull()

    // Any other answer is a failure too, and keeps the first pending time.
    server.up = true
    server.answer = () => new Response(JSON.stringify({ error: 'RATE_LIMITED' }), { status: 429 })
    expect(await maybeUpload(db, { force: true, nowMs: T0 + 10 * MINUTE })).toBe('failed')
    state = await readCloudState(db)
    expect(state.pendingSince).toBe(T0)
    expect(state.updateNeeded).toBe(false)
  })

  it('cloudUpload_takenOver_startsNewCodeWithLead', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    expect(await maybeUpload(db, { force: true, nowMs: T0 })).toBe('uploaded')
    await writeCloudState(db, { screenSeen: true, codeSaved: true })
    const before = await readCloudState(db)

    // Another phone restored with this code and claimed it.
    expect(await takeOver(await deriveKeys(before.code!), 'another-phone')).toEqual({ ok: true, value: undefined })

    await addSession(db, '2026-12-02')
    expect(await maybeUpload(db, { force: true, nowMs: T0 + MINUTE })).toBe('takenOver')
    const after = await readCloudState(db)
    expect(after.code).not.toBe(before.code)
    expect(after.code).toMatch(/^[0-9A-HJKMNP-TV-Z]{25}$/)
    expect(after.device).toBe(before.device)
    expect(after).toMatchObject({
      takenOver: true,
      screenSeen: false,
      codeSaved: false,
      lastHash: null,
      lastSuccessAt: null,
      pendingSince: T0 + MINUTE,
      takeoverPending: false,
    })

    // The next upload goes under the new code.
    server.now = T0 + 2 * MINUTE
    expect(await maybeUpload(db, { force: true, nowMs: T0 + 2 * MINUTE })).toBe('uploaded')
    expect(server.uploads().at(-1)!.id).toBe((await deriveKeys(after.code!)).backupId)
  })

  it('cloudUpload_updateGrit_setsFlag', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    server.answer = () => new Response(JSON.stringify({ error: 'UPDATE_GRIT' }), { status: 426 })
    expect(await maybeUpload(db, { force: true, nowMs: T0 })).toBe('updateNeeded')
    const state = await readCloudState(db)
    expect(state.updateNeeded).toBe(true)
    expect(state.pendingSince).toBe(T0)
    expect(state.lastHash).toBeNull()
  })

  it('cloudTakeoverPending_claimsBeforeUpload', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    await ensureCode(db)
    await writeCloudState(db, { takeoverPending: true })

    server.up = false
    expect(await maybeUpload(db, { force: true, nowMs: T0 })).toBe('failed')
    expect(server.calls.map((c) => c.op)).toEqual(['takeover'])
    let state = await readCloudState(db)
    expect(state.pendingSince).toBe(T0)
    expect(state.takeoverPending).toBe(true)
    expect(state.lastAttemptAt).toBeNull()

    // A server that asks for a newer Grit: the flag is set, still no upload.
    server.up = true
    server.answer = () => new Response(JSON.stringify({ error: 'UPDATE_GRIT' }), { status: 426 })
    expect(await maybeUpload(db, { force: true, nowMs: T0 + MINUTE })).toBe('updateNeeded')
    expect(server.calls.map((c) => c.op)).toEqual(['takeover', 'takeover'])
    state = await readCloudState(db)
    expect(state.updateNeeded).toBe(true)
    expect(state.pendingSince).toBe(T0)
    expect(state.takeoverPending).toBe(true)
  })

  it('cloudTakeoverPending_notFound_uploadsAnyway', async () => {
    // Restored from a backup that was deleted since: the claim finds nothing, and the upload makes the backup again.
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    const state = await ensureCode(db)
    await writeCloudState(db, { takeoverPending: true })

    expect(await maybeUpload(db, { force: false, nowMs: T0 })).toBe('uploaded')
    const keys = await deriveKeys(state.code!)
    expect(server.calls).toEqual([
      { op: 'takeover', device: state.device, id: keys.backupId },
      { op: 'upload', device: state.device, id: keys.backupId },
    ])
    const after = await readCloudState(db)
    expect(after.takeoverPending).toBe(false)
    expect(after.pendingSince).toBeNull()
    expect(after.code).toBe(state.code)

    // This phone is the backup's current device: its next upload is accepted.
    await addSession(db, '2026-12-02')
    server.now = T0 + 61 * MINUTE
    expect(await maybeUpload(db, { force: false, nowMs: T0 + 61 * MINUTE })).toBe('uploaded')
  })

  it('cloudTakeoverPending_failure_keepsEarlierPendingSince', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    await ensureCode(db)
    await writeCloudState(db, { takeoverPending: true, pendingSince: T0 - 180 * MINUTE })
    server.up = false
    expect(await maybeUpload(db, { force: true, nowMs: T0 })).toBe('failed')
    expect((await readCloudState(db)).pendingSince).toBe(T0 - 180 * MINUTE)
  })

  it('cloudUpload_forcedDuringUnforcedRun_runsForcedAfter', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    expect(await maybeUpload(db, { force: false, nowMs: T0 })).toBe('uploaded')

    // A change within the hour: an unforced run would be throttled. Its claim is held open.
    await addSession(db, '2026-12-02')
    await writeCloudState(db, { takeoverPending: true })
    let release!: () => void
    server.hold = new Promise<void>((resolve) => (release = resolve))
    const unforced = maybeUpload(db, { force: false, nowMs: T0 + MINUTE })
    await vi.waitFor(() => expect(server.calls.map((c) => c.op)).toEqual(['upload', 'takeover']))

    // A finished session asks for a forced run meanwhile; so does a second caller.
    const forced = maybeUpload(db, { force: true, nowMs: T0 + 2 * MINUTE })
    const forcedAgain = maybeUpload(db, { force: true, nowMs: T0 + 2 * MINUTE })
    expect(forcedAgain).toBe(forced)
    expect(forced).not.toBe(unforced)
    // An unforced call still joins the running run.
    expect(maybeUpload(db, { force: false, nowMs: T0 + 2 * MINUTE })).toBe(unforced)
    expect(uploadInFlight(db)).not.toBeNull()

    server.hold = null
    release()
    expect(await unforced).toBe('throttled')
    expect(await forced).toBe('uploaded')
    expect(server.calls.map((c) => c.op)).toEqual(['upload', 'takeover', 'upload'])
    expect(uploadInFlight(db)).toBeNull()
    expect((await readCloudState(db)).lastAttemptAt).toBe(T0 + 2 * MINUTE)
  })

  it('cloudUpload_concurrentCalls_uploadOnce', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    const first = maybeUpload(db, { force: true, nowMs: T0 })
    const second = maybeUpload(db, { force: true, nowMs: T0 })
    expect(second).toBe(first)
    expect(await Promise.all([first, second])).toEqual(['uploaded', 'uploaded'])
    expect(server.uploads()).toHaveLength(1)
    expect(uploadInFlight(db)).toBeNull()

    // Once it has finished, the next call runs on its own.
    expect(await maybeUpload(db, { force: true, nowMs: T0 + MINUTE })).toBe('unchanged')
  })

  it('cloudUpload_disabledSeam_noRequest', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    localStorage.setItem(CLOUD_KEY, 'off')
    expect(await maybeUpload(db, { force: true, nowMs: T0 })).toBe('disabled')
    expect(server.calls).toEqual([])
    expect(await db.meta.where('key').startsWith('cloud:').count()).toBe(0)
  })

  it('cloudUpload_off_noRequest', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    await writeCloudState(db, { on: false, takeoverPending: true })
    expect(await maybeUpload(db, { force: true, nowMs: T0 })).toBe('off')
    expect(server.calls).toEqual([])
    expect((await readCloudState(db)).pendingSince).toBeNull()
  })

  it('cloudUpload_takeoverPending_claimsEvenWhenUnchangedOrThrottled', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-12-01')
    expect(await maybeUpload(db, { force: false, nowMs: T0 })).toBe('uploaded')

    // Unchanged: the claim is still made.
    await writeCloudState(db, { takeoverPending: true })
    expect(await maybeUpload(db, { force: false, nowMs: T0 + MINUTE })).toBe('unchanged')
    expect(server.calls.map((c) => c.op)).toEqual(['upload', 'takeover'])
    expect((await readCloudState(db)).takeoverPending).toBe(false)

    // Throttled: the claim is still made, the upload waits.
    await addSession(db, '2026-12-02')
    await writeCloudState(db, { takeoverPending: true })
    expect(await maybeUpload(db, { force: false, nowMs: T0 + 2 * MINUTE })).toBe('throttled')
    expect(server.calls.map((c) => c.op)).toEqual(['upload', 'takeover', 'takeover'])
    const state = await readCloudState(db)
    expect(state.takeoverPending).toBe(false)
    expect(state.pendingSince).toBe(T0 + 2 * MINUTE)
  })
})
