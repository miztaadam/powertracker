// @vitest-environment node
import { createHash } from 'node:crypto'
import { describe, expect, it, vi } from 'vitest'
import { handleBackup, type BackupOp } from './backupServer.js'
import { memoryStore } from './memoryStore.js'

const DAY = 24 * 60 * 60 * 1000
const HOUR = 60 * 60 * 1000
const T0 = Date.UTC(2026, 11, 4, 10, 0, 0)
const P = 'prod/'

const idOf = (n: number) => createHash('sha256').update(`id${n}`).digest('hex')
const keyOf = (n: number) => createHash('sha256').update(`key${n}`).digest().toString('base64url')
const ID = idOf(1)
const KEY = keyOf(1)
const PHONE = 'phone-a'
const OTHER = 'phone-b'

type Headers = Record<string, string | undefined>

function request(headers: Headers, body?: Uint8Array<ArrayBuffer>, url = 'https://grit.test/api/backup/x'): Request {
  const h = new Headers()
  for (const [name, value] of Object.entries(headers)) if (value !== undefined) h.set(name, value)
  return new Request(url, { method: 'POST', headers: h, body: body ?? null })
}

function headers(extra: Headers = {}): Headers {
  return { 'X-Grit-Api': '1', 'X-Grit-Id': ID, 'X-Grit-Key': KEY, ...extra }
}

const GRT1 = [0x47, 0x52, 0x54, 0x31]
/** A real-looking envelope: `GRT1`, a 12-byte nonce and a 16-byte tag (zeros here), then `values` as the ciphertext. */
const envelope = (...values: number[]) => new Uint8Array([...GRT1, ...new Array<number>(28).fill(0), ...values])
/** An envelope of exactly `size` bytes. */
function envelopeOfSize(size: number): Uint8Array<ArrayBuffer> {
  const body = new Uint8Array(size)
  body.set(GRT1)
  return body
}

async function call(store: ReturnType<typeof memoryStore>, op: BackupOp, h: Headers, nowMs: number, body?: Uint8Array<ArrayBuffer>, prefix = P) {
  const response = await handleBackup(op, request(h, body), store, nowMs, prefix)
  return response
}

async function upload(store: ReturnType<typeof memoryStore>, nowMs: number, body = envelope(1, 2, 3), extra: Headers = {}, prefix = P) {
  return call(store, 'upload', headers({ 'X-Grit-Device': PHONE, ...extra }), nowMs, body, prefix)
}

async function json(response: Response): Promise<unknown> {
  return JSON.parse(await response.text())
}

async function listCopies(store: ReturnType<typeof memoryStore>, nowMs: number, extra: Headers = {}, prefix = P) {
  const response = await call(store, 'list', headers(extra), nowMs, undefined, prefix)
  return { status: response.status, body: (await json(response)) as { copies: { day: string; savedAt: number; size: number }[] } }
}

