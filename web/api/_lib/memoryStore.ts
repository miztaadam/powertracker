import type { BlobStore } from './store.js'

/**
 * A BlobStore held in memory, for tests (unit tests here, and the e2e route handlers). `paths()` lists every stored
 * path. Each write gives its path a new tag, and a write with `ifMatch` is refused when the tag has moved on, as Vercel
 * Blob's conditional `put` is.
 */
export function memoryStore(): BlobStore & { paths(): string[] } {
  const blobs = new Map<string, { bytes: Uint8Array; etag: string }>()
  let writes = 0
  return {
    async getBytes(path) {
      const blob = blobs.get(path)
      return blob == null ? null : blob.bytes.slice()
    },
    async getTagged(path) {
      const blob = blobs.get(path)
      return blob == null ? null : { bytes: blob.bytes.slice(), etag: blob.etag }
    },
    async putBytes(path, bytes, ifMatch) {
      if (ifMatch != null && blobs.get(path)?.etag !== ifMatch) return false
      blobs.set(path, { bytes: bytes.slice(), etag: `"${++writes}"` })
      return true
    },
    async delete(paths) {
      for (const path of paths) blobs.delete(path)
    },
    async list(prefix) {
      return [...blobs.keys()].filter((path) => path.startsWith(prefix)).sort()
    },
    paths() {
      return [...blobs.keys()].sort()
    },
  }
}
