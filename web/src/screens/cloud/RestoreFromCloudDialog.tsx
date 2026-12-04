import { useRef, useState } from 'react'
import type { CopyInfo } from '../../cloud/api'
import { adoptRestoredCode, findBackup, type FindError, type FoundBackup } from '../../cloud/restoreFromCloud'
import type { GritDb } from '../../db/db'
import { grit } from '../../domain'
import { isNewUser } from '../guide/guideSeen'
import { clockTime } from '../../state/useCloudBackup'
import { PrimaryButton, QuietButton, SecondaryButton } from '../../ui/components/Button'
import { Dialog } from '../../ui/components/Dialog'
import { TextField } from '../../ui/components/TextField'
import { pendingRestoreOf, RESTORE_FAILED, RestoreQuestion, runRestore, type PendingRestore } from '../settings/BackupCard'
import './cloud.css'

/*
 * Restoring a log from its recovery code (1.31), from the code screen at launch and from Settings. The code finds the
 * backup and its summary; Restore is the file restore's own (the plan warning, "Replace all data?" when there is a log,
 * the safety copy). Only once that restore has succeeded does this phone take the code over; a Cancel, a refusal or a
 * failure changes nothing of the cloud backup.
 */

export const RESTORE_TITLE = 'Restore from cloud backup'

const FIND_ERRORS: Record<FindError, string> = {
  NO_BACKUP: 'No backup found for this code. Check it and try again.',
  // A copy this code does not open: as good as no backup for it.
  CORRUPT: 'No backup found for this code. Check it and try again.',
  UNREACHABLE: "Couldn't reach the backup. Check your connection and try again.",
  UPDATE_GRIT: 'Update Grit to restore this backup.',
  TOO_NEW: 'Update Grit to restore this backup.',
}

/** The newest copy could not be opened, and older ones are offered in its place. */
const NEWEST_UNOPENABLE: Record<'CORRUPT' | 'TOO_NEW', string> = {
  CORRUPT: "The newest copy can't be opened. Choose an older one.",
  TOO_NEW: 'Update Grit to restore this backup.',
}

const mediumDate = (ms: number) => new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' }).format(new Date(ms))

/** "1 Dec 2026, 18:04": when a copy was saved. */
export const copyLabel = (copy: CopyInfo) => `${mediumDate(copy.savedAt)}, ${clockTime(copy.savedAt)}`

type Step =
  | { kind: 'code' }
  | { kind: 'summary'; found: FoundBackup }
  /** The copies to choose from, found with `code`. */
  | { kind: 'copies'; code: string; copies: CopyInfo[] }
  | { kind: 'question'; found: FoundBackup; pending: PendingRestore }

export type RestoreFromCloudDialogProps = {
  db: GritDb
  /** Closed: 'restored' once the log was restored and the code taken over, 'closed' any other way. */
  onClose: (outcome: 'restored' | 'closed') => void
  /** The real clock in milliseconds. */
  now?: () => number
}

/** Shown while it is mounted. One dialog at a time: the restore's question takes this one's place. */
export function RestoreFromCloudDialog({ db, onClose, now = Date.now }: RestoreFromCloudDialogProps) {
  const [step, setStep] = useState<Step>({ kind: 'code' })
  const [input, setInput] = useState('')
  const [error, setError] = useState<string | null>(null)
  // One request or restore at a time: a second tap meanwhile does nothing.
  const running = useRef(false)
  const [busy, setBusy] = useState(false)
  const close = () => onClose('closed')

  const work = (task: () => Promise<void>) => {
    if (running.current) return
    running.current = true
    setBusy(true)
    setError(null)
    void task()
      .catch(() => setError(RESTORE_FAILED))
      .finally(() => {
        running.current = false
        setBusy(false)
      })
  }

  /** The copy saved on `day` (the newest without one), then its summary. */
  const find = (code: string, day?: string) =>
    work(async () => {
      const result = await findBackup(code, day)
      if (result.ok) return setStep({ kind: 'summary', found: result.found })
      // The newest copy cannot be opened: the older ones are offered instead.
      const older = result.copies?.slice(1) ?? []
      if ((result.error === 'CORRUPT' || result.error === 'TOO_NEW') && older.length > 0) {
        setStep({ kind: 'copies', code, copies: older })
        return setError(NEWEST_UNOPENABLE[result.error])
      }
      setError(FIND_ERRORS[result.error])
    })

  const restoreNow = async (found: FoundBackup, pending: PendingRestore) => {
    const result = await runRestore(db, pending)
    if (result === 'askAgain') return setStep({ kind: 'question', found, pending: { ...pending, noSafetyCopy: true } })
    if (result === 'failed') {
      setStep({ kind: 'summary', found })
      return setError(RESTORE_FAILED)
    }
    // Restored: from here this phone backs up under the code. Its first upload claims it.
    await adoptRestoredCode(db, found, now()).catch(() => {})
    onClose('restored')
  }

  const offer = (found: FoundBackup) =>
    work(async () => {
      const pending = await pendingRestoreOf(db, found.file, `the backup from ${copyLabel(found.copy)}`)
      // A phone with nothing logged has nothing to lose: no question, unless it has a plan the backup would remove.
      if ((pending.plansLost ?? []).length === 0 && (await isNewUser(db))) return restoreNow(found, pending)
      setStep({ kind: 'question', found, pending })
    })

  if (step.kind === 'question')
    return <RestoreQuestion pending={step.pending} onCancel={close} onConfirm={() => work(() => restoreNow(step.found, step.pending))} />

  const note = error != null && step.kind !== 'code' && (
    <p className="gr-dialog-note" role="status">
      {error}
    </p>
  )
  return (
    <Dialog
      open
      title={RESTORE_TITLE}
      onDismiss={close}
      actions={
        step.kind === 'code' ? (
          <>
            <QuietButton text="Cancel" onClick={close} />
            <PrimaryButton text="Find backup" onClick={() => find(input)} enabled={!busy} compact />
          </>
        ) : step.kind === 'summary' ? (
          <>
            {step.found.copies.length > 1 && <QuietButton text="Choose an older copy" onClick={() => setStep({ kind: 'copies', code: step.found.code, copies: step.found.copies })} />}
            <PrimaryButton text="Restore" onClick={() => offer(step.found)} enabled={!busy} compact />
          </>
        ) : undefined
      }
    >
      {step.kind === 'code' && <TextField label="Recovery code" value={input} onChange={setInput} placeholder="GRIT-XXXXX-XXXXX-XXXXX-XXXXX-XXXXX" error={error ?? undefined} autoFocus />}
      {step.kind === 'summary' && (
        <p className="cloud-summary">
          Backup from {copyLabel(step.found.copy)} · {grit.cloudWorkoutsText(step.found.file.sessions.length)}
        </p>
      )}
      {step.kind === 'copies' && (
        <ul className="cloud-copies" aria-label="Copies">
          {step.copies.map((copy) => (
            <li key={copy.day}>
              <SecondaryButton text={copyLabel(copy)} onClick={() => find(step.code, copy.day)} enabled={!busy} />
            </li>
          ))}
        </ul>
      )}
      {note}
    </Dialog>
  )
}