describe('handleBackup', () => {
  it('upload_newId_creates_andListShowsIt', async () => {
    const store = memoryStore()
    const response = await upload(store, T0, envelope(9, 8, 7, 6))
    expect(response.status).toBe(200)
    expect(response.headers.get('Content-Type')).toContain('application/json')
    expect(await json(response)).toEqual({ savedAt: T0 })
    const listed = await listCopies(store, T0)
    expect(listed.status).toBe(200)
    expect(listed.body).toEqual({ copies: [{ day: '2026-12-04', savedAt: T0, size: 36 }] })
    expect(store.paths()).toEqual([`${P}b/${ID}/2026-12-04.bin`, `${P}b/${ID}/manifest.json`, `${P}meta/new-ids-2026-12-04.json`])
  })

  it('upload_sameDay_replacesThatDaysCopy', async () => {
    const store = memoryStore()
    await upload(store, T0, envelope(1))
    const later = T0 + 3 * HOUR
    expect((await upload(store, later, envelope(2, 2))).status).toBe(200)
    expect((await listCopies(store, later)).body.copies).toEqual([{ day: '2026-12-04', savedAt: later, size: 34 }])
    const download = await call(store, 'download', headers(), later)
    expect(new Uint8Array(await download.arrayBuffer())).toEqual(envelope(2, 2))
  })

  it('upload_11Days_keepsNewest10', async () => {
    const store = memoryStore()
    for (let d = 0; d < 11; d++) expect((await upload(store, T0 + d * DAY, envelope(d))).status).toBe(200)
    const copies = (await listCopies(store, T0 + 10 * DAY)).body.copies
    expect(copies).toHaveLength(10)
    expect(copies[0]).toEqual({ day: '2026-12-14', savedAt: T0 + 10 * DAY, size: 33 })
    expect(copies[9]?.day).toBe('2026-12-05')
    expect(copies.map((c) => c.savedAt)).toEqual([...copies.map((c) => c.savedAt)].sort((a, b) => b - a))
    expect(store.paths()).not.toContain(`${P}b/${ID}/2026-12-04.bin`)
    expect(store.paths().filter((p) => p.endsWith('.bin'))).toHaveLength(10)
  })

  it('upload_wrongKey_404', async () => {
    const store = memoryStore()
    await upload(store, T0)
    const wrong = await upload(store, T0 + 1, envelope(5), { 'X-Grit-Key': keyOf(2) })
    const unknown = await call(store, 'list', headers({ 'X-Grit-Id': idOf(2) }), T0)
    expect(wrong.status).toBe(404)
    expect(unknown.status).toBe(404)
    const wrongText = await wrong.text()
    expect(wrongText).toBe('{"error":"NOT_FOUND"}')
    expect(await unknown.text()).toBe(wrongText)
    expect([...wrong.headers.entries()]).toEqual([...unknown.headers.entries()])
    // The stored copy is untouched.
    const download = await call(store, 'download', headers(), T0)
    expect(new Uint8Array(await download.arrayBuffer())).toEqual(envelope(1, 2, 3))
    // A wrong key on every other operation is the same 404.
    for (const op of ['list', 'download', 'takeover', 'delete'] as const) {
      const response = await call(store, op, headers({ 'X-Grit-Key': keyOf(2), 'X-Grit-Device': OTHER }), T0)
      expect(response.status).toBe(404)
      expect(await response.text()).toBe(wrongText)
    }
  })

  it('upload_tooShortBody_400_storesNothing', async () => {
    const store = memoryStore()
    for (const body of [new Uint8Array(0), envelopeOfSize(31), new Uint8Array(GRT1)]) {
      const response = await upload(store, T0, body)
      expect(response.status).toBe(400)
      expect(await response.text()).toBe('{"error":"BAD_REQUEST"}')
    }
    expect(store.paths()).toEqual([])
    // Exactly 32 bytes is the smallest envelope.
    expect((await upload(store, T0, envelopeOfSize(32))).status).toBe(200)
  })

  it('upload_notGrt1_400_storesNothing', async () => {
    const store = memoryStore()
    const wrongMagic = [envelopeOfSize(64), envelopeOfSize(64), envelopeOfSize(64)]
    wrongMagic[0]!.set([0x47, 0x52, 0x54, 0x32]) // GRT2
    wrongMagic[1]!.set([0x67, 0x72, 0x74, 0x31]) // grt1
    wrongMagic[2]!.fill(0x31)
    for (const body of wrongMagic) {
      const response = await upload(store, T0, body)
      expect(response.status).toBe(400)
      expect(await response.text()).toBe('{"error":"BAD_REQUEST"}')
    }
    expect(store.paths()).toEqual([])
    // An existing id: the stored copy and the hourly count are untouched by refused bodies.
    expect((await upload(store, T0, envelope(1))).status).toBe(200)
    for (let i = 0; i < 20; i++) expect((await upload(store, T0 + 1 + i, wrongMagic[0]!)).status).toBe(400)
    expect((await listCopies(store, T0 + 30)).body.copies).toEqual([{ day: '2026-12-04', savedAt: T0, size: 33 }])
    for (let i = 0; i < 11; i++) expect((await upload(store, T0 + 100 + i, envelope(i))).status).toBe(200)
    expect((await upload(store, T0 + 200, envelope(99))).status).toBe(429)
  })

  it('corruptManifest_noKeyHash_404', async () => {
    const store = memoryStore()
    await upload(store, T0, envelope(1))
    const path = `${P}b/${ID}/manifest.json`
    const manifest = JSON.parse(new TextDecoder().decode((await store.getBytes(path))!)) as Record<string, unknown>
    delete manifest.keyHash
    const corrupt = new TextEncoder().encode(JSON.stringify(manifest))
    await store.putBytes(path, corrupt)
    for (const op of ['list', 'download', 'takeover', 'delete', 'upload'] as const) {
      const response = await call(store, op, headers({ 'X-Grit-Device': PHONE }), T0 + 1, op === 'upload' ? envelope(2) : undefined)
      expect(response.status, op).toBe(404)
      expect(await response.text()).toBe('{"error":"NOT_FOUND"}')
    }
    // Nothing was recreated over it: the bad manifest stays for the clean-up.
    expect(await store.getBytes(path)).toEqual(corrupt)
    expect(store.paths().filter((p) => p.startsWith(`${P}b/`))).toEqual([`${P}b/${ID}/2026-12-04.bin`, path])
  })

  it('upload_otherDevice_409', async () => {
    const store = memoryStore()
    await upload(store, T0)
    const response = await upload(store, T0 + 1, envelope(4), { 'X-Grit-Device': OTHER })
    expect(response.status).toBe(409)
    expect(await response.text()).toBe('{"error":"TAKEN_OVER"}')
  })

  it('takeover_thenOldDeviceUpload_409_newDeviceUpload_200', async () => {
    const store = memoryStore()
    await upload(store, T0)
    const takeover = await call(store, 'takeover', headers({ 'X-Grit-Device': OTHER }), T0 + 1)
    expect(takeover.status).toBe(200)
    expect(await takeover.text()).toBe('{}')
    expect((await upload(store, T0 + 2, envelope(4))).status).toBe(409)
    const fromNew = await upload(store, T0 + 3, envelope(4), { 'X-Grit-Device': OTHER })
    expect(fromNew.status).toBe(200)
    expect(await json(fromNew)).toEqual({ savedAt: T0 + 3 })
  })

  it('download_newestByDefault_andByDay', async () => {
    const store = memoryStore()
    await upload(store, T0, envelope(1))
    await upload(store, T0 + DAY, envelope(2))
    const newest = await call(store, 'download', headers(), T0 + DAY)
    expect(newest.status).toBe(200)
    expect(newest.headers.get('Content-Type')).toBe('application/octet-stream')
    expect(new Uint8Array(await newest.arrayBuffer())).toEqual(envelope(2))
    const older = await call(store, 'download', headers({ 'X-Grit-Copy': '2026-12-04' }), T0 + DAY)
    expect(older.status).toBe(200)
    expect(new Uint8Array(await older.arrayBuffer())).toEqual(envelope(1))
  })

  it('download_unknownDay_404', async () => {
    const store = memoryStore()
    await upload(store, T0)
    const response = await call(store, 'download', headers({ 'X-Grit-Copy': '2026-12-03' }), T0)
    expect(response.status).toBe(404)
    expect(await response.text()).toBe('{"error":"NOT_FOUND"}')
  })

  it('list_unknownId_404', async () => {
    const store = memoryStore()
    const response = await call(store, 'list', headers(), T0)
    expect(response.status).toBe(404)
    expect(await response.text()).toBe('{"error":"NOT_FOUND"}')
    for (const op of ['download', 'takeover', 'delete'] as const) {
      expect((await call(store, op, headers({ 'X-Grit-Device': PHONE }), T0)).status).toBe(404)
    }
    expect(store.paths()).toEqual([])
  })

  it('delete_removesEverything_thenList404', async () => {
    const store = memoryStore()
    await upload(store, T0, envelope(1))
    await upload(store, T0 + DAY, envelope(2))
    await call(store, 'upload', headers({ 'X-Grit-Id': idOf(2), 'X-Grit-Key': keyOf(2), 'X-Grit-Device': PHONE }), T0, envelope(3))
    const response = await call(store, 'delete', headers({ 'X-Grit-Device': PHONE }), T0 + DAY)
    expect(response.status).toBe(200)
    expect(await response.text()).toBe('{}')
    expect(store.paths().filter((p) => p.includes(ID))).toEqual([])
    expect(store.paths().some((p) => p.includes(idOf(2)))).toBe(true)
    expect((await call(store, 'list', headers(), T0 + DAY)).status).toBe(404)
  })

  it('delete_fromAPhoneTakenOver_409_deletesNothing', async () => {
    const store = memoryStore()
    await upload(store, T0, envelope(1))
    expect((await call(store, 'takeover', headers({ 'X-Grit-Device': OTHER }), T0 + 1)).status).toBe(200)
    const before = store.paths()
    // The old phone turns its backup off and deletes: the live phone's backup stays.
    const fromOld = await call(store, 'delete', headers({ 'X-Grit-Device': PHONE }), T0 + 2)
    expect(fromOld.status).toBe(409)
    expect(await fromOld.text()).toBe('{"error":"TAKEN_OVER"}')
    expect(fromOld.headers.get('Cache-Control')).toBe('no-store')
    expect(store.paths()).toEqual(before)
    expect((await listCopies(store, T0 + 2)).status).toBe(200)
    // The phone that holds it now deletes it.
    const fromNew = await call(store, 'delete', headers({ 'X-Grit-Device': OTHER }), T0 + 3)
    expect(fromNew.status).toBe(200)
    expect(await fromNew.text()).toBe('{}')
    expect(store.paths().filter((p) => p.includes(ID))).toEqual([])
  })

  it('delete_noDevice_400_deletesNothing', async () => {
    const store = memoryStore()
    await upload(store, T0, envelope(1))
    const before = store.paths()
    const response = await call(store, 'delete', headers(), T0 + 1)
    expect(response.status).toBe(400)
    expect(await response.text()).toBe('{"error":"BAD_REQUEST"}')
    expect(store.paths()).toEqual(before)
  })

  it('apiVersionMissing_426', async () => {
    const store = memoryStore()
    for (const api of [undefined, '2', '0', '']) {
      const response = await call(store, 'upload', headers({ 'X-Grit-Api': api, 'X-Grit-Device': PHONE }), T0, envelope(1))
      expect(response.status).toBe(426)
      expect(await response.text()).toBe('{"error":"UPDATE_GRIT"}')
    }
    // Checked before the other headers.
    const bare = await call(store, 'list', { 'X-Grit-Api': undefined }, T0)
    expect(bare.status).toBe(426)
    expect(store.paths()).toEqual([])
  })

  it('body2MBPlusOne_413', async () => {
    const store = memoryStore()
    const max = 2 * 1024 * 1024
    const ok = await upload(store, T0, envelopeOfSize(max))
    expect(ok.status).toBe(200)
    expect((await listCopies(store, T0)).body.copies[0]?.size).toBe(max)
    const tooBig = await upload(store, T0 + 1, new Uint8Array(max + 1))
    expect(tooBig.status).toBe(413)
    expect(await tooBig.text()).toBe('{"error":"TOO_LARGE"}')
    // The size counts the bytes read, not the Content-Length the client claims.
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(new Uint8Array(max))
        controller.enqueue(new Uint8Array(1))
        controller.close()
      },
    })
    const h = new Headers({ 'X-Grit-Api': '1', 'X-Grit-Id': ID, 'X-Grit-Key': KEY, 'X-Grit-Device': PHONE })
    const streamed = new Request('https://grit.test/api/backup/upload', { method: 'POST', headers: h, body: stream, duplex: 'half' } as RequestInit)
    expect((await handleBackup('upload', streamed, store, T0 + 2, P)).status).toBe(413)
    // The stored copy is still the first one.
    expect((await listCopies(store, T0 + 2)).body.copies).toEqual([{ day: '2026-12-04', savedAt: T0, size: max }])
  })

  it('thirteenthUploadInAnHour_429_andAllowedAfterTheHour', async () => {
    const store = memoryStore()
    for (let i = 0; i < 12; i++) expect((await upload(store, T0 + i * 60_000, envelope(i))).status).toBe(200)
    const thirteenth = await upload(store, T0 + 30 * 60_000, envelope(13))
    expect(thirteenth.status).toBe(429)
    expect(await thirteenth.text()).toBe('{"error":"RATE_LIMITED"}')
    // A refused upload does not count: an hour after the first upload, one slot is free again.
    expect((await upload(store, T0 + HOUR, envelope(14))).status).toBe(200)
    expect((await upload(store, T0 + HOUR + 1, envelope(15))).status).toBe(429)
    expect((await upload(store, T0 + HOUR + 60_000, envelope(16))).status).toBe(200)
  })

  it('missingHeaders_400', async () => {
    const store = memoryStore()
    await upload(store, T0)
    const bad: [BackupOp, Headers][] = [
      ['list', { 'X-Grit-Id': undefined }],
      ['list', { 'X-Grit-Key': undefined }],
      ['list', { 'X-Grit-Id': ID.toUpperCase() }],
      ['list', { 'X-Grit-Id': ID.slice(1) }],
      ['list', { 'X-Grit-Id': `${ID}0` }],
      ['list', { 'X-Grit-Key': `${KEY}=` }],
      ['list', { 'X-Grit-Key': KEY.slice(1) }],
      ['list', { 'X-Grit-Key': `${KEY.slice(0, 42)}+` }],
      ['list', { 'X-Grit-Key': `${KEY.slice(0, 42)}B` }], // 43 chars that are not exactly 32 bytes
      ['upload', { 'X-Grit-Device': undefined }],
      ['upload', { 'X-Grit-Device': '' }],
      ['upload', { 'X-Grit-Device': 'a'.repeat(65) }],
      ['upload', { 'X-Grit-Device': 'phone a' }],
      ['upload', { 'X-Grit-Device': '../x' }],
      ['takeover', { 'X-Grit-Device': undefined }],
      ['delete', { 'X-Grit-Device': undefined }],
      ['delete', { 'X-Grit-Device': 'phone a' }],
      ['download', { 'X-Grit-Copy': '2026-12-4' }],
      ['download', { 'X-Grit-Copy': '../manifest' }],
      ['download', { 'X-Grit-Copy': '' }],
    ]
    for (const [op, extra] of bad) {
      const response = await call(store, op, headers({ 'X-Grit-Device': PHONE, ...extra }), T0 + 1, op === 'upload' ? envelope(1) : undefined)
      expect(response.status, `${op} ${JSON.stringify(extra)}`).toBe(400)
      expect(await response.text()).toBe('{"error":"BAD_REQUEST"}')
    }
    expect((await upload(store, T0 + 2, envelope(1), { 'X-Grit-Device': 'a'.repeat(64) })).status).toBe(409)
    expect((await listCopies(store, T0 + 2)).body.copies[0]?.savedAt).toBe(T0)
  })

  it('idInUrlIgnored', async () => {
    const store = memoryStore()
    await upload(store, T0)
    const h = headers({ 'X-Grit-Id': idOf(2), 'X-Grit-Key': keyOf(2) })
    const viaQuery = await handleBackup('list', request(h, undefined, `https://grit.test/api/backup/list?id=${ID}&key=${KEY}`), store, T0, P)
    expect(viaQuery.status).toBe(404)
    const noHeaders = await handleBackup('list', request({ 'X-Grit-Api': '1' }, undefined, `https://grit.test/api/backup/list?id=${ID}&key=${KEY}`), store, T0, P)
    expect(noHeaders.status).toBe(400)
  })

  it('responses_noStore', async () => {
    const store = memoryStore()
    const responses = [
      await upload(store, T0),
      await call(store, 'list', headers(), T0),
      await call(store, 'download', headers(), T0),
      await call(store, 'download', headers({ 'X-Grit-Copy': '2020-01-01' }), T0),
      await upload(store, T0, envelope(1), { 'X-Grit-Device': OTHER }),
      await call(store, 'list', headers({ 'X-Grit-Api': '9' }), T0),
      await call(store, 'list', headers({ 'X-Grit-Id': 'x' }), T0),
      await upload(store, T0, new Uint8Array(2 * 1024 * 1024 + 1)),
      await call(store, 'takeover', headers({ 'X-Grit-Device': PHONE }), T0),
      await call(store, 'delete', headers({ 'X-Grit-Device': PHONE }), T0),
      await call(store, 'list', headers(), T0),
    ]
    expect(responses.map((r) => r.status)).toEqual([200, 200, 200, 404, 409, 426, 400, 413, 200, 200, 404])
    for (const response of responses) expect(response.headers.get('Cache-Control')).toBe('no-store')
  })

  it('previewPrefix_separateFromProd', async () => {
    const store = memoryStore()
    await upload(store, T0, envelope(1), {}, 'prod/')
    expect((await listCopies(store, T0, {}, 'preview/')).status).toBe(404)
    await upload(store, T0 + 1, envelope(2, 2), {}, 'preview/')
    expect((await listCopies(store, T0 + 1, {}, 'prod/')).body.copies).toEqual([{ day: '2026-12-04', savedAt: T0, size: 33 }])
    expect((await listCopies(store, T0 + 1, {}, 'preview/')).body.copies).toEqual([{ day: '2026-12-04', savedAt: T0 + 1, size: 34 }])
    await call(store, 'delete', headers({ 'X-Grit-Device': PHONE }), T0 + 2, undefined, 'preview/')
    expect((await listCopies(store, T0 + 2, {}, 'prod/')).status).toBe(200)
    expect(store.paths().filter((p) => p.startsWith('preview/b/'))).toEqual([])
    expect(store.paths().filter((p) => p.startsWith('prod/b/'))).toHaveLength(2)
  })

  it('storageError_500_logsNoIdOrKey', async () => {
    const failing = { ...memoryStore(), getBytes: async (path: string) => { throw new Error(`blob read failed for ${path}`) } }
    const spy = vi.spyOn(console, 'error').mockImplementation(() => undefined)
    try {
      const response = await handleBackup('list', request(headers()), failing, T0, P)
      expect(response.status).toBe(500)
      expect(response.headers.get('Cache-Control')).toBe('no-store')
      expect(await response.text()).toBe('{"error":"SERVER_ERROR"}')
      expect(spy).toHaveBeenCalled()
      const logged = JSON.stringify(spy.mock.calls)
      expect(logged).not.toContain(ID)
      expect(logged).not.toContain(KEY)
    } finally {
      spy.mockRestore()
    }
  })

  it('race_takeoverBetweenAnUploadsReadAndWrite_takeoverWins_uploadAnswers409', async () => {
    const store = memoryStore()
    await upload(store, T0, envelope(1))
    // The other phone's takeover lands just after the old phone's upload has read the manifest.
    let race = true
    const racing = {
      ...store,
      async getTagged(path: string) {
        const read = await store.getTagged(path)
        if (race && path.endsWith('manifest.json')) {
          race = false
          expect((await call(store, 'takeover', headers({ 'X-Grit-Device': OTHER }), T0 + 1)).status).toBe(200)
        }
        return read
      },
    }
    const response = await handleBackup('upload', request(headers({ 'X-Grit-Device': PHONE }), envelope(2)), racing, T0 + 2, P)
    expect(race).toBe(false)
    // The manifest write lost the race: read again, the phone is no longer the current one.
    expect(response.status).toBe(409)
    expect(await response.text()).toBe('{"error":"TAKEN_OVER"}')
    // The takeover stands: the new phone uploads, the old one is refused.
    expect((await upload(store, T0 + 3, envelope(3))).status).toBe(409)
    expect((await upload(store, T0 + 4, envelope(4), { 'X-Grit-Device': OTHER })).status).toBe(200)
  })

  it('race_uploadBetweenATakeoversReadAndWrite_bothStand', async () => {
    const store = memoryStore()
    await upload(store, T0, envelope(1))
    let race = true
    const racing = {
      ...store,
      async getTagged(path: string) {
        const read = await store.getTagged(path)
        if (race && path.endsWith('manifest.json')) {
          race = false
          expect((await upload(store, T0 + DAY, envelope(2))).status).toBe(200)
        }
        return read
      },
    }
    const response = await handleBackup('takeover', request(headers({ 'X-Grit-Device': OTHER })), racing, T0 + DAY + 1, P)
    expect(response.status).toBe(200)
    // Read again before it was written: the copy the upload added is kept, and the takeover holds.
    expect((await listCopies(store, T0 + DAY + 2)).body.copies.map((c) => c.day)).toEqual(['2026-12-05', '2026-12-04'])
    expect((await upload(store, T0 + DAY + 3, envelope(3))).status).toBe(409)
  })

  it('race_lostTwice_500_SERVER_ERROR', async () => {
    const store = memoryStore()
    await upload(store, T0, envelope(1))
    const before = await store.getBytes(`${P}b/${ID}/manifest.json`)
    // Every conditional manifest write is refused, as when the manifest keeps changing under it.
    const losing = { ...store, putBytes: async (path: string, bytes: Uint8Array, ifMatch?: string | null) => (ifMatch == null ? store.putBytes(path, bytes) : false) }
    const spy = vi.spyOn(console, 'error').mockImplementation(() => undefined)
    try {
      for (const [op, device] of [['upload', PHONE], ['takeover', OTHER]] as const) {
        const response = await handleBackup(op, request(headers({ 'X-Grit-Device': device }), op === 'upload' ? envelope(2) : undefined), losing, T0 + 1, P)
        expect(response.status, op).toBe(500)
        expect(await response.text()).toBe('{"error":"SERVER_ERROR"}')
      }
    } finally {
      spy.mockRestore()
    }
    expect(await store.getBytes(`${P}b/${ID}/manifest.json`)).toEqual(before)
  })

  it('memoryStore_conditionalWrite', async () => {
    const store = memoryStore()
    expect(await store.getTagged('a')).toBeNull()
    expect(await store.putBytes('a', new Uint8Array([1]))).toBe(true)
    const first = (await store.getTagged('a'))!
    expect(first.bytes).toEqual(new Uint8Array([1]))
    expect(await store.putBytes('a', new Uint8Array([2]), first.etag)).toBe(true)
    // The tag it was read with is stale now.
    expect(await store.putBytes('a', new Uint8Array([3]), first.etag)).toBe(false)
    expect(await store.getBytes('a')).toEqual(new Uint8Array([2]))
    expect((await store.getTagged('a'))!.etag).not.toBe(first.etag)
  })

  it('newIds_unreadableCounter_countsAsZero', async () => {
    const counterPath = `${P}meta/new-ids-2026-12-04.json`
    const bad = ['{not json', 'null', '{}', '{"count":"7"}', '{"count":-3}', '[]']
    for (const [i, text] of bad.entries()) {
      const store = memoryStore()
      await store.putBytes(counterPath, new TextEncoder().encode(text))
      const n = i + 1
      const response = await call(store, 'upload', headers({ 'X-Grit-Id': idOf(n), 'X-Grit-Key': keyOf(n), 'X-Grit-Device': PHONE }), T0, envelope(n))
      expect(response.status, text).toBe(200)
      expect(JSON.parse(new TextDecoder().decode((await store.getBytes(counterPath))!)), text).toEqual({ count: 1 })
    }
  })

  it('newIds_51stInADay_429_existingIdsUnaffected', async () => {
    const store = memoryStore()
    const uploadAs = (n: number, nowMs: number) =>
      call(store, 'upload', headers({ 'X-Grit-Id': idOf(n), 'X-Grit-Key': keyOf(n), 'X-Grit-Device': PHONE }), nowMs, envelope(n))
    for (let n = 1; n <= 50; n++) expect((await uploadAs(n, T0 + n)).status).toBe(200)
    const fiftyFirst = await uploadAs(51, T0 + 100)
    expect(fiftyFirst.status).toBe(429)
    expect(await fiftyFirst.text()).toBe('{"error":"RATE_LIMITED"}')
    expect(store.paths().some((p) => p.includes(idOf(51)))).toBe(false)
    // Ids that already exist still upload.
    expect((await uploadAs(1, T0 + 200)).status).toBe(200)
    expect((await uploadAs(50, T0 + 300)).status).toBe(200)
    // Refused uploads do not count, and a new UTC day starts a new count.
    expect((await uploadAs(52, T0 + 400)).status).toBe(429)
    expect((await uploadAs(51, T0 + DAY)).status).toBe(200)
  })
})
