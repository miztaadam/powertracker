// @vitest-environment node
import { createHash } from 'node:crypto'
import { describe, expect, it } from 'vitest'
import { handleBackup } from './backupServer.js'
import { runCleanup } from './cleanup.js'
import { memoryStore } from './memoryStore.js'

const DAY = 24 * 60 * 60 * 1000
const T0 = Date.UTC(2026, 11, 4, 10, 0, 0)
const P = 'prod/'

const idOf = (n: number) => createHash('sha256').update(`id${n}`).digest('hex')
const keyOf = (n: number) => createHash('sha256').update(`key${n}`).digest().toString('base64url')

async function upload(store: ReturnType<typeof memoryStore>, n: number, nowMs: number, prefix = P) {
  const headers = new Headers({ 'X-Grit-Api': '1', 'X-Grit-Id': idOf(n), 'X-Grit-Key': keyOf(n), 'X-Grit-Device': 'phone' })
  const response = await handleBackup('upload', new Request('https://grit.test/api/backup/upload', { method: 'POST', headers, body: new Uint8Array([n]) }), store, nowMs, prefix)
  expect(response.status).toBe(200)
}

describe('runCleanup', () => {
  it('cleanup_deletesOnlyIdsOlderThan730Days', async () => {
    const store = memoryStore()
    const now = T0 + 1000 * DAY
    // Id 1: last upload 731 days ago, with three copies. Deleted.
    await upload(store, 1, now - 733 * DAY)
    await upload(store, 1, now - 732 * DAY)
    await upload(store, 1, now - 731 * DAY)
    // Id 2: an old copy, but its newest is 729 days old. Kept.
    await upload(store, 2, now - 800 * DAY)
    await upload(store, 2, now - 729 * DAY)
    // Id 3: exactly 730 days old. Kept (not more than 730 days).
    await upload(store, 3, now - 730 * DAY)
    // Id 4: uploaded today. Kept.
    await upload(store, 4, now)
    // Id 5: the same age as id 1, but under the preview prefix. Not this run's business.
    await upload(store, 5, now - 731 * DAY, 'preview/')

    const before = store.paths()
    expect(await runCleanup(store, now, P)).toEqual({ deletedIds: 1 })
    const after = store.paths()
    expect(after.some((p) => p.includes(idOf(1)))).toBe(false)
    expect(after).toEqual(before.filter((p) => !p.includes(idOf(1))))
    // The new-id counters under meta/ are not backup ids and stay.
    expect(after.filter((p) => p.startsWith(`${P}meta/`)).length).toBeGreaterThan(0)
    // A second run finds nothing more.
    expect(await runCleanup(store, now, P)).toEqual({ deletedIds: 0 })
  })

  it('deletes in batches of at most 100 paths', async () => {
    const inner = memoryStore()
    const batches: number[] = []
    const store = { ...inner, delete: async (paths: string[]) => { batches.push(paths.length); await inner.delete(paths) } }
    const now = T0 + 1000 * DAY
    // 30 expired ids with 10 copies each: 330 paths. The new-id cap is per day, so spread them over days.
    for (let n = 1; n <= 30; n++) for (let d = 0; d < 10; d++) await upload(inner, n, now - (800 + n * 20 + d) * DAY)
    expect(await runCleanup(store, now, P)).toEqual({ deletedIds: 30 })
    expect(batches.reduce((a, b) => a + b, 0)).toBe(330)
    expect(Math.max(...batches)).toBeLessThanOrEqual(100)
    expect(inner.paths().filter((p) => p.startsWith(`${P}b/`))).toEqual([])
  })
})
