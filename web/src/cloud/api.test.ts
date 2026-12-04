import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { deriveKeys, type CloudKeys } from './crypto'
import { deleteAll, downloadCopy, listCopies, takeOver, uploadCopy, type CloudResult } from './api'

const CODE = '0123456789ABCDEFGHJKMNPQR'
const DEVICE = '8f0c2a5e-1b2d-4c3e-9f4a-5b6c7d8e9f00'
const ENVELOPE = Uint8Array.from([0x47, 0x52, 0x54, 0x31, ...new Array<number>(28).fill(7)])

let keys: CloudKeys
beforeAll(async () => {
  keys = await deriveKeys(CODE)
})
afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

type Call = { url: string; init: RequestInit }
function stubFetch(answer: (call: Call) => Response | Promise<Response>): Call[] {
  const calls: Call[] = []
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    const call = { url, init }
    calls.push(call)
    return answer(call)
  })
  return calls
}

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

/** Every operation, each with the body of its OK answer. */
const OPS: { name: string; run: () => Promise<CloudResult<unknown>>; ok: () => Response }[] = [
  { name: 'upload', run: () => uploadCopy(keys, DEVICE, ENVELOPE), ok: () => json(200, { savedAt: 5 }) },
  { name: 'list', run: () => listCopies(keys), ok: () => json(200, { copies: [{ day: '2026-12-01', savedAt: 5, size: 32 }] }) },
  {
    name: 'download',
    run: () => downloadCopy(keys, null),
    ok: () => new Response(ENVELOPE, { status: 200, headers: { 'Content-Type': 'application/octet-stream' } }),
  },
  { name: 'takeover', run: () => takeOver(keys, DEVICE), ok: () => json(200, {}) },
  { name: 'delete', run: () => deleteAll(keys, DEVICE), ok: () => json(200, {}) },
]

