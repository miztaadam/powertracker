import { decodeBackup } from '../backup/backup'
import type { BackupFile } from '../backup/format'
import type { GritDb } from '../db/db'
import { grit } from '../domain'
import { downloadCopy, listCopies, type CopyInfo } from './api'
import { deriveKeys, open, type CloudKeys } from './crypto'
import { ensureCode, writeCloudState } from './state'
import { maybeUpload, uploadInFlight } from './uploader'

/*
 * Finding a backup by its recovery code, and taking the code over once the log has been restored from it. The
 * restore itself is the file restore's (`restoreBackup`), with its confirmations and safety copy.
 */

export type FoundBackup = { code: string; keys: CloudKeys; copies: CopyInfo[]; copy: CopyInfo; file: BackupFile; text: string }
export type FindError = 'NO_BACKUP' | 'UNREACHABLE' | 'UPDATE_GRIT' | 'TOO_NEW' | 'CORRUPT'

/**
 * The backup the typed code unlocks: its copies, and the copy saved on `day` (the newest when no day is given),
 * decrypted and decoded. A code that is not well formed asks nothing of the server. When no day was given and the
 * newest copy cannot be opened (CORRUPT or TOO_NEW), the failure carries the copies, so an older one can be chosen.
 */
export async function findBackup(
  input: string,
  day?: string,
): Promise<{ ok: true; found: FoundBackup } | { ok: false; error: FindError; copies?: CopyInfo[] }> {
  // Spaces, tabs, line breaks and no-break spaces come with a code pasted from a message.
  const code = grit.recoveryCodeNormalize(input.replace(/\s/gu, ''))
  if (code == null) return { ok: false, error: 'NO_BACKUP' }
  const keys = await deriveKeys(code)

  const listed = await listCopies(keys)
  if (!listed.ok) return { ok: false, error: listed.error === 'NOT_FOUND' ? 'NO_BACKUP' : listed.error === 'UPDATE_GRIT' ? 'UPDATE_GRIT' : 'UNREACHABLE' }
  const copies = listed.value
  const copy = day == null ? copies[0] : copies.find((c) => c.day === day)
  // No copy (or none on that day): there is nothing to restore.
  if (copy == null) return { ok: false, error: 'NO_BACKUP' }

  const downloaded = await downloadCopy(keys, copy.day)
  if (!downloaded.ok) return { ok: false, error: downloaded.error === 'UPDATE_GRIT' ? 'UPDATE_GRIT' : 'UNREACHABLE' }

  // The newest copy cannot be opened: the older ones may still be.
  const unopenable = (error: 'CORRUPT' | 'TOO_NEW') => (day == null ? { ok: false as const, error, copies } : { ok: false as const, error })
  let text: string
  try {
    text = await open(keys, downloaded.value)
  } catch {
    // A CloudDecryptError: not locked with this code, or damaged.
    return unopenable('CORRUPT')
  }
  const decoded = decodeBackup(text)
  if (!decoded.ok) return unopenable(decoded.kind === 'TOO_NEW' ? 'TOO_NEW' : 'CORRUPT')
  return { ok: true, found: { code, keys, copies, copy, file: decoded.file, text } }
}

/**
 * Called once `restoreBackup` has restored `found`: this phone now backs up with that code. It claims the code before
 * its first upload, and uploads the restored log once under this device. The forced run is started, not awaited.
 */
export async function adoptRestoredCode(db: GritDb, found: FoundBackup, nowMs: number): Promise<void> {
  await ensureCode(db) // the device id, when this phone has none yet
  const adopted = {
    code: found.code,
    takeoverPending: true,
    codeSaved: true,
    screenSeen: true,
    takenOver: false,
    lastHash: null,
    lastSuccessAt: found.copy.savedAt,
    pendingSince: null,
  }
  // A run that started before the restore would write its answer over the adopted code: let it finish first, and any
  // run that starts meanwhile. The write is made in the same turn as the check that found none, so no run (a page-hide
  // upload, say) can start in between under the old code. One asked for while the write goes in is waited for, and the
  // write made again after it.
  for (;;) {
    const busy = uploadInFlight(db)
    if (busy != null) {
      await busy.catch(() => undefined)
      continue
    }
    await writeCloudState(db, adopted)
    const after = uploadInFlight(db)
    if (after == null) break
    await after.catch(() => undefined)
  }
  void maybeUpload(db, { force: true, nowMs })
}
