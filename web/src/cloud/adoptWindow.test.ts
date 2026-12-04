import Dexie from 'dexie'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ensureSeeded, openGritDb, type GritDb } from '../db/db'
import type { FoundBackup } from './restoreFromCloud'

/*
 * The window in `adoptRestoredCode` between its last "no upload in flight" check and its write of the adopted code. A
 * page-hide run that starts in that window reads the code being replaced. The uploader is replaced here so the test
 * decides what each check sees, and the write records whether it came in the same turn as a check that saw nothing.
 */

/** What each `uploadInFlight` call answers, in turn; null once it runs out. */
const inFlight: (Promise<unknown> | null)[] = []
/** True from a check that saw nothing in flight until the next microtask. */
let justChecked = false
/** For each write of the adopted code: whether it came straight after such a check. */
const writes: boolean[] = []

vi.mock('./uploader', () => ({
  maybeUpload: vi.fn(async () => 'off'),
  uploadInFlight: vi.fn(() => {
    const next = inFlight.shift() ?? null
    if (next == null) {
      justChecked = true
      queueMicrotask(() => {
        justChecked = false
      })
    }
    return next
  }),
}))

vi.mock('./state', async (importOriginal) => {
  const real = await importOriginal<typeof import('./state')>()
  return {
    ...real,
    writeCloudState: vi.fn(async (db: GritDb, patch: Parameters<typeof real.writeCloudState>[1]) => {
      if (patch.code !== undefined) writes.push(justChecked)
      return real.writeCloudState(db, patch)
    }),
  }
})

const { adoptRestoredCode } = await import('./restoreFromCloud')
const { readCloudState } = await import('./state')

let n = 0
const dbs: { db: GritDb; name: string }[] = []
async function openDb(): Promise<GritDb> {
  const name = `grit-cloud-adopt-window-test-${++n}`
  const db = await openGritDb(name)
  dbs.push({ db, name })
  await ensureSeeded(db)
  return db
}

const CODE = '0123456789ABCDEFGHJKMNPQR'
const found = { code: CODE, copy: { day: '2026-12-01', savedAt: 5, size: 32 } } as unknown as FoundBackup

afterEach(async () => {
  inFlight.length = 0
  writes.length = 0
  for (const { db, name } of dbs.splice(0)) {
    db.close()
    await Dexie.delete(name)
  }
})

describe('adoptRestoredCode, the window before its write', () => {
  it('adopt_writesInTheSameTurnAsTheLastCheck', async () => {
    const db = await openDb()
    // An upload in flight at first; once it has ended, nothing.
    inFlight.push(Promise.resolve('uploaded'))
    await adoptRestoredCode(db, found, 10)
    // Nothing awaited between the check that saw no upload and the write: no run can start under the old code there.
    expect(writes).toEqual([true])
    expect((await readCloudState(db)).code).toBe(CODE)
  })

  it('adopt_aRunStartedDuringTheWrite_isWaitedFor_andTheWriteMadeAgain', async () => {
    const db = await openDb()
    // Nothing at the check; a run in flight just after the write (asked for while it went in); then nothing.
    inFlight.push(null, Promise.resolve('uploaded'))
    await adoptRestoredCode(db, found, 10)
    expect(writes).toEqual([true, true])
    expect(await readCloudState(db)).toMatchObject({ code: CODE, takeoverPending: true })
  })
})
