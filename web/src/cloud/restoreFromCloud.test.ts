import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import Dexie from 'dexie'
import { handleBackup, type BackupOp } from '../../api/_lib/backupServer'
import { memoryStore } from '../../api/_lib/memoryStore'
import { encodeBackup, exportBackup, restoreBackup } from '../backup/backup'
import { ensureSeeded, openGritDb, type GritDb } from '../db/db'
import { grit } from '../domain'
import { takeOver, uploadCopy } from './api'
import { deriveKeys, newCode, open as openEnvelope, seal } from './crypto'
import { adoptRestoredCode, findBackup, type FoundBackup } from './restoreFromCloud'
import { CLOUD_KEY, ensureCode, readCloudState } from './state'
import { maybeUpload, uploadInFlight } from './uploader'

const T0 = 1_793_000_000_000
const DAY = 86_400_000

let n = 0
const dbs: { db: GritDb; name: string }[] = []
async function openDb(): Promise<GritDb> {
  const name = `grit-cloud-restore-test-${++n}`
  const db = await openGritDb(name)
  dbs.push({ db, name })
  await ensureSeeded(db)
  return db
}
async function addSession(db: GritDb, date: string) {
  await db.sessions.add({ date, bodyweightKg: null, readiness: null })
}

type Call = { op: BackupOp; device: string | null; id: string | null; copy: string | null }
/** The real server (`api/_lib/backupServer.ts`) on a memory store, behind a stubbed `fetch`. */
function fakeServer() {
  const store = memoryStore()
  const server = {
    now: T0,
    up: true,
    calls: [] as Call[],
    ops: () => server.calls.map((c) => c.op),
    /** While set, each request waits for it before it is answered. */
    hold: null as Promise<void> | null,
    /** Answers instead of the server when it gives a Response. */
    answer: null as null | ((op: BackupOp) => Response | null),
  }
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    const op = url.replace('/api/backup/', '') as BackupOp
    const headers = new Headers(init.headers)
    server.calls.push({ op, device: headers.get('X-Grit-Device'), id: headers.get('X-Grit-Id'), copy: headers.get('X-Grit-Copy') })
    if (server.hold) await server.hold
    if (!server.up) throw new TypeError('Failed to fetch')
    const answer = server.answer?.(op)
    if (answer) return answer
    // Node's Request does not take jsdom's AbortSignal: the signal stays with the client.
    const request = new Request(`https://grit.test${url}`, { method: init.method, headers: init.headers, body: init.body })
    return handleBackup(op, request, store, server.now, 'preview/')
  })
  return server
}

/** Phone A: one more session before each upload, one upload on each of the given days (from T0). */
async function phoneA(server: ReturnType<typeof fakeServer>, days: number[] = [0]): Promise<{ db: GritDb; code: string }> {
  const db = await openDb()
  for (const [i, d] of days.entries()) {
    await addSession(db, `2026-11-${String(10 + i).padStart(2, '0')}`)
    server.now = T0 + d * DAY
    expect(await maybeUpload(db, { force: true, nowMs: T0 + d * DAY })).toBe('uploaded')
  }
  const code = (await readCloudState(db)).code!
  return { db, code }
}

const found = async (input: string, day?: string): Promise<FoundBackup> => {
  const r = await findBackup(input, day)
  if (!r.ok) throw new Error(`findBackup failed: ${r.error}`)
  return r.found
}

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
})