describe('cloud api', () => {
  it('api_sendsHeadersNotUrl', async () => {
    const calls = stubFetch(() => json(200, { savedAt: 1_793_000_000_000 }))
    expect(await uploadCopy(keys, DEVICE, ENVELOPE)).toEqual({ ok: true, value: { savedAt: 1_793_000_000_000 } })
    const call = calls[0]!
    expect(call.url).toBe('/api/backup/upload')
    expect(call.init.method).toBe('POST')
    const headers = new Headers(call.init.headers)
    expect(headers.get('X-Grit-Api')).toBe('1')
    expect(headers.get('X-Grit-Id')).toBe(keys.backupId)
    expect(headers.get('X-Grit-Key')).toBe(keys.writeKey)
    expect(headers.get('X-Grit-Device')).toBe(DEVICE)
    expect(headers.get('Content-Type')).toBe('application/octet-stream')
    expect(new Uint8Array(call.init.body as ArrayBuffer | Uint8Array)).toEqual(ENVELOPE)
    expect(call.init.signal).toBeDefined()

    // Every other operation: the URL names only the operation; the id, the key and the copy's day are headers.
    const ops = stubFetch(({ url }) => OPS.find((o) => url === `/api/backup/${o.name}`)!.ok())
    expect((await listCopies(keys)).ok).toBe(true)
    expect((await downloadCopy(keys, '2026-11-30')).ok).toBe(true)
    expect((await downloadCopy(keys, null)).ok).toBe(true)
    expect((await takeOver(keys, DEVICE)).ok).toBe(true)
    expect((await deleteAll(keys, DEVICE)).ok).toBe(true)
    expect(ops.map((c) => c.url)).toEqual(['/api/backup/list', '/api/backup/download', '/api/backup/download', '/api/backup/takeover', '/api/backup/delete'])
    for (const { url, init } of ops) {
      expect(url).not.toContain(keys.backupId)
      expect(url).not.toContain(keys.writeKey)
      expect(init.method).toBe('POST')
      const h = new Headers(init.headers)
      expect(h.get('X-Grit-Api')).toBe('1')
      expect(h.get('X-Grit-Id')).toBe(keys.backupId)
      expect(h.get('X-Grit-Key')).toBe(keys.writeKey)
    }
    expect(new Headers(ops[1]!.init.headers).get('X-Grit-Copy')).toBe('2026-11-30')
    expect(new Headers(ops[2]!.init.headers).has('X-Grit-Copy')).toBe(false)
    expect(new Headers(ops[3]!.init.headers).get('X-Grit-Device')).toBe(DEVICE)
    // Delete names the device too: only the phone that holds the backup may delete it.
    expect(new Headers(ops[4]!.init.headers).get('X-Grit-Device')).toBe(DEVICE)
  })

  it('api_mapsStatuses', async () => {
    const rows: [number, unknown, string][] = [
      [404, { error: 'NOT_FOUND' }, 'NOT_FOUND'],
      [409, { error: 'TAKEN_OVER' }, 'TAKEN_OVER'],
      [426, { error: 'UPDATE_GRIT' }, 'UPDATE_GRIT'],
      [413, { error: 'TOO_LARGE' }, 'TOO_LARGE'],
      [429, { error: 'RATE_LIMITED' }, 'RATE_LIMITED'],
      [400, { error: 'BAD_REQUEST' }, 'UNREACHABLE'],
      [500, { error: 'SERVER_ERROR' }, 'UNREACHABLE'],
      [503, 'busy', 'UNREACHABLE'],
      [201, {}, 'UNREACHABLE'],
    ]
    for (const op of OPS) {
      for (const [status, body, error] of rows) {
        stubFetch(() => json(status, body))
        expect(await op.run(), `${op.name} ${status}`).toEqual({ ok: false, error })
      }
      // A 404 or a 409 is acted on only when it is the API's own answer, its JSON naming that error: any other (a host
      // with no backup function, a proxy's page) is as good as no answer.
      const notOurs: [number, () => Response][] = [
        [404, () => new Response('gone', { status: 404 })],
        [404, () => new Response(null, { status: 404 })],
        [404, () => new Response('<!doctype html><html></html>', { status: 404, headers: { 'Content-Type': 'text/html' } })],
        [404, () => new Response('{"error":"NOT_FOUND"}', { status: 404, headers: { 'Content-Type': 'text/plain' } })],
        [404, () => json(404, { error: 'TAKEN_OVER' })],
        [404, () => json(404, {})],
        [409, () => new Response('conflict', { status: 409 })],
        [409, () => json(409, { error: 'NOT_FOUND' })],
        [409, () => json(409, ['TAKEN_OVER'])],
      ]
      for (const [status, response] of notOurs) {
        stubFetch(response)
        expect(await op.run(), `${op.name} ${status} not the API's`).toEqual({ ok: false, error: 'UNREACHABLE' })
      }
      stubFetch(() => op.ok())
      expect((await op.run()).ok, `${op.name} OK`).toBe(true)
    }

    // A 200 whose JSON is not the expected shape is UNREACHABLE.
    const wrong: [() => Promise<CloudResult<unknown>>, unknown][] = [
      [() => uploadCopy(keys, DEVICE, ENVELOPE), {}],
      [() => uploadCopy(keys, DEVICE, ENVELOPE), { savedAt: '5' }],
      [() => uploadCopy(keys, DEVICE, ENVELOPE), null],
      [() => listCopies(keys), {}],
      [() => listCopies(keys), { copies: {} }],
      [() => listCopies(keys), { copies: [{ day: '2026-12-01', savedAt: 5 }] }],
      [() => listCopies(keys), { copies: [{ day: 20261201, savedAt: 5, size: 32 }] }],
      [() => listCopies(keys), { copies: [{ day: 'today', savedAt: 5, size: 32 }] }],
      [() => takeOver(keys, DEVICE), []],
      [() => takeOver(keys, DEVICE), null],
      [() => deleteAll(keys, DEVICE), 'ok'],
    ]
    for (const [run, body] of wrong) {
      stubFetch(() => json(200, body))
      expect(await run(), JSON.stringify(body)).toEqual({ ok: false, error: 'UNREACHABLE' })
    }
    stubFetch(() => new Response('{not json', { status: 200, headers: { 'Content-Type': 'application/json' } }))
    expect(await listCopies(keys)).toEqual({ ok: false, error: 'UNREACHABLE' })

    stubFetch(() => json(200, { copies: [{ day: '2026-12-01', savedAt: 5, size: 32 }, { day: '2026-11-30', savedAt: 4, size: 33 }] }))
    expect(await listCopies(keys)).toEqual({
      ok: true,
      value: [
        { day: '2026-12-01', savedAt: 5, size: 32 },
        { day: '2026-11-30', savedAt: 4, size: 33 },
      ],
    })
    stubFetch(() => new Response(ENVELOPE, { status: 200, headers: { 'Content-Type': 'application/octet-stream' } }))
    expect(await downloadCopy(keys, null)).toEqual({ ok: true, value: ENVELOPE })
  })

  it('api_upload_keepaliveOnlyWhenAskedAndUnder60000Bytes', async () => {
    const calls = stubFetch(() => json(200, { savedAt: 5 }))
    const ofSize = (size: number) => {
      const envelope = new Uint8Array(size)
      envelope.set([0x47, 0x52, 0x54, 0x31])
      return envelope
    }
    // Asked for (the page is being hidden), and small enough for a request that outlives the page.
    await uploadCopy(keys, DEVICE, ofSize(59_999), { keepalive: true })
    // Browsers refuse a keepalive body over about 64 KB: from 60,000 bytes it goes as an ordinary request.
    await uploadCopy(keys, DEVICE, ofSize(60_000), { keepalive: true })
    await uploadCopy(keys, DEVICE, ofSize(200_000), { keepalive: true })
    // Not asked for: never.
    await uploadCopy(keys, DEVICE, ofSize(100))
    expect(calls.map((c) => c.init.keepalive === true)).toEqual([true, false, false, false])
    expect(calls.map((c) => (c.init.body as Uint8Array).byteLength)).toEqual([59_999, 60_000, 200_000, 100])
    // The other operations never ask for it.
    const others = stubFetch(({ url }) => OPS.find((o) => url === `/api/backup/${o.name}`)!.ok())
    for (const op of OPS.filter((o) => o.name !== 'upload')) await op.run()
    expect(others.map((c) => c.init.keepalive === true)).toEqual([false, false, false, false])
  })

  it('api_htmlAnswer_isUnreachable', async () => {
    // The vite preview server answers an unknown path with index.html and 200.
    const html = '<!doctype html><html><head><title>Grit</title></head><body></body></html>'
    for (const op of OPS) {
      stubFetch(() => new Response(html, { status: 200, headers: { 'Content-Type': 'text/html; charset=utf-8' } }))
      expect(await op.run(), op.name).toEqual({ ok: false, error: 'UNREACHABLE' })
    }
    // JSON-shaped text not labelled as JSON is not trusted either.
    stubFetch(() => new Response('{"savedAt":5}', { status: 200, headers: { 'Content-Type': 'text/plain' } }))
    expect(await uploadCopy(keys, DEVICE, ENVELOPE)).toEqual({ ok: false, error: 'UNREACHABLE' })
  })

  it('api_fetchThrows_isUnreachable', async () => {
    for (const op of OPS) {
      stubFetch(() => Promise.reject(new TypeError('Failed to fetch')))
      expect(await op.run(), op.name).toEqual({ ok: false, error: 'UNREACHABLE' })
    }

    // A request that hangs is given up after 20 seconds.
    vi.useFakeTimers()
    for (const op of OPS) {
      const calls = stubFetch(
        ({ init }) =>
          new Promise<Response>((_, reject) => {
            init.signal!.addEventListener('abort', () => reject(new DOMException('The operation was aborted.', 'AbortError')))
          }),
      )
      let result: CloudResult<unknown> | null = null
      void op.run().then((r) => (result = r))
      await vi.advanceTimersByTimeAsync(19_999)
      expect(calls).toHaveLength(1)
      expect(result, `${op.name} before 20 s`).toBeNull()
      await vi.advanceTimersByTimeAsync(1)
      expect(result, `${op.name} at 20 s`).toEqual({ ok: false, error: 'UNREACHABLE' })
    }
  })
})
