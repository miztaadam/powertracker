import { useState } from 'react'
import { grit } from '../../domain'
import { PrimaryButton, QuietButton, SecondaryButton } from '../../ui/components/Button'
import { Dialog } from '../../ui/components/Dialog'
import './cloud.css'

/*
 * The cloud backup's code screen (1.31): at the first launch, after another phone took the code over, and from
 * "Show code" on Today and "Show recovery code" in Settings. A `Dialog`, so Back and Escape close it as they close any
 * other. The words are the Android app's own (docs/exec-plans/2026-12-04-cloud-backup.md, "Global Constraints").
 */

export const CODE_TITLE = 'Your cloud backup is on'
export const CODE_BODY = "Grit backs up your log, locked with this code. You'll need it on a new phone."
export const TAKEN_OVER_LEAD = 'Your backup code was used to restore another phone. This phone now backs up with a new code.'
export const SAVE_CODE = 'Save code…'
export const SAVED_IT = "I've saved it"
export const CODE_COPIED = 'Code copied.'
const COPY_FAILED = "Couldn't copy the code."

/** What the share sheet is given: "My Grit backup code: GRIT-…". */
export const shareText = (code: string) => `My Grit backup code: ${grit.recoveryCodeDisplay(code)}`

/**
 * Hands the text to the share sheet (Notes, a password manager, a message to oneself); where there is none, copies it.
 * 'cancelled' means the share sheet was closed without a choice.
 */
async function saveText(text: string): Promise<'shared' | 'cancelled' | 'copied' | 'failed'> {
  if (typeof navigator.share === 'function') {
    try {
      await navigator.share({ text })
      return 'shared'
    } catch (e) {
      if (e instanceof DOMException && e.name === 'AbortError') return 'cancelled'
      // Sharing was refused (for example the tap was too long ago): copy instead.
    }
  }
  try {
    await navigator.clipboard.writeText(text)
    return 'copied'
  } catch {
    return 'failed'
  }
}

/**
 * The shown code in two halves that each stay whole: on a phone it breaks once, between them, and never leaves one
 * group on a line of its own. Copied, it is one piece of text.
 */
function CodeText({ shown }: { shown: string }) {
  const cut = shown.indexOf('-', shown.length / 2 - 3) + 1
  return (
    <>
      <span className="cloud-code-half">{shown.slice(0, cut)}</span>
      <span className="cloud-code-half">{shown.slice(cut)}</span>
    </>
  )
}

export type CodeDialogProps = {
  /** The normalized code; shown as `GRIT-XXXXX-…`. */
  code: string
  /** Leads with the takeover line. */
  takenOver: boolean
  /** "I've saved it". */
  onSaved: () => void
  /** Escape, Back or a tap outside: the screen was seen, the code not saved. */
  onDismiss: () => void
  /** "Restore from it", offered at launch. Without it the line is not shown. */
  onRestore?: () => void
}

export function CodeDialog({ code, takenOver, onSaved, onDismiss, onRestore }: CodeDialogProps) {
  // What "Save code…" did, when the dialog has something to say about it (the share sheet speaks for itself).
  const [note, setNote] = useState<string | null>(null)
  const save = () => {
    setNote(null)
    void saveText(shareText(code)).then((result) => {
      if (result === 'copied') setNote(CODE_COPIED)
      else if (result === 'failed') setNote(COPY_FAILED)
    })
  }
  return (
    <Dialog
      open
      title={CODE_TITLE}
      onDismiss={onDismiss}
      actions={
        <>
          <SecondaryButton text={SAVE_CODE} onClick={save} compact />
          <PrimaryButton text={SAVED_IT} onClick={onSaved} compact />
          {/* Under the buttons, on a line of its own: the way in for someone who already has a backup. */}
          {onRestore != null && (
            <p className="cloud-restore-line body-medium">
              <span>Have a code from another phone?</span>
              <QuietButton text="Restore from it" onClick={onRestore} />
            </p>
          )}
        </>
      }
    >
      {takenOver && <p className="cloud-lead">{TAKEN_OVER_LEAD}</p>}
      <p>{CODE_BODY}</p>
      <p className="cloud-code title-medium" data-testid="cloud-code">
        <CodeText shown={grit.recoveryCodeDisplay(code)} />
      </p>
      {note != null && (
        <p className="gr-dialog-note" role="status">
          {note}
        </p>
      )}
    </Dialog>
  )
}
