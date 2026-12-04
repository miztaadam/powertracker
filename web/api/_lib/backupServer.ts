import { createHash, timingSafeEqual } from 'node:crypto'
import type { BlobStore } from './store.js'

/**
 * The cloud backup server (`POST /api/backup/<op>`). It keeps opaque encrypted bytes: it never sees the recovery code
 * or the log. The id and write key come only from headers, never from the URL. Nothing here logs an id, a key or a
 * body. The API is in docs/exec-plans/2026-12-04-cloud-backup.md, "Server API".
 */
export type BackupOp = 'upload' | 'list' | 'download' | 'takeover' | 'delete'

const MAX_BODY_BYTES = 2 * 1024 * 1024
/** `GRT1`, a 12-byte nonce and a 16-byte tag: the smallest envelope. */
const MIN_ENVELOPE_BYTES = 4 + 12 + 16
const ENVELOPE_MAGIC = [0x47, 0x52, 0x54, 0x31] // ASCII GRT1
const MAX_UPLOADS_PER_HOUR = 12
const MAX_COPIES = 10
const MAX_NEW_IDS_PER_DAY = 50
const HOUR_MS = 60 * 60 * 1000

type Copy = { day: string; savedAt: number; size: number }
export type Manifest = { v: 1; keyHash: string; device: string; copies: Copy[]; uploads: number[] }

const ID_PATTERN = /^[0-9a-f]{64}$/
const KEY_PATTERN = /^[A-Za-z0-9_-]{43}$/
const DEVICE_PATTERN = /^[A-Za-z0-9-]{1,64}$/
const DAY_PATTERN = /^\d{4}-\d{2}-\d{2}$/

function answer(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' },
  })
}

const error = (status: number, code: string) => answer(status, { error: code })
/** Unknown id and wrong key: one answer, so a caller cannot tell them apart. */
const notFound = () => error(404, 'NOT_FOUND')

/** The UTC day of `nowMs`, as `YYYY-MM-DD`. */
export function utcDay(nowMs: number): string {
  return new Date(nowMs).toISOString().slice(0, 10)
}

const backupDir = (prefix: string, id: string) => `${prefix}b/${id}/`
export const manifestPath = (prefix: string, id: string) => `${backupDir(prefix, id)}manifest.json`
const copyPath = (prefix: string, id: string, day: string) => `${backupDir(prefix, id)}${day}.bin`
const newIdsPath = (prefix: string, day: string) => `${prefix}meta/new-ids-${day}.json`

const sha256Hex = (text: string) => createHash('sha256').update(text, 'utf8').digest('hex')

/** A write key is base64url without padding of exactly 32 bytes, in its one canonical spelling. */
function isWriteKey(key: string): boolean {
  if (!KEY_PATTERN.test(key)) return false
  const decoded = Buffer.from(key, 'base64url')
  return decoded.length === 32 && decoded.toString('base64url') === key
}

function sameKeyHash(storedHex: string, givenHex: string): boolean {
  const stored = Buffer.from(storedHex, 'utf8')
  const given = Buffer.from(givenHex, 'utf8')
  return stored.length === given.length && timingSafeEqual(stored, given)
}

function looksLikeEnvelope(body: Uint8Array): boolean {
  return body.byteLength >= MIN_ENVELOPE_BYTES && ENVELOPE_MAGIC.every((b, i) => body[i] === b)
}

/** The manifest in `bytes`, or null when it is not JSON of the expected shape. */
export function parseManifest(bytes: Uint8Array): Manifest | null {
  try {
    const m = JSON.parse(new TextDecoder().decode(bytes)) as Partial<Manifest> | null
    if (m == null || typeof m !== 'object') return null
    if (typeof m.keyHash !== 'string' || typeof m.device !== 'string' || !Array.isArray(m.copies) || !Array.isArray(m.uploads)) return null
    return m as Manifest
  } catch {
    return null
  }
}

const encode = (value: unknown) => new TextEncoder().encode(JSON.stringify(value))

