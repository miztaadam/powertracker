import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { newCode } from '../../cloud/crypto'
import { ensureCode, readCloudState, writeCloudState } from '../../cloud/state'
import type { GritDb } from '../../db/db'
import { grit } from '../../domain'
import { useCloudBackup } from '../../state/useCloudBackup'
import { cloudOn, settleUploads } from '../../test/cloudServer'
import { TODAY, todayFixture } from '../../test/todayFixture'
import { CloudCards } from './CloudCards'
import { CodeDialog, CODE_COPIED, SAVE_CODE, SAVED_IT, TAKEN_OVER_LEAD } from './CodeDialog'

let fx: ReturnType<typeof todayFixture>
let db: GritDb
const NOW = new Date(`${TODAY}T18:04:00`).getTime()

const setNavigator = (values: Record<string, unknown>) => {
  for (const [key, value] of Object.entries(values)) Object.defineProperty(navigator, key, { value, configurable: true })
}

beforeEach(async () => {
  cloudOn()
  fx = todayFixture()
  db = await fx.open()
})
afterEach(async () => {
  cleanup()
  await settleUploads(db)
  await fx.dispose()
  setNavigator({ share: undefined, clipboard: undefined })
  vi.unstubAllGlobals()
})

/** The code dialog as the app opens it: closing it any way marks the screen seen, "I've saved it" the code saved. */
function Harness({ onClosed }: { onClosed: () => void }) {
  const cloud = useCloudBackup(db, () => NOW)
  const code = cloud.state?.code
  if (code == null) return null
  return (
    <CodeDialog
      code={code}
      takenOver={cloud.state?.takenOver ?? false}
      onSaved={() => void cloud.markSaved().then(onClosed)}
      onDismiss={() => void cloud.markScreenSeen().then(onClosed)}
    />
  )
}

describe('the code dialog', () => {
  it('codeDialog_saveCode_sharesText', async () => {
    const code = newCode()
    const share = vi.fn(async () => {})
    setNavigator({ share })
    render(<CodeDialog code={code} takenOver={false} onSaved={() => {}} onDismiss={() => {}} />)
    const shown = grit.recoveryCodeDisplay(code)
    expect(screen.getByRole('dialog', { name: 'Your cloud backup is on' })).toBeInTheDocument()
    expect(screen.getByText("Grit backs up your log, locked with this code. You'll need it on a new phone.")).toBeInTheDocument()
    expect(screen.getByTestId('cloud-code')).toHaveTextContent(shown)
    await userEvent.click(screen.getByRole('button', { name: SAVE_CODE }))
    expect(share).toHaveBeenCalledWith({ text: `My Grit backup code: ${shown}` })
    expect(screen.queryByText(CODE_COPIED)).toBeNull()
    cleanup()

    // No share sheet (a desktop browser): the text is copied, and the dialog says so.
    const writeText = vi.fn(async () => {})
    setNavigator({ share: undefined, clipboard: { writeText } })
    render(<CodeDialog code={code} takenOver={false} onSaved={() => {}} onDismiss={() => {}} />)
    await userEvent.click(screen.getByRole('button', { name: SAVE_CODE }))
    expect(writeText).toHaveBeenCalledWith(`My Grit backup code: ${shown}`)
    expect(await screen.findByText(CODE_COPIED)).toBeInTheDocument()
  })

  it('codeDialog_saved_hidesCard', async () => {
    await ensureCode(db)
    // Closed without "I've saved it" at launch: the card asks for the code to be saved.
    await writeCloudState(db, { screenSeen: true })
    render(<CloudCards db={db} today={TODAY} now={() => NOW} />)
    expect(await screen.findByText("Save your backup code. You'll need it on a new phone.")).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Show code' }))
    await userEvent.click(await screen.findByRole('button', { name: SAVED_IT }))
    await waitFor(() => expect(screen.queryByText("Save your backup code. You'll need it on a new phone.")).toBeNull())
    expect(screen.queryByRole('dialog')).toBeNull()
    expect((await readCloudState(db)).codeSaved).toBe(true)
  })

  it('codeDialog_escape_marksSeenNotSaved', async () => {
    await ensureCode(db)
    const closed = vi.fn()
    render(<Harness onClosed={closed} />)
    await screen.findByRole('dialog', { name: 'Your cloud backup is on' })
    await userEvent.keyboard('{Escape}')
    await waitFor(() => expect(closed).toHaveBeenCalledOnce())
    const state = await readCloudState(db)
    expect(state.screenSeen).toBe(true)
    expect(state.codeSaved).toBe(false)
  })

  it('codeDialog_takenOver_showsLead', async () => {
    await ensureCode(db)
    await writeCloudState(db, { takenOver: true })
    const closed = vi.fn()
    render(<Harness onClosed={closed} />)
    expect(await screen.findByText(TAKEN_OVER_LEAD)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: SAVED_IT }))
    await waitFor(() => expect(closed).toHaveBeenCalledOnce())
    // Shown once: the lead is not on the code the next time it is shown.
    expect((await readCloudState(db)).takenOver).toBe(false)
    cleanup()
    render(<CodeDialog code={newCode()} takenOver={false} onSaved={() => {}} onDismiss={() => {}} />)
    expect(screen.queryByText(TAKEN_OVER_LEAD)).toBeNull()
  })
})
