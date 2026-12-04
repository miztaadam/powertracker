import { useEffect, useState } from 'react'
import { ensureCode } from '../../cloud/state'
import { maybeUpload } from '../../cloud/uploader'
import type { GritDb } from '../../db/db'
import { useCloudBackup } from '../../state/useCloudBackup'
import { CodeDialog } from './CodeDialog'
import { RestoreFromCloudDialog } from './RestoreFromCloudDialog'

/**
 * The cloud backup while Grit is open (1.31), inside the lock, so it starts only once the lock is open. It uploads when
 * the app opens and when the page is hidden (each at most once an hour), and shows the code screen at launch only, while
 * the screen has not been seen. A new code made in use (another phone took this one over) waits for the next launch:
 * nothing here opens a dialog or interrupts logging. "Restore from it" on that screen opens the restore in its place.
 * `onSettled` is called once the launch's code screen is answered, or was not needed, or the state could not be read:
 * the guide's first-launch gate decides only after it. Nothing here shows a failure.
 */
export function CloudLaunch({ db, onSettled }: { db: GritDb; onSettled: () => void }) {
  const cloud = useCloudBackup(db)
  // The code screen's code and lead, as read at launch: what a later upload writes does not change the screen.
  const [phase, setPhase] = useState<{ step: 'reading' | 'restore' | 'idle' } | { step: 'code'; code: string; takenOver: boolean }>({
    step: 'reading',
  })

  useEffect(() => {
    let stale = false
    // The code and the device id are made here once; the launch decides from what that wrote. A failed read settles as
    // idle, so the guide's gate does not wait for ever.
    ensureCode(db)
      .then((state) => (state.on && !state.screenSeen && state.code != null ? { code: state.code, takenOver: state.takenOver } : null))
      .catch(() => null)
      .then((show) => {
        if (stale) return
        setPhase(show ? { step: 'code', ...show } : { step: 'idle' })
        if (!show) onSettled()
      })
      .catch(() => {})
    return () => {
      stale = true
    }
  }, [db, onSettled])

  useEffect(() => {
    void maybeUpload(db, { force: false, nowMs: Date.now() })
    const onHidden = () => {
      // The page may go away with its upload under way: this one asks for a request that outlives it.
      if (document.visibilityState === 'hidden') void maybeUpload(db, { force: false, nowMs: Date.now(), pageHidden: true })
    }
    document.addEventListener('visibilitychange', onHidden)
    return () => document.removeEventListener('visibilitychange', onHidden)
  }, [db])

  const leave = (next: 'restore' | 'idle', mark: () => Promise<void>) => {
    setPhase({ step: next })
    void mark().catch(() => {})
    if (next === 'idle') onSettled()
  }
  if (phase.step === 'code')
    return (
      <CodeDialog
        code={phase.code}
        takenOver={phase.takenOver}
        onSaved={() => leave('idle', cloud.markSaved)}
        onDismiss={() => leave('idle', cloud.markScreenSeen)}
        onRestore={() => leave('restore', cloud.markScreenSeen)}
      />
    )
  if (phase.step === 'restore')
    return (
      <RestoreFromCloudDialog
        db={db}
        onClose={() => {
          setPhase({ step: 'idle' })
          onSettled()
        }}
      />
    )
  return null
}
