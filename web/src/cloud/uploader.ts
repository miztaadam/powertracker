import { encodeBackup, exportBackup } from '../backup/backup'
import type { GritDb } from '../db/db'
import { grit } from '../domain'
import { isNewUser } from '../screens/guide/guideSeen'
import { takeOver, uploadCopy } from './api'
import { contentHash, deriveKeys, seal } from './crypto'
import { cloudDisabled, ensureCode, readCloudState, startNewCode, writeCloudState } from './state'

/*
 * Uploads the log when it has changed, in the order of docs/exec-plans/2026-12-04-cloud-backup.md, "Client upload
 * order". A failure never throws: it is kept in the state, for the Settings line and the 7-day card.
 */

export type UploadOutcome = 'disabled' | 'off' | 'empty' | 'unchanged' | 'throttled' | 'uploaded' | 'failed' | 'takenOver' | 'updateNeeded'

/** The run in progress for each database: a call made while one runs gets that run's result. */
const running = new WeakMap<GritDb, { promise: Promise<UploadOutcome>; force: boolean }>()
/** A forced run waiting for an unforced one to finish, for each database: forced callers meanwhile share it. */
const forcedNext = new WeakMap<GritDb, Promise<UploadOutcome>>()

/**
 * `pageHidden`: asked for as the page is hidden, so the upload asks for a request that may outlive the page (when the
 * log is small enough; see `uploadCopy`).
 */
export type UploadOptions = { force: boolean; nowMs: number; pageHidden?: boolean }

export function maybeUpload(db: GritDb, opts: UploadOptions): Promise<UploadOutcome> {
  const current = running.get(db)
  if (current == null) return start(db, opts)
  if (!opts.force || current.force) return current.promise
  // A forced call (a finished session, Try now) is not lost in an unforced run that may be throttled: it runs after.
  const waiting = forcedNext.get(db)
  if (waiting) return waiting
  const next = current.promise.then(() => {
    forcedNext.delete(db)
    return maybeUpload(db, opts)
  })
  forcedNext.set(db, next)
  return next
}

function start(db: GritDb, opts: UploadOptions): Promise<UploadOutcome> {
  const promise = upload(db, opts)
    .catch((): UploadOutcome => 'failed')
    .finally(() => running.delete(db))
  running.set(db, { promise, force: opts.force })
  return promise
}

/** What is still to run for `db`, if anything (for tests, and for callers that must wait for it). */
export function uploadInFlight(db: GritDb): Promise<UploadOutcome> | null {
  return forcedNext.get(db) ?? running.get(db)?.promise ?? null
}

async function upload(db: GritDb, { force, nowMs, pageHidden = false }: UploadOptions): Promise<UploadOutcome> {
  if (cloudDisabled()) return 'disabled'
  if (!(await readCloudState(db)).on) return 'off'
  const state = await ensureCode(db)
  const keys = await deriveKeys(state.code!)
  const device = state.device!
  const markPending = () => writeCloudState(db, { pendingSince: state.pendingSince ?? nowMs })

  // A restored phone claims the code first, so its upload is not refused as another phone's.
  if (state.takeoverPending) {
    const claimed = await takeOver(keys, device)
    // NOT_FOUND: the backup was deleted since the restore. There is nothing to claim; the upload below makes it
    // again, with this device as its current one.
    if (!claimed.ok && claimed.error !== 'NOT_FOUND') {
      await markPending()
      if (claimed.error === 'UPDATE_GRIT') {
        await writeCloudState(db, { updateNeeded: true })
        return 'updateNeeded'
      }
      return 'failed'
    }
    await writeCloudState(db, { takeoverPending: false })
  }

  // Nothing to back up: nothing is due either, so no 7-day card.
  if (await isNewUser(db)) {
    await writeCloudState(db, { pendingSince: null })
    return 'empty'
  }

  const file = await exportBackup(db, nowMs)
  const hash = await contentHash(encodeBackup({ ...file, exportedAt: 0 }))
  // Unchanged, and saved within the last 180 days: nothing to send. A phone whose log never changes still sends it
  // after that, so the server's clean-up (730 days without an upload) never deletes a backup that is in use.
  if (hash === state.lastHash && !grit.cloudRefreshDue(state.lastSuccessAt, nowMs)) {
    await writeCloudState(db, { pendingSince: null })
    return 'unchanged'
  }

  await markPending()
  if (!grit.cloudUploadNow(force, state.lastAttemptAt, nowMs)) return 'throttled'

  await writeCloudState(db, { lastAttemptAt: nowMs })
  const answer = await uploadCopy(keys, device, await seal(keys, encodeBackup(file)), { keepalive: pageHidden })
  if (answer.ok) {
    await writeCloudState(db, { lastHash: hash, lastSuccessAt: answer.value.savedAt, pendingSince: null, updateNeeded: false })
    return 'uploaded'
  }
  switch (answer.error) {
    case 'TAKEN_OVER':
      await startNewCode(db, nowMs, true)
      return 'takenOver'
    case 'UPDATE_GRIT':
      await writeCloudState(db, { updateNeeded: true })
      return 'updateNeeded'
    default:
      return 'failed'
  }
}
