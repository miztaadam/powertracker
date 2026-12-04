// @vitest-environment node
import { createHash } from 'node:crypto'
import { describe, expect, it } from 'vitest'
import { handleBackup } from './backupServer.js'
import { runCleanup } from './cleanup.js'
import { memoryStore } from './memoryStore.js'

const DAY = 24 * 60 * 60 * 1000
const T0 = Date.UTC(2026, 11, 4, 10, 0, 0)
const P = 'prod/'

const envelope = (n: number) => new Uint8Array([0x47, 0x52, 0x54, 0x31, ...new Array<number>(28).fill(0), n])
const text = (value: unknown) => new TextEncoder().encode(JSON.stringify(value))

const idOf = (n: number) => createHash('sha256').update(`id${n}`).digest('hex')
const keyOf = (n: number) => createHash('sha256').update(`key${n}`).digest().toString('base64url')

async function upload(store: ReturnType<typeof memoryStore>, n: number, nowMs: number, prefix = P) {
  const headers = new Headers({ 'X-Grit-Api': '1', 'X-Grit-Id': idOf(n), 'X-Grit-Key': keyOf(n), 'X-Grit-Device': 'phone' })
  const response = await handleBackup('upload', new Request('https://grit.test/api/backup/upload', { method: 'POST', headers, body: envelope(n) }), store, nowMs, prefix)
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
    // Only id 1 goes from b/; the old new-id counters in meta/ go too, and today's stays.
    expect(after).toEqual(before.filter((p) => !p.includes(idOf(1)) && !(p.startsWith(`${P}meta/`) && !p.endsWith('2029-08-30.json'))))
    expect(after.filter((p) => p.startsWith(`${P}meta/`))).toEqual([`${P}meta/new-ids-2029-08-30.json`])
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
    // 330 backup paths, plus the 30 old new-id counters.
    expect(batches.reduce((a, b) => a + b, 0)).toBe(360)
    expect(Math.max(...batches)).toBeLessThanOrEqual(100)
    expect(inner.paths().filter((p) => p.startsWith(`${P}b/`))).toEqual([])
  })

  it('cleanup_deletesOldNewIdCounters_keepsRecent', async () => {
    const store = memoryStore()
    const now = Date.UTC(2026, 11, 4, 0, 30) // just after midnight UTC
    for (const day of ['2026-11-01', '2026-12-01', '2026-12-02', '2026-12-03', '2026-12-04']) {
      await store.putBytes(`${P}meta/new-ids-${day}.json`, text({ count: 3 }))
    }
    await store.putBytes(`preview/meta/new-ids-2026-11-01.json`, text({ count: 1 }))
    await store.putBytes(`${P}meta/other.json`, text({}))
    expect(await runCleanup(store, now, P)).toEqual({ deletedIds: 0 })
    expect(store.paths()).toEqual([
      'preview/meta/new-ids-2026-11-01.json',
      `${P}meta/new-ids-2026-12-02.json`,
      `${P}meta/new-ids-2026-12-03.json`,
      `${P}meta/new-ids-2026-12-04.json`,
      `${P}meta/other.json`,
    ])
  })

  it('cleanup_deletesOrphanIdsWithoutManifest_onlyWhenOld', async () => {
    const store = memoryStore()
    const now = Date.UTC(2026, 11, 4, 12)
    const dir = (n: number) => `${P}b/${idOf(n)}/`
    const bin = new Uint8Array([1])
    // 1: no manifest, copies 3 and 5 days old. Deleted.
    await store.putBytes(`${dir(1)}2026-12-01.bin`, bin)
    await store.putBytes(`${dir(1)}2026-11-29.bin`, bin)
    // 2: no manifest, one old copy and one from yesterday (an upload may be under way). Kept.
    await store.putBytes(`${dir(2)}2026-11-01.bin`, bin)
    await store.putBytes(`${dir(2)}2026-12-03.bin`, bin)
    // 3: no manifest, a copy exactly 2 days before today. Kept.
    await store.putBytes(`${dir(3)}2026-12-02.bin`, bin)
    // 4: unreadable manifest, old copy. Deleted.
    await store.putBytes(`${dir(4)}manifest.json`, new TextEncoder().encode('{not json'))
    await store.putBytes(`${dir(4)}2026-10-01.bin`, bin)
    // 5: a manifest without keyHash counts as unreadable; old copy. Deleted.
    await store.putBytes(`${dir(5)}manifest.json`, text({ v: 1, device: 'x', copies: [{ day: '2026-10-01', savedAt: now - 64 * DAY, size: 1 }], uploads: [] }))
    await store.putBytes(`${dir(5)}2026-10-01.bin`, bin)
    // 6: unreadable manifest and no copies at all. Deleted.
    await store.putBytes(`${dir(6)}manifest.json`, new TextEncoder().encode(''))
    // 7: no manifest, a stray file and no copies. Deleted.
    await store.putBytes(`${dir(7)}stray.tmp`, bin)
    // 8: a readable manifest, copies 100 days old (under 730): never deleted, though its .bin files are old.
    await upload(store, 8, now - 100 * DAY)
    // 9: a readable manifest with no copies listed: kept.
    await store.putBytes(`${dir(9)}manifest.json`, text({ v: 1, keyHash: 'a'.repeat(64), device: 'x', copies: [], uploads: [] }))
    await store.putBytes(`${dir(9)}2026-01-01.bin`, bin)

    expect(await runCleanup(store, now, P)).toEqual({ deletedIds: 5 })
    const ids = new Set(store.paths().filter((p) => p.startsWith(`${P}b/`)).map((p) => p.split('/')[2]))
    expect(ids).toEqual(new Set([idOf(2), idOf(3), idOf(8), idOf(9)]))
    expect(store.paths().filter((p) => p.startsWith(dir(2)))).toHaveLength(2)
  })

  it('cleanup_skipsAnIdWhoseManifestReadFails', async () => {
    const inner = memoryStore()
    const now = Date.UTC(2026, 11, 4, 12)
    await upload(inner, 1, now - 10 * DAY)
    const store = { ...inner, getBytes: async () => { throw new Error('store unavailable') } }
    expect(await runCleanup(store, now, P)).toEqual({ deletedIds: 0 })
    expect(inner.paths().some((p) => p.includes(idOf(1)))).toBe(true)
  })
})
