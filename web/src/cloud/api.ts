import type { CloudKeys } from './crypto'

/*
 * The cloud backup's requests: the only web file allowed to call `fetch` besides local sound loading. It calls only
 * this site's own `/api/backup/<op>` (the CSP allows nothing else). The backup id and write key go in headers, never
 * in the URL. The server and its answers are in docs/exec-plans/2026-12-04-cloud-backup.md, "Server API".
 */

export type CloudError = 'NOT_FOUND' | 'TAKEN_OVER' | 'UPDATE_GRIT' | 'TOO_LARGE' | 'RATE_LIMITED' | 'UNREACHABLE'
export type CloudResult<T> = { ok: true; value: T } | { ok: false; error: CloudError }
export type CopyInfo = { day: string; savedAt: number; size: number }

const TIMEOUT_MS = 20_000
const API_VERSION = '1'
/** Browsers refuse a `keepalive` request whose body is over about 64 KB: under this, an upload may ask for it. */
const KEEPALIVE_MAX_BYTES = 60_000

const STATUS_ERRORS: Record<number, CloudError> = {
  404: 'NOT_FOUND',
  409: 'TAKEN_OVER',
  426: 'UPDATE_GRIT',
  413: 'TOO_LARGE',
  429: 'RATE_LIMITED',
}

const fail = <T>(error: CloudError): CloudResult<T> => ({ ok: false, error })
const UNREACHABLE = { ok: false, error: 'UNREACHABLE' } as const

type Op = 'upload' | 'list' | 'download' | 'takeover' | 'delete'

/**
 * Sends one request and reads its answer within the timeout. `read` turns a 200's response into the value, or null
 * when it is not the expected answer. Any other status maps by the status, except that a 404 or a 409 counts only when
 * it is the API's own answer (`{"error":"NOT_FOUND"}`, `{"error":"TAKEN_OVER"}`): the apps act on those (a backup made
 * again, a new code), and a host or proxy that answers 404 or 409 of its own must not set that off.
 */
async function request<T>(
  op: Op,
  keys: CloudKeys,
  extra: Record<string, string>,
  body: Uint8Array<ArrayBuffer> | undefined,
  read: (response: Response) => Promise<T | null>,
  keepalive = false,
): Promise<CloudResult<T>> {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS)
  try {
    const response = await fetch(`/api/backup/${op}`, {
      method: 'POST',
      headers: { 'X-Grit-Api': API_VERSION, 'X-Grit-Id': keys.backupId, 'X-Grit-Key': keys.writeKey, ...extra },
      body,
      signal: controller.signal,
      ...(keepalive ? { keepalive: true } : {}),
    })
    if (response.status !== 200) return fail(await errorOf(response))
    const value = await read(response)
    return value == null ? UNREACHABLE : { ok: true, value }
  } catch {
    return UNREACHABLE
  } finally {
    clearTimeout(timer)
  }
}

const contentType = (response: Response) => (response.headers.get('Content-Type') ?? '').toLowerCase()

/** The JSON body, or null when the answer is not JSON (an HTML page from a Wi-Fi sign-in screen or a proxy, say). */
async function jsonOf(response: Response): Promise<unknown> {
  if (!contentType(response).startsWith('application/json')) return null
  try {
    return JSON.parse(await response.text()) as unknown
  } catch {
    return null
  }
}

const isObject = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)

/** The error a status other than 200 means; see `request`. */
async function errorOf(response: Response): Promise<CloudError> {
  const error = STATUS_ERRORS[response.status] ?? 'UNREACHABLE'
  if (error !== 'NOT_FOUND' && error !== 'TAKEN_OVER') return error
  const json = await jsonOf(response)
  return isObject(json) && json.error === error ? error : 'UNREACHABLE'
}
const isCount = (v: unknown): v is number => typeof v === 'number' && Number.isSafeInteger(v) && v >= 0
const DAY_PATTERN = /^\d{4}-\d{2}-\d{2}$/

function copyOf(v: unknown): CopyInfo | null {
  if (!isObject(v) || typeof v.day !== 'string' || !DAY_PATTERN.test(v.day) || !isCount(v.savedAt) || !isCount(v.size)) return null
  return { day: v.day, savedAt: v.savedAt, size: v.size }
}

/** A `{}` answer (takeover, delete). */
const emptyAnswer = async (response: Response): Promise<true | null> => (isObject(await jsonOf(response)) ? true : null)

/**
 * `keepalive`: the page is being hidden, so the request may have to outlive it. It is asked for only when the body is
 * under 60,000 bytes; a bigger one goes as an ordinary request, which the browser may cut off with the page.
 */
export async function uploadCopy(
  keys: CloudKeys,
  deviceId: string,
  envelope: Uint8Array,
  opts: { keepalive?: boolean } = {},
): Promise<CloudResult<{ savedAt: number }>> {
  const body = Uint8Array.from(envelope)
  const keepalive = opts.keepalive === true && body.byteLength < KEEPALIVE_MAX_BYTES
  return request(
    'upload',
    keys,
    { 'X-Grit-Device': deviceId, 'Content-Type': 'application/octet-stream' },
    body,
    async (response) => {
      const json = await jsonOf(response)
      return isObject(json) && isCount(json.savedAt) ? { savedAt: json.savedAt } : null
    },
    keepalive,
  )
}

/** The copies, newest first. */
export async function listCopies(keys: CloudKeys): Promise<CloudResult<CopyInfo[]>> {
  return request('list', keys, {}, undefined, async (response) => {
    const json = await jsonOf(response)
    if (!isObject(json) || !Array.isArray(json.copies)) return null
    const copies = json.copies.map(copyOf)
    return copies.every((c): c is CopyInfo => c != null) ? copies : null
  })
}

/** The envelope of the copy saved on `day`, or of the newest copy when `day` is null. */
export async function downloadCopy(keys: CloudKeys, day: string | null): Promise<CloudResult<Uint8Array>> {
  return request('download', keys, day == null ? {} : { 'X-Grit-Copy': day }, undefined, async (response) => {
    const type = contentType(response)
    if (type.startsWith('text/html') || type.startsWith('application/json')) return null
    return new Uint8Array(await response.arrayBuffer())
  })
}

/** Makes this device the one that uploads under these keys. */
export async function takeOver(keys: CloudKeys, deviceId: string): Promise<CloudResult<void>> {
  const result = await request('takeover', keys, { 'X-Grit-Device': deviceId }, undefined, emptyAnswer)
  return result.ok ? { ok: true, value: undefined } : result
}

/**
 * Deletes the backup and every copy from the server. Only the device that uploads under these keys may: from any other
 * the answer is TAKEN_OVER, and nothing is deleted.
 */
export async function deleteAll(keys: CloudKeys, deviceId: string): Promise<CloudResult<void>> {
  const result = await request('delete', keys, { 'X-Grit-Device': deviceId }, undefined, emptyAnswer)
  return result.ok ? { ok: true, value: undefined } : result
}
