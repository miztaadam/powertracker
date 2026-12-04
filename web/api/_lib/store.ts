import { BlobNotFoundError, BlobPreconditionFailedError, del, get, head, list, put } from '@vercel/blob'

/**
 * Where the backup functions keep their bytes. Only this file knows about Vercel Blob, so the server logic
 * (`backupServer.ts`, `cleanup.ts`) also runs in tests and e2e route handlers against `memoryStore()`.
 */
export type BlobStore = {
  /** The bytes at `path`, or null when nothing is stored there. */
  getBytes(path: string): Promise<Uint8Array | null>
  /**
   * The bytes at `path` with a tag of the version read (null when the store gave none), or null when nothing is
   * stored there. The tag is for `putBytes`'s `ifMatch`.
   */
  getTagged(path: string): Promise<{ bytes: Uint8Array; etag: string | null } | null>
  /**
   * Stores `bytes` at `path`, replacing what was there. With `ifMatch`, only if what is there is still the version of
   * that tag: false, and nothing written, when it is not.
   */
  putBytes(path: string, bytes: Uint8Array, ifMatch?: string | null): Promise<boolean>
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
  async function getBytes(path: string): Promise<Uint8Array | null> {
    const result = await get(path, { access: 'private', useCache: false })
    if (result == null || result.statusCode !== 200) return null
    return new Uint8Array(await new Response(result.stream).arrayBuffer())
  }
  return {
    getBytes,
    async getTagged(path) {
      // The tag first (`head`'s etag is the one documented for `ifMatch`), then the bytes: a write in between leaves the
      // tag stale, so the conditional write is refused and redone, never made over bytes it did not read.
      let etag: string
      try {
        etag = (await head(path)).etag
      } catch (e) {
        if (e instanceof BlobNotFoundError) return null
        throw e
      }
      const bytes = await getBytes(path)
      return bytes == null ? null : { bytes, etag: etag === '' ? null : etag }
    },
    async putBytes(path, bytes, ifMatch) {
      try {
        await put(path, Buffer.from(bytes), {
          access: 'private',
          allowOverwrite: true,
          addRandomSuffix: false,
          contentType: 'application/octet-stream',
          ...(ifMatch != null ? { ifMatch } : {}),
        })
        return true
      } catch (e) {
        if (ifMatch != null && e instanceof BlobPreconditionFailedError) return false
        throw e
      }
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
