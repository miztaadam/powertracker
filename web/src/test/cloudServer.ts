import { vi } from 'vitest'
import { handleBackup, type BackupOp } from '../../api/_lib/backupServer'
import { memoryStore } from '../../api/_lib/memoryStore'
import type { GritDb } from '../db/db'
import { CLOUD_KEY, ensureCode, writeCloudState } from '../cloud/state'
import { maybeUpload, uploadInFlight } from '../cloud/uploader'

/*
 * The cloud backup's server in the screens' unit tests: the real one (`api/_lib/backupServer.ts`) on a memory store,
 * behind a stubbed `fetch`, as `cloud/uploader.test.ts` has it. Each test that uses it turns the cloud seam off first
 * (`cloudOn()`); test/setup.ts turns it back on before the next test.
 */

export type ServerCall = { op: BackupOp; device: string | null }

export function fakeCloudServer(nowMs: number) {
  const store = memoryStore()
  const server = {
    now: nowMs,
    /** False: every request fails as with no signal. */
    up: true,
    calls: [] as ServerCall[],
    ops: () => server.calls.map((c) => c.op),
  }
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    const op = url.replace('/api/backup/', '') as BackupOp
    server.calls.push({ op, device: new Headers(init.headers).get('X-Grit-Device') })
    if (!server.up) throw new TypeError('Failed to fetch')
    // Node's Request does not take jsdom's AbortSignal: the signal stays with the client.
    const request = new Request(`https://grit.test${url}`, { method: init.method, headers: init.headers, body: init.body })
    return handleBackup(op, request, store, server.now, 'preview/')
  })
  return server
}

/** Lets the cloud backup run in this test (test/setup.ts shuts it before each test). */
export function cloudOn() {
  localStorage.removeItem(CLOUD_KEY)
}

/** Waits for any upload still running on `db`, so the database is not closed under it. */
export async function settleUploads(db: GritDb) {
  while (uploadInFlight(db)) await uploadInFlight(db)?.catch(() => undefined)
}

/** Puts a backup of `db`'s log on the server under `code` (normalized), as another phone would have. */
export async function uploadAs(db: GritDb, code: string, nowMs: number) {
  await ensureCode(db) // the device id, once
  await writeCloudState(db, { code })
  const outcome = await maybeUpload(db, { force: true, nowMs })
  if (outcome !== 'uploaded') throw new Error(`upload: ${outcome}`)
}
