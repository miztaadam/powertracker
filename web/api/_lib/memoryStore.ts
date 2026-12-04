import type { BlobStore } from './store.js'

/** A BlobStore held in memory, for tests (unit tests here, and the e2e route handlers). `paths()` lists every stored path. */
export function memoryStore(): BlobStore & { paths(): string[] } {
  const blobs = new Map<string, Uint8Array>()
  return {
    async getBytes(path) {
      const bytes = blobs.get(path)
      return bytes == null ? null : bytes.slice()
    },
    async putBytes(path, bytes) {
      blobs.set(path, bytes.slice())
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
