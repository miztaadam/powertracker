import { del, get, list, put } from '@vercel/blob'

/**
 * Where the backup functions keep their bytes. Only this file knows about Vercel Blob, so the server logic
 * (`backupServer.ts`, `cleanup.ts`) also runs in tests and e2e route handlers against `memoryStore()`.
 */
export type BlobStore = {
  /** The bytes at `path`, or null when nothing is stored there. */
  getBytes(path: string): Promise<Uint8Array | null>
  /** Stores `bytes` at `path`, replacing what was there. */
  putBytes(path: string, bytes: Uint8Array): Promise<void>
  delete(paths: string[]): Promise<void>
  /** Every stored path that starts with `prefix`. */
  list(prefix: string): Promise<string[]>
}

/** The storage prefix: production and preview deployments share one Blob store but never each other's backups. */
export function prefix(): string {
  return process.env.VERCEL_ENV === 'production' ? 'prod/' : 'preview/'
}

/** The private Vercel Blob store (its token is `BLOB_READ_WRITE_TOKEN` in the project's environment). */
export function vercelBlobStore(): BlobStore {
  return {
    async getBytes(path) {
      const result = await get(path, { access: 'private', useCache: false })
      if (result == null || result.statusCode !== 200) return null
      return new Uint8Array(await new Response(result.stream).arrayBuffer())
    },
    async putBytes(path, bytes) {
      await put(path, Buffer.from(bytes), {
        access: 'private',
        allowOverwrite: true,
        addRandomSuffix: false,
        contentType: 'application/octet-stream',
      })
    },
    async delete(paths) {
      if (paths.length > 0) await del(paths)
    },
    async list(pathPrefix) {
      const paths: string[] = []
      let cursor: string | undefined
      do {
        const page = await list({ prefix: pathPrefix, cursor, limit: 1000 })
        for (const blob of page.blobs) paths.push(blob.pathname)
        cursor = page.hasMore ? page.cursor : undefined
      } while (cursor != null)
      return paths
    },
  }
}