/** The day's count of new ids in `bytes`; a counter that cannot be read counts as 0, so it never blocks new backups. */
function countOf(bytes: Uint8Array | null): number {
  if (bytes == null) return 0
  try {
    const count = (JSON.parse(new TextDecoder().decode(bytes)) as { count?: unknown } | null)?.count
    return typeof count === 'number' && Number.isSafeInteger(count) && count >= 0 ? count : 0
  } catch {
    return 0
  }
}

/** The body's bytes, or null when it is over the limit. Counts what is read, whatever Content-Length claims. */
async function readBody(request: Request): Promise<Uint8Array | null> {
  const claimed = Number(request.headers.get('Content-Length'))
  if (Number.isFinite(claimed) && claimed > MAX_BODY_BYTES) return null
  if (request.body == null) return new Uint8Array(0)
  const reader = request.body.getReader()
  const chunks: Uint8Array[] = []
  let total = 0
  for (;;) {
    const { done, value } = await reader.read()
    if (done) break
    total += value.byteLength
    if (total > MAX_BODY_BYTES) {
      await reader.cancel().catch(() => undefined)
      return null
    }
    chunks.push(value)
  }
  const body = new Uint8Array(total)
  let offset = 0
  for (const chunk of chunks) {
    body.set(chunk, offset)
    offset += chunk.byteLength
  }
  return body
}

export async function handleBackup(op: BackupOp, request: Request, store: BlobStore, nowMs: number, prefix: string): Promise<Response> {
  try {
    return await handle(op, request, store, nowMs, prefix)
  } catch (e) {
    // A storage error's message can name a path, which holds the id: log only its kind.
    console.error(`backup ${op} failed: ${e instanceof Error ? e.name : 'unknown error'}`)
    return error(500, 'SERVER_ERROR')
  }
}

async function handle(op: BackupOp, request: Request, store: BlobStore, nowMs: number, prefix: string): Promise<Response> {
  const headers = request.headers
  if (headers.get('X-Grit-Api') !== '1') return error(426, 'UPDATE_GRIT')

  const id = headers.get('X-Grit-Id') ?? ''
  const key = headers.get('X-Grit-Key') ?? ''
  const device = headers.get('X-Grit-Device')
  const copyDay = headers.get('X-Grit-Copy')
  const needsDevice = op === 'upload' || op === 'takeover' || op === 'delete'
  if (
    !ID_PATTERN.test(id) ||
    !isWriteKey(key) ||
    (needsDevice && (device == null || !DEVICE_PATTERN.test(device))) ||
    (op === 'download' && copyDay != null && !DAY_PATTERN.test(copyDay))
  ) {
    return error(400, 'BAD_REQUEST')
  }

  let body: Uint8Array | null = null
  if (op === 'upload') {
    body = await readBody(request)
    if (body == null) return error(413, 'TOO_LARGE')
    if (!looksLikeEnvelope(body)) return error(400, 'BAD_REQUEST')
  }

  // Upload and takeover write the manifest only if it is still the version they read: one that changed in between (a
  // takeover racing an upload, say) is read again and the operation redone once, so neither undoes the other.
  const keyHash = sha256Hex(key)
  for (let attempt = 0; attempt < 2; attempt++) {
    const result = await apply(op, store, prefix, { id, keyHash, device, copyDay, body }, nowMs)
    if (result !== RACED) return result
  }
  console.error(`backup ${op} failed: the manifest kept changing`)
  return error(500, 'SERVER_ERROR')
}

/** A conditional manifest write was refused: the manifest changed after it was read. */
const RACED = Symbol('raced')
type Raced = typeof RACED

type Asked = { id: string; keyHash: string; device: string | null; copyDay: string | null; body: Uint8Array | null }

