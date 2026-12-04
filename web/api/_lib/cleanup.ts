import { manifestPath, parseManifest, utcDay } from './backupServer.js'
import type { BlobStore } from './store.js'

const DAY_MS = 24 * 60 * 60 * 1000
const RETENTION_MS = 730 * DAY_MS
/** Orphan copies and new-id counters are kept this many days before today, so an upload under way is never cut. */
const GRACE_DAYS = 2
const DELETE_BATCH = 100

const COPY_DAY = /\/(\d{4}-\d{2}-\d{2})\.bin$/
const COUNTER_DAY = /\/new-ids-(\d{4}-\d{2}-\d{2})\.json$/

/**
 * The daily clean-up, all under `prefix`:
 * - deletes every backup id whose newest copy was saved more than 730 days ago (it reads only the manifests);
 * - deletes an id whose manifest is missing or unreadable once every copy under it is more than 2 days old;
 * - deletes the new-id counters in `meta/` for days more than 2 days before today.
 * An id whose manifest is readable and under 730 days old is never deleted. An id whose manifest the store fails to
 * return is skipped this time. Deletes go in batches of 100.
 */
export async function runCleanup(store: BlobStore, nowMs: number, prefix: string): Promise<{ deletedIds: number }> {
  const oldestKeptDay = utcDay(nowMs - GRACE_DAYS * DAY_MS)
  const doomed: string[] = []

  const root = `${prefix}b/`
  const byId = new Map<string, string[]>()
  for (const path of await store.list(root)) {
    const id = path.slice(root.length).split('/')[0]
    if (id == null || id === '') continue
    const group = byId.get(id)
    if (group == null) byId.set(id, [path])
    else group.push(path)
  }

  let deletedIds = 0
  for (const [id, group] of byId) {
    let stored: Uint8Array | null
    try {
      stored = await store.getBytes(manifestPath(prefix, id))
    } catch {
      continue
    }
    const manifest = stored == null ? null : parseManifest(stored)
    let expired: boolean
    if (manifest != null) {
      const times = manifest.copies.map((c) => c.savedAt).filter((t) => typeof t === 'number')
      expired = times.length > 0 && nowMs - Math.max(...times) > RETENTION_MS
    } else {
      // An orphan: wait until every copy is past the grace days (an upload writes its copy before its manifest).
      expired = group.every((path) => {
        const day = COPY_DAY.exec(path)?.[1]
        return day == null || day < oldestKeptDay
      })
    }
    if (!expired) continue
    doomed.push(...group)
    deletedIds++
  }

  for (const path of await store.list(`${prefix}meta/`)) {
    const day = COUNTER_DAY.exec(path)?.[1]
    if (day != null && day < oldestKeptDay) doomed.push(path)
  }

  for (let i = 0; i < doomed.length; i += DELETE_BATCH) await store.delete(doomed.slice(i, i + DELETE_BATCH))
  return { deletedIds }
}