describe('restore from cloud', () => {
  it('findBackup_malformedCode_noRequest', async () => {
    const server = fakeServer()
    for (const input of ['', '   ', 'GRIT-12345', 'not a code at all', 'GRIT-ILOU0-00000-00000-00000-00000-00000-0']) {
      expect(await findBackup(input), input).toEqual({ ok: false, error: 'NO_BACKUP' })
    }
    expect(server.calls).toEqual([])

    // A real code with a tab, a newline and a no-break space inside it (pasted from a message) is found.
    const { code } = await phoneA(server)
    const shown = grit.recoveryCodeDisplay(code)
    const messy = `${shown.slice(0, 7)}\t${shown.slice(7, 15)}\n${shown.slice(15, 24)} ${shown.slice(24)}`
    const r = await findBackup(messy)
    expect(r.ok).toBe(true)
    expect(r.ok && r.found.code).toBe(code)
  })

  it('findBackup_404_noBackup', async () => {
    const server = fakeServer()
    expect(await findBackup(grit.recoveryCodeDisplay(newCode()))).toEqual({ ok: false, error: 'NO_BACKUP' })
    expect(server.ops()).toEqual(['list'])

    server.up = false
    expect(await findBackup(grit.recoveryCodeDisplay(newCode()))).toEqual({ ok: false, error: 'UNREACHABLE' })
  })

  it('findBackup_newest_decryptsAndDecodes', async () => {
    const server = fakeServer()
    const { db, code } = await phoneA(server, [0, 1, 2])
    server.calls.length = 0
    const f = await found(grit.recoveryCodeDisplay(code))
    expect(server.ops()).toEqual(['list', 'download'])
    expect(f.code).toBe(code)
    expect(f.keys.backupId).toBe((await deriveKeys(code)).backupId)
    expect(f.copies.map((c) => c.day)).toEqual([2, 1, 0].map((d) => new Date(T0 + d * DAY).toISOString().slice(0, 10)))
    expect(f.copy).toEqual(f.copies[0])
    expect(f.copy.savedAt).toBe(T0 + 2 * DAY)
    expect(f.text).toBe(encodeBackup(await exportBackup(db, T0 + 2 * DAY)))
    expect(f.file.sessions).toHaveLength(3)
  })

  it('findBackup_olderDay', async () => {
    const server = fakeServer()
    const { code } = await phoneA(server, [0, 1, 2])
    const day = new Date(T0).toISOString().slice(0, 10)
    server.calls.length = 0
    const f = await found(code, day)
    expect(server.calls.map((c) => [c.op, c.copy])).toEqual([
      ['list', null],
      ['download', day],
    ])
    expect(f.copy).toEqual(f.copies[2])
    expect(f.copy.savedAt).toBe(T0)
    expect(f.file.sessions).toHaveLength(1)
    expect(f.copies).toHaveLength(3)

    // A day that is not one of the copies finds nothing, without downloading.
    server.calls.length = 0
    expect(await findBackup(code, '2001-01-01')).toEqual({ ok: false, error: 'NO_BACKUP' })
    expect(server.ops()).toEqual(['list'])
  })

  it('findBackup_tooNew', async () => {
    const server = fakeServer()
    const db = await openDb()
    await addSession(db, '2026-11-10')
    const code = newCode()
    const keys = await deriveKeys(code)
    const text = JSON.stringify({ ...(await exportBackup(db, T0)), version: 9 })
    expect((await uploadCopy(keys, 'phone-from-the-future', await seal(keys, text))).ok).toBe(true)
    // The copies come with the answer, so an older one can be chosen.
    expect(await findBackup(code)).toEqual({ ok: false, error: 'TOO_NEW', copies: [{ day: '2026-10-26', savedAt: T0, size: expect.any(Number) }] })
    expect(server.ops()).toEqual(['upload', 'list', 'download'])
    // A copy chosen by its day that cannot be opened: just the error.
    expect(await findBackup(code, '2026-10-26')).toEqual({ ok: false, error: 'TOO_NEW' })
  })

  it('findBackup_wrongKeyEnvelope_corrupt', async () => {
    fakeServer()
    const db = await openDb()
    await addSession(db, '2026-11-10')
    const code = newCode()
    const other = await deriveKeys(newCode())
    // Stored under this code's id, but locked with another code's key.
    const envelope = await seal(other, encodeBackup(await exportBackup(db, T0)))
    expect((await uploadCopy(await deriveKeys(code), 'some-phone', envelope)).ok).toBe(true)
    expect(await findBackup(code)).toMatchObject({ ok: false, error: 'CORRUPT' })

    // Unlocked, but not a backup.
    const code2 = newCode()
    const keys2 = await deriveKeys(code2)
    expect((await uploadCopy(keys2, 'some-phone', await seal(keys2, '{"version":8}'))).ok).toBe(true)
    expect(await findBackup(code2)).toMatchObject({ ok: false, error: 'CORRUPT' })
  })

  it('findBackup_newestUnopenable_givesTheCopies_olderOneStillRestores', async () => {
    const server = fakeServer()
    const { code } = await phoneA(server, [0, 1])
    const keys = await deriveKeys(code)
    // The newest copy, a day later, is damaged.
    server.now = T0 + 2 * DAY
    const damaged = await seal(await deriveKeys(newCode()), 'not this code')
    expect((await uploadCopy(keys, (await readCloudState(dbs[0]!.db)).device!, damaged)).ok).toBe(true)
    const days = [2, 1, 0].map((d) => new Date(T0 + d * DAY).toISOString().slice(0, 10))

    const r = await findBackup(code)
    expect(r).toMatchObject({ ok: false, error: 'CORRUPT' })
    expect(!r.ok && r.copies?.map((c) => c.day)).toEqual(days)
    // An older copy is found and opens.
    const older = await found(code, days[1])
    expect(older.file.sessions).toHaveLength(2)
    // Other errors come without copies.
    server.up = false
    expect(await findBackup(code)).toEqual({ ok: false, error: 'UNREACHABLE' })
  })

  it('cloudRestore_refused_keepsState', async () => {
    const server = fakeServer()
    const b = await openDb()
    await addSession(b, '2026-12-01')
    await ensureCode(b)
    const before = await readCloudState(b)

    const db = await openDb()
    await addSession(db, '2026-11-10')
    const code = newCode()
    const keys = await deriveKeys(code)
    await uploadCopy(keys, 'phone-from-the-future', await seal(keys, JSON.stringify({ ...(await exportBackup(db, T0)), version: 9 })))
    server.calls.length = 0

    expect(await findBackup(code)).toMatchObject({ ok: false, error: 'TOO_NEW' })
    expect(await readCloudState(b)).toEqual(before)
    expect(server.ops()).not.toContain('takeover')
    expect(server.ops()).not.toContain('upload')
  })

  it('adoptRestoredCode_setsStateAndClaims', async () => {
    const server = fakeServer()
    const a = await phoneA(server, [0, 1])
    const aDevice = (await readCloudState(a.db)).device

    // Phone B had its own code and log, backed up once, with a later change still waiting (throttled).
    const b = await openDb()
    await addSession(b, '2026-12-01')
    expect(await maybeUpload(b, { force: true, nowMs: T0 + DAY })).toBe('uploaded')
    await addSession(b, '2026-12-02')
    expect(await maybeUpload(b, { force: false, nowMs: T0 + DAY + 60_000 })).toBe('throttled')
    const own = await readCloudState(b)
    expect(own.lastHash).not.toBeNull()
    expect(own.pendingSince).not.toBeNull()
    expect(own.lastSuccessAt).toBe(T0 + DAY)

    // It restores phone A's backup. The server is held, so the state can be read before the forced run answers.
    const f = await found(grit.recoveryCodeDisplay(a.code))
    await restoreBackup(b, f.file)
    server.calls.length = 0
    server.now = T0 + 3 * DAY
    let release!: () => void
    server.hold = new Promise<void>((resolve) => (release = resolve))
    await adoptRestoredCode(b, f, T0 + 3 * DAY)
    await vi.waitFor(() => expect(server.ops()).toEqual(['takeover']))

    // Every field of "After a cloud restore".
    expect(await readCloudState(b)).toEqual({
      ...own,
      code: a.code,
      takeoverPending: true,
      codeSaved: true,
      screenSeen: true,
      takenOver: false,
      lastHash: null,
      lastSuccessAt: f.copy.savedAt,
      pendingSince: null,
    })
    expect(f.copy.savedAt).toBe(T0 + DAY)

    server.hold = null
    release()
    expect(await uploadInFlight(b)).toBe('uploaded')
    expect(server.calls.map((c) => [c.op, c.device, c.id])).toEqual([
      ['takeover', own.device, f.keys.backupId],
      ['upload', own.device, f.keys.backupId],
    ])
    const state = await readCloudState(b)
    expect(state.takeoverPending).toBe(false)
    expect(state.lastSuccessAt).toBe(T0 + 3 * DAY)
    expect(state.pendingSince).toBeNull()
    expect(state.lastHash).not.toBeNull()

    // The uploaded copy is the restored log.
    const latest = await found(a.code)
    expect(latest.copy.savedAt).toBe(T0 + 3 * DAY)
    expect(latest.file.sessions).toEqual(f.file.sessions)
    expect(await openEnvelope(f.keys, new Uint8Array(await (await fetch('/api/backup/download', {
      method: 'POST',
      headers: { 'X-Grit-Api': '1', 'X-Grit-Id': f.keys.backupId, 'X-Grit-Key': f.keys.writeKey },
    })).arrayBuffer()))).toBe(latest.text)

    // Phone A is now taken over: its next upload starts a new code.
    await addSession(a.db, '2026-12-02')
    server.now = T0 + 4 * DAY
    expect(await maybeUpload(a.db, { force: true, nowMs: T0 + 4 * DAY })).toBe('takenOver')
    expect((await readCloudState(a.db)).device).toBe(aDevice)
  })

  it('adoptRestoredCode_offline_thenLaterClaimsBeforeUploading', async () => {
    const server = fakeServer()
    const a = await phoneA(server)
    const b = await openDb()
    const f = await found(a.code)
    await restoreBackup(b, f.file)

    server.calls.length = 0
    server.up = false
    await adoptRestoredCode(b, f, T0 + DAY)
    expect(await uploadInFlight(b)).toBe('failed')
    let state = await readCloudState(b)
    expect(state.code).toBe(a.code)
    expect(state.device).not.toBeNull()
    expect(state.takeoverPending).toBe(true)
    expect(state.pendingSince).toBe(T0 + DAY)
    expect(state.lastSuccessAt).toBe(T0)
    expect(server.ops()).toEqual(['takeover'])

    // Back online, a later ordinary run claims first, then uploads once.
    server.up = true
    server.calls.length = 0
    server.now = T0 + 2 * DAY
    expect(await maybeUpload(b, { force: false, nowMs: T0 + 2 * DAY })).toBe('uploaded')
    expect(server.calls.map((c) => [c.op, c.device])).toEqual([
      ['takeover', state.device],
      ['upload', state.device],
    ])
    state = await readCloudState(b)
    expect(state.takeoverPending).toBe(false)
    expect(state.pendingSince).toBeNull()
    expect(state.lastSuccessAt).toBe(T0 + 2 * DAY)
  })

  it('adoptRestoredCode_waitsForInFlightUpload', async () => {
    const server = fakeServer()
    const a = await phoneA(server)

    // Phone B backs up under its own code X, which a third phone then takes over.
    const b = await openDb()
    await addSession(b, '2026-12-01')
    expect(await maybeUpload(b, { force: true, nowMs: T0 })).toBe('uploaded')
    const own = await readCloudState(b)
    const ownKeys = await deriveKeys(own.code!)
    expect((await takeOver(ownKeys, 'a-third-phone')).ok).toBe(true)

    // B's next upload is held open: it will answer TAKEN_OVER.
    let release!: () => void
    server.hold = new Promise<void>((resolve) => (release = resolve))
    await addSession(b, '2026-12-02')
    server.calls.length = 0
    const running = maybeUpload(b, { force: true, nowMs: T0 + DAY })
    await vi.waitFor(() => expect(server.ops()).toEqual(['upload']))

    // Meanwhile B restores A's backup and adopts its code.
    server.hold = null
    const f = await found(a.code)
    await restoreBackup(b, f.file)
    server.calls.length = 0
    let adopted = false
    const adopting = adoptRestoredCode(b, f, T0 + DAY).then(() => (adopted = true))
    await new Promise((r) => setTimeout(r, 50))
    expect(adopted).toBe(false) // it waits for the running upload
    expect((await readCloudState(b)).code).toBe(own.code)

    // The adopt's own run cannot claim yet (the server is busy), so the claim stays pending.
    server.answer = (op) => (op === 'takeover' ? new Response(JSON.stringify({ error: 'SERVER_ERROR' }), { status: 500 }) : null)
    release()
    expect(await running).toBe('takenOver')
    await adopting
    expect(await uploadInFlight(b)).toBe('failed')
    let state = await readCloudState(b)
    expect(state.code).toBe(a.code)
    expect(state.takeoverPending).toBe(true)
    expect(state.takenOver).toBe(false)
    expect(state.codeSaved).toBe(true)
    // (The held upload was counted before the restore.) Only the adopt's claim followed, under the restored code.
    expect(server.calls.map((c) => [c.op, c.id])).toEqual([['takeover', f.keys.backupId]])

    // The next run claims the restored code, then uploads under it.
    server.answer = null
    server.calls.length = 0
    server.now = T0 + 2 * DAY
    expect(await maybeUpload(b, { force: false, nowMs: T0 + 2 * DAY })).toBe('uploaded')
    expect(server.calls.map((c) => [c.op, c.id, c.device])).toEqual([
      ['takeover', f.keys.backupId, own.device],
      ['upload', f.keys.backupId, own.device],
    ])
    state = await readCloudState(b)
    expect(state.code).toBe(a.code)
    expect(state.takeoverPending).toBe(false)
  })
})