async function apply(op: BackupOp, store: BlobStore, prefix: string, asked: Asked, nowMs: number): Promise<Response | Raced> {
  const { id, keyHash, device, copyDay, body } = asked
  const path = manifestPath(prefix, id)
  const tagged = op === 'upload' || op === 'takeover'
  const read = tagged ? await store.getTagged(path) : await store.getBytes(path).then((bytes) => (bytes == null ? null : { bytes, etag: null }))

  if (read == null) {
    if (op !== 'upload' || body == null || device == null) return notFound()
    return createBackup(store, prefix, id, keyHash, device, body, nowMs)
  }

  // A manifest that cannot be read answers as an unknown id, and an upload does not recreate over it: it stays for
  // the clean-up.
  const manifest = parseManifest(read.bytes)
  if (manifest == null) return notFound()
  if (!sameKeyHash(manifest.keyHash, keyHash)) return notFound()

  switch (op) {
    case 'upload':
      if (body == null || device == null) return error(400, 'BAD_REQUEST')
      return uploadCopy(store, prefix, id, manifest, read.etag, device, body, nowMs)
    case 'list':
      return answer(200, { copies: manifest.copies })
    case 'download': {
      const copy = copyDay == null ? manifest.copies[0] : manifest.copies.find((c) => c.day === copyDay)
      if (copy == null) return notFound()
      const bytes = await store.getBytes(copyPath(prefix, id, copy.day))
      if (bytes == null) return notFound()
      return new Response(bytes as Uint8Array<ArrayBuffer>, {
        status: 200,
        headers: { 'Content-Type': 'application/octet-stream', 'Cache-Control': 'no-store' },
      })
    }
    case 'takeover':
      if (device == null) return error(400, 'BAD_REQUEST')
      if (!(await store.putBytes(path, encode({ ...manifest, device } satisfies Manifest), read.etag))) return RACED
      return answer(200, {})
    case 'delete': {
      // Only the phone that uploads under the code deletes it: a phone it was taken from would wipe the live backup.
      if (manifest.device !== device) return error(409, 'TAKEN_OVER')
      const paths = await store.list(backupDir(prefix, id))
      for (let i = 0; i < paths.length; i += 100) await store.delete(paths.slice(i, i + 100))
      return answer(200, {})
    }
  }
}

/** An upload to an unknown id makes it, within the day's cap on new ids. */
async function createBackup(store: BlobStore, prefix: string, id: string, keyHash: string, device: string, body: Uint8Array, nowMs: number) {
  const counterPath = newIdsPath(prefix, utcDay(nowMs))
  const count = countOf(await store.getBytes(counterPath))
  if (count >= MAX_NEW_IDS_PER_DAY) return error(429, 'RATE_LIMITED')
  const manifest: Manifest = { v: 1, keyHash, device, copies: [], uploads: [] }
  const response = await uploadCopy(store, prefix, id, manifest, null, device, body, nowMs)
  await store.putBytes(counterPath, encode({ count: count + 1 }))
  return response
}

/** `etag`: the tag `manifest` was read with, for the conditional write; null writes it whatever is there. */
async function uploadCopy(
  store: BlobStore,
  prefix: string,
  id: string,
  manifest: Manifest,
  etag: string | null,
  device: string,
  body: Uint8Array,
  nowMs: number,
): Promise<Response | Raced> {
  if (manifest.device !== device) return error(409, 'TAKEN_OVER')
  const uploads = manifest.uploads.filter((t) => t > nowMs - HOUR_MS && t <= nowMs)
  if (uploads.length >= MAX_UPLOADS_PER_HOUR) return error(429, 'RATE_LIMITED')

  const day = utcDay(nowMs)
  const copies = [{ day, savedAt: nowMs, size: body.byteLength }, ...manifest.copies.filter((c) => c.day !== day)].sort((a, b) =>
    a.day < b.day ? 1 : a.day > b.day ? -1 : 0,
  )
  const kept = copies.slice(0, MAX_COPIES)
  const dropped = copies.slice(MAX_COPIES)

  // The copy first, then the manifest that names it, so a manifest never points at a copy that was not written.
  await store.putBytes(copyPath(prefix, id, day), body)
  const next = encode({ ...manifest, copies: kept, uploads: [...uploads, nowMs] } satisfies Manifest)
  if (!(await store.putBytes(manifestPath(prefix, id), next, etag))) return RACED
  if (dropped.length > 0) await store.delete(dropped.map((c) => copyPath(prefix, id, c.day)))
  return answer(200, { savedAt: nowMs })
}
