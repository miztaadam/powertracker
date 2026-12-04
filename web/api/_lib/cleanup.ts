import { manifestPath } from './backupServer.js'
import type { BlobStore } from './store.js'

const RETENTION_MS = 730 * 24 * 60 * 60 * 1000
const DELETE_BATCH = 100

type Manifest = { copies?: { savedAt?: unknown }[] }

/**
 * The daily clean-up: deletes every backup id whose newest copy was saved more than 730 days ago. It reads one listing
 * of `<prefix>b/` and only the manifests in it. The new-id counters in `<prefix>meta/` are not backup ids and are left
 * alone. An id whose manifest cannot be read is skipped, never deleted.
 */
export async function runCleanup(store: BlobStore, nowMs: number, prefix: string): Promise<{ deletedIds: number }> {
  const root = `${prefix}b/`
  const paths = await store.list(root)
  const byId = new Map<string, string[]>()
  for (const path of paths) {
    const id = path.slice(root.length).split('/')[0]
    if (id == null || id === '') continue
    const group = byId.get(id)
    if (group == null) byId.set(id, [path])
    else group.push(path)
  }

  const expired: string[] = []
  let deletedIds = 0
  for (const [id, group] of byId) {
    const newest = await newestSavedAt(store, manifestPath(prefix, id))
    if (newest == null || nowMs - newest <= RETENTION_MS) continue
    expired.push(...group)
    deletedIds++
  }
  for (let i = 0; i < expired.length; i += DELETE_BATCH) await store.delete(expired.slice(i, i + DELETE_BATCH))
  return { deletedIds }
}

/** The newest copy's `savedAt`, or null when the manifest is missing, unreadable or names no copy. */
async function newestSavedAt(store: BlobStore, manifestPath: string): Promise<number | null> {
  try {
    const bytes = await store.getBytes(manifestPath)
    if (bytes == null) return null
    const manifest = JSON.parse(new TextDecoder().decode(bytes)) as Manifest
    const times = (manifest.copies ?? []).map((c) => c.savedAt).filter((t): t is number => typeof t === 'number')
    return times.length === 0 ? null : Math.max(...times)
  } catch {
    return null
  }
}
