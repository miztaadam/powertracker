import { liveQuery } from 'dexie'
import { useCallback, useEffect, useState } from 'react'
import { deleteAll, takeOver } from '../cloud/api'
import { deriveKeys } from '../cloud/crypto'
import { cloudDisabled, ensureCode, readCloudState, startNewCode, writeCloudState, type CloudState } from '../cloud/state'
import { maybeUpload, uploadInFlight, type UploadOutcome } from '../cloud/uploader'
import type { GritDb } from '../db/db'
import { grit } from '../domain'
import { daysBetween } from './isoDate'

/*
 * The cloud backup as the screens see it (1.31): its state on this phone, followed live, when its Today cards are due,
 * the Settings status line, and what the screens can do with it. Nothing here throws on a failed request: the state
 * keeps the outcome for the line and the cards.
 */

export type CloudBackup = {
  /** Null until read. */
  state: CloudState | null
  /** "Save your backup code…": the code screen was closed without "I've saved it". */
  saveCodeCardDue: boolean
  /** "Your log hasn't been backed up for 7 days." */
  failingCardDue: boolean
  /** The Settings status line: "Last saved today, 18:04", "Not saved yet", "Update Grit to keep backing up"… */
  lastSavedLine: string
  /** An upload now, whatever the hour's limit (Try now). */
  tryNow(): Promise<UploadOutcome>
  /** "I've saved it": the code is saved, and the code screen seen. */
  markSaved(): Promise<void>
  /** The code screen closed any other way: seen, not saved. */
  markScreenSeen(): Promise<void>
  /**
   * The "Back up automatically" switch. Off with `deleteFromServer` deletes every copy first, and stays on when the
   * server cannot be reached. On resumes under the same code, with an upload at once.
   */
  setOn(on: boolean, deleteFromServer: boolean): Promise<'ok' | 'unreachable'>
}

export const UPDATE_GRIT_LINE = 'Update Grit to keep backing up'

/** The device's calendar date of `ms`, `YYYY-MM-DD`. */
function localDate(ms: number): string {
  const d = new Date(ms)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

/** `HH:mm` on the device's clock, 24-hour whatever the locale, as on Android. */
export function clockTime(ms: number): string {
  const d = new Date(ms)
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

/** The Settings status line for `state` at `nowMs`. */
export function lastSavedLine(state: CloudState | null, nowMs: number): string {
  if (state?.updateNeeded === true) return UPDATE_GRIT_LINE
  const at = state?.lastSuccessAt ?? null
  if (at == null) return grit.cloudLastSavedLine(null, '')
  return grit.cloudLastSavedLine(daysBetween(localDate(at), localDate(nowMs)), clockTime(at))
}

export function useCloudBackup(db: GritDb, now: () => number = Date.now): CloudBackup {
  const [state, setState] = useState<CloudState | null>(null)
  useEffect(() => {
    // A failed read shows as nothing saved and no card; the screens' own reads report a broken database.
    const subscription = liveQuery(() => readCloudState(db)).subscribe({ next: setState, error: () => setState(null) })
    return () => subscription.unsubscribe()
  }, [db])

  const tryNow = useCallback(() => maybeUpload(db, { force: true, nowMs: now() }), [db, now])
  // Closing the code screen also drops the takeover lead: it is said once.
  const markSaved = useCallback(() => writeCloudState(db, { codeSaved: true, screenSeen: true, takenOver: false }), [db])
  const markScreenSeen = useCallback(() => writeCloudState(db, { screenSeen: true, takenOver: false }), [db])
  const setOn = useCallback(
    async (on: boolean, deleteFromServer: boolean): Promise<'ok' | 'unreachable'> => {
      if (on) {
        const current = await readCloudState(db)
        await writeCloudState(db, { on: true, pendingSince: current.pendingSince ?? now() })
        void maybeUpload(db, { force: true, nowMs: now() })
        return 'ok'
      }
      // Off first, so that no new upload starts.
      await writeCloudState(db, { on: false })
      if (!deleteFromServer) return 'ok'
      // An upload already under way would put a copy back straight after the delete: let it finish first.
      while (uploadInFlight(db)) await uploadInFlight(db)?.catch(() => undefined)
      // Read after that upload: it may have changed the code.
      const { code, device, takeoverPending } = await ensureCode(db)
      const keys = await deriveKeys(code!)
      const nothingLeft = () => writeCloudState(db, { lastHash: null, lastSuccessAt: null, pendingSince: null })
      const backOn = async () => {
        await writeCloudState(db, { on: true })
        return 'unreachable' as const
      }
      // A phone that restored with the code and has not claimed it yet claims it first: the server lets only the phone
      // that holds the backup delete it, and the phone it came from would then lose its code for nothing.
      if (takeoverPending) {
        const claimed = await takeOver(keys, device!)
        // NOT_FOUND: the backup is already gone, so there is nothing to delete.
        if (!claimed.ok && claimed.error !== 'NOT_FOUND') return backOn()
        await writeCloudState(db, { takeoverPending: false })
        if (!claimed.ok) {
          await nothingLeft()
          return 'ok'
        }
      }
      const deleted = await deleteAll(keys, device!)
      if (!deleted.ok && deleted.error === 'TAKEN_OVER') {
        // Another phone took the code over: its backup stays, and nothing of this phone's is on the server. This phone
        // gets a new code, shown at a later launch, as when an upload is refused. The switch stays off.
        await startNewCode(db, now(), true)
        await nothingLeft()
        return 'ok'
      }
      // NOT_FOUND: nothing was ever uploaded under this code, so there is nothing to delete. Anything else: the copies
      // may still be there, so the switch goes back on.
      if (!deleted.ok && deleted.error !== 'NOT_FOUND') return backOn()
      // Nothing is left on the server: turned back on, the log goes up again rather than count as unchanged.
      await nothingLeft()
      return 'ok'
    },
    [db, now],
  )

  // With the tests' seam set, the cloud backup is out of the way: no card.
  const live = state != null && !cloudDisabled()
  return {
    state,
    saveCodeCardDue: live && grit.cloudSaveCodeCardDue(state.on, state.screenSeen, state.codeSaved),
    failingCardDue: live && grit.cloudFailingCardDue(state.on, state.pendingSince, now()),
    lastSavedLine: lastSavedLine(state, now()),
    tryNow,
    markSaved,
    markScreenSeen,
    setOn,
  }
}
