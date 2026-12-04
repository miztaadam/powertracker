import { useRef, useState } from 'react'
import { ensureCode } from '../../cloud/state'
import type { GritDb } from '../../db/db'
import { useCloudBackup } from '../../state/useCloudBackup'
import { PrimaryButton, QuietButton, SecondaryButton } from '../../ui/components/Button'
import { Card } from '../../ui/components/Card'
import { Dialog } from '../../ui/components/Dialog'
import { DownloadIcon, LockOpenIcon } from '../../ui/components/icons'
import { Switch } from '../../ui/components/Switch'
import { CodeDialog } from '../cloud/CodeDialog'
import { RestoreFromCloudDialog } from '../cloud/RestoreFromCloudDialog'
import { BACKUP_RESTORED } from './BackupCard'
import './settings.css'

export type CloudBackupCardProps = {
  db: GritDb
  /** The real clock in milliseconds. */
  now?: () => number
  /** One line for the snackbar. */
  onMessage: (text: string) => void
}

export const AUTO_BACKUP = 'Back up automatically'
const ASK_DELETE = 'Also delete your backups from the server?'
const UNREACHABLE = "Couldn't reach the backup. Check your connection and try again."

/**
 * Settings' "Cloud backup" section (1.31): when the log was last saved, the recovery code, a restore from a code, and
 * the switch. A failed upload shows only on the status line; nothing here asks about it.
 */
export function CloudBackupCard({ db, now = Date.now, onMessage }: CloudBackupCardProps) {
  const cloud = useCloudBackup(db, now)
  const [open, setOpen] = useState<'code' | 'restore' | 'askDelete' | null>(null)
  // One change of the switch at a time.
  const switching = useRef(false)
  const on = cloud.state?.on ?? true

  const setOn = (value: boolean, deleteFromServer: boolean) => {
    if (switching.current) return
    switching.current = true
    void cloud
      .setOn(value, deleteFromServer)
      .then((result) => {
        if (result === 'unreachable') onMessage(UNREACHABLE)
      })
      .catch(() => onMessage("Couldn't save — try again."))
      .finally(() => {
        switching.current = false
      })
  }

  const showCode = () => {
    // A phone whose code the tests' seam kept from being made gets it now.
    void ensureCode(db)
      .then(() => setOpen('code'))
      .catch(() => {})
  }

  const code = cloud.state?.code
  return (
    <>
      <Card>
        <p className="settings-text body-medium" data-testid="cloud-status">
          {cloud.lastSavedLine}
        </p>
        <SecondaryButton text="Show recovery code" onClick={showCode} icon={<LockOpenIcon />} />
        <SecondaryButton text="Restore from cloud backup" onClick={() => setOpen('restore')} icon={<DownloadIcon />} />
      </Card>
      <Card contentPadding={0} spacing={0} className="settings-group">
        <label className="settings-row">
          <span className="settings-label">
            <span className="title-medium">{AUTO_BACKUP}</span>
          </span>
          <Switch label={AUTO_BACKUP} checked={on} onChange={(value) => (value ? setOn(true, false) : setOpen('askDelete'))} />
        </label>
      </Card>

      {open === 'code' && code != null && (
        <CodeDialog
          code={code}
          takenOver={cloud.state?.takenOver ?? false}
          onSaved={() => {
            setOpen(null)
            void cloud.markSaved().catch(() => {})
          }}
          onDismiss={() => {
            setOpen(null)
            void cloud.markScreenSeen().catch(() => {})
          }}
        />
      )}
      {open === 'restore' && (
        <RestoreFromCloudDialog
          db={db}
          now={now}
          onClose={(outcome) => {
            setOpen(null)
            if (outcome === 'restored') onMessage(BACKUP_RESTORED)
          }}
        />
      )}
      {open === 'askDelete' && (
        <Dialog
          open
          title={ASK_DELETE}
          // Dismissed without an answer, the switch stays on.
          onDismiss={() => setOpen(null)}
          actions={
            <>
              <QuietButton
                text="Keep them"
                onClick={() => {
                  setOpen(null)
                  setOn(false, false)
                }}
              />
              <PrimaryButton
                text="Delete them"
                onClick={() => {
                  setOpen(null)
                  setOn(false, true)
                }}
                compact
              />
            </>
          }
        />
      )}
    </>
  )
}
