import { useState } from 'react'
import type { GritDb } from '../../db/db'
import { useCloudBackup } from '../../state/useCloudBackup'
import { AdviceCard } from '../../ui/components/AdviceCard'
import { InfoIcon, WarningAmberIcon } from '../../ui/components/icons'
import { exportBackupFile } from '../settings/BackupCard'
import { CodeDialog } from './CodeDialog'

export type CloudCardsProps = {
  db: GritDb
  /** The real clock's date, `YYYY-MM-DD`, for the backup file's name. */
  today: string
  /** The real clock in milliseconds. */
  now?: () => number
}

const TAG = 'Cloud backup'
export const SAVE_CODE_CARD = "Save your backup code. You'll need it on a new phone."
export const FAILING_CARD = "Your log hasn't been backed up for 7 days."

/**
 * The cloud backup's cards on Today (1.31): the code to save, when the code screen was closed without "I've saved it",
 * and the one failure the lifter is told about, seven days without a backup while there was something to back up.
 */
export function CloudCards({ db, today, now = Date.now }: CloudCardsProps) {
  const cloud = useCloudBackup(db, now)
  const [showCode, setShowCode] = useState(false)
  const code = cloud.state?.code
  return (
    <>
      {cloud.saveCodeCardDue && (
        <AdviceCard tone="info" icon={<InfoIcon />} tag={TAG} title={SAVE_CODE_CARD} primaryAction="Show code" onPrimary={() => setShowCode(true)} />
      )}
      {cloud.failingCardDue && (
        <AdviceCard
          tone="warning"
          icon={<WarningAmberIcon />}
          tag={TAG}
          title={FAILING_CARD}
          primaryAction="Try now"
          // A failure stays on this card, quietly: no message, no dialog.
          onPrimary={() => void cloud.tryNow()}
          secondaryAction="Export a backup file"
          onSecondary={() => void exportBackupFile(db, today, now()).catch(() => {})}
        />
      )}
      {showCode && code != null && (
        <CodeDialog
          code={code}
          takenOver={cloud.state?.takenOver ?? false}
          onSaved={() => {
            setShowCode(false)
            void cloud.markSaved().catch(() => {})
          }}
          onDismiss={() => {
            setShowCode(false)
            void cloud.markScreenSeen().catch(() => {})
          }}
        />
      )}
    </>
  )
}
