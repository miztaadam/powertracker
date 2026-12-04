import type { GritDb } from '../db/db'
import { newCode } from './crypto'

/*
 * The cloud backup's state on this phone (1.31): `cloud:*` rows in `meta`, which a file restore keeps and an export
 * leaves out. The table is in docs/exec-plans/2026-12-04-cloud-backup.md, "Per-phone state".
 */

export type CloudState = {
  /** The normalized 25-character recovery code. */
  code: string | null
  /** A random id of this install. */
  device: string | null
  /** The "Back up automatically" switch. */
  on: boolean
  /** The code screen was shown and closed, by any way out. */
  screenSeen: boolean
  /** "I've saved it" was tapped, or the code was typed to restore. */
  codeSaved: boolean
  /** The next code screen leads with the takeover line. */
  takenOver: boolean
  /** This phone restored with a code and must claim it before uploading. */
  takeoverPending: boolean
  lastSuccessAt: number | null
  /** SHA-256 hex of the last uploaded content, hashed with `exportedAt = 0`. */
  lastHash: string | null
  /** When an upload first became needed and had not yet succeeded. */
  pendingSince: number | null
  lastAttemptAt: number | null
  /** The server answered UPDATE_GRIT. */
  updateNeeded: boolean
}

const DEFAULTS: CloudState = {
  code: null,
  device: null,
  on: true,
  screenSeen: false,
  codeSaved: false,
  takenOver: false,
  takeoverPending: false,
  lastSuccessAt: null,
  lastHash: null,
  pendingSince: null,
  lastAttemptAt: null,
  updateNeeded: false,
}

const FIELDS = Object.keys(DEFAULTS) as (keyof CloudState)[]
const keyOf = (field: keyof CloudState) => `cloud:${field}`

/**
 * In localStorage: 'off' keeps the cloud backup out of the way (the tests' seam, as GUIDE_KEY is the guide's):
 * nothing is uploaded and no code screen shows.
 */
export const CLOUD_KEY = 'grit:cloud'

/** Whether the cloud backup is shut by the seam (read at once, before any query). */
export function cloudDisabled(): boolean {
  try {
    return window.localStorage.getItem(CLOUD_KEY) === 'off'
  } catch {
    return false
  }
}

export async function readCloudState(db: GritDb): Promise<CloudState> {
  const rows = await db.meta.bulkGet(FIELDS.map(keyOf))
  const state: Record<string, unknown> = { ...DEFAULTS }
  FIELDS.forEach((field, i) => {
    const row = rows[i]
    if (row !== undefined) state[field] = row.value
  })
  return state as CloudState
}

/** Writes the fields given; a field left undefined is left as it is, and null is stored as null. */
export async function writeCloudState(db: GritDb, patch: Partial<CloudState>): Promise<void> {
  const rows = FIELDS.filter((field) => patch[field] !== undefined).map((field) => ({ key: keyOf(field), value: patch[field] }))
  if (rows.length > 0) await db.meta.bulkPut(rows)
}

/** Creates the code and the device id, each only once. */
export async function ensureCode(db: GritDb): Promise<CloudState> {
  // Made before the transaction: nothing outside IndexedDB may be awaited inside one.
  const code = newCode()
  const device = crypto.randomUUID()
  return db.transaction('rw', db.meta, async () => {
    const state = await readCloudState(db)
    const patch: Partial<CloudState> = {}
    if (state.code == null) patch.code = code
    if (state.device == null) patch.device = device
    await writeCloudState(db, patch)
    return { ...state, ...patch }
  })
}

/** A new code for this phone, after another phone took the old one over. The device id stays. */
export async function startNewCode(db: GritDb, nowMs: number, takenOver: boolean): Promise<void> {
  await writeCloudState(db, {
    code: newCode(),
    screenSeen: false,
    codeSaved: false,
    takenOver,
    lastHash: null,
    lastSuccessAt: null,
    pendingSince: nowMs,
    takeoverPending: false,
  })
}
