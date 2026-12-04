import { mkdirSync } from 'node:fs'
import { resolve } from 'node:path'
import { expect, test, type Page } from '@playwright/test'
import { WEDNESDAY, tabBar } from './helpers'
import { CLOUD_ON } from './storage'

// The cloud backup's screens (1.31), dark and light: the code screen at a first launch, and Settings' Cloud backup
// section. A fixed code and a fixed last backup, so two runs write the same pictures. A normal run writes them to
// test-results/screens/; UPDATE_SCREENSHOTS=1 rewrites the committed PNGs in docs/design/screens/ (web-cloud-*,
// web-settings-cloud-*). The cloud backup is on here only; no request leaves the page (an empty log is never uploaded).
const outDir = resolve(process.cwd(), process.env.UPDATE_SCREENSHOTS === '1' ? '../docs/design/screens' : 'test-results/screens')

test.use({ storageState: CLOUD_ON, serviceWorkers: 'block' })

/** A code made of the code alphabet's letters, fixed for the pictures. */
const CODE = '7KQ4M2XD9PNA3HVEW8TN5RB6C'

async function shoot(page: Page, name: string) {
  mkdirSync(outDir, { recursive: true })
  await page.evaluate(() => document.fonts.ready)
  await page.screenshot({ path: resolve(outDir, `${name}.png`), animations: 'disabled' })
}

/**
 * Opens Grit on the sample Wednesday with `rows` as its `cloud:*` state: a first load with the cloud backup kept off
 * makes the database, the rows go in, and the next load is the one shown.
 */
async function openWith(page: Page, rows: Record<string, unknown>, hash: string) {
  await page.clock.setFixedTime(WEDNESDAY)
  await page.addInitScript(() => {
    if (sessionStorage.getItem('opened') == null) {
      sessionStorage.setItem('opened', '1')
      localStorage.setItem('grit:cloud', 'off')
    } else localStorage.removeItem('grit:cloud')
  })
  await page.goto('/#/today')
  await expect(tabBar(page)).toBeVisible()
  await page.evaluate(async (rows) => {
    const db = await new Promise<IDBDatabase>((done, fail) => {
      const request = indexedDB.open('grit')
      request.onsuccess = () => done(request.result)
      request.onerror = () => fail(request.error)
    })
    await new Promise<void>((done, fail) => {
      const tx = db.transaction('meta', 'readwrite')
      for (const [field, value] of Object.entries(rows)) tx.objectStore('meta').put({ key: `cloud:${field}`, value })
      tx.oncomplete = () => done()
      tx.onerror = () => fail(tx.error)
    })
    db.close()
  }, rows)
  await page.goto(`/${hash}`)
  await page.reload()
}

for (const scheme of ['dark', 'light'] as const) {
  test(`screenshots: the code screen at a first launch (${scheme})`, async ({ page }) => {
    await page.emulateMedia({ colorScheme: scheme })
    await openWith(page, { code: CODE }, '#/today')
    const dialog = page.getByRole('dialog', { name: 'Your cloud backup is on' })
    await expect(dialog).toBeVisible()
    await expect(dialog.getByTestId('cloud-code')).toHaveText('GRIT-7KQ4M-2XD9P-NA3HV-EW8TN-5RB6C')
    await shoot(page, `web-cloud-code-${scheme}`)
  })

  test(`screenshots: Settings, Cloud backup (${scheme})`, async ({ page }) => {
    await page.emulateMedia({ colorScheme: scheme })
    // Backed up at 08:15 the same morning; the code saved.
    await openWith(page, { code: CODE, screenSeen: true, codeSaved: true, lastSuccessAt: new Date('2026-11-11T08:15:00').getTime() }, '#/settings')
    await expect(page.getByTestId('cloud-status')).toHaveText('Last saved today, 08:15')
    await expect(page.getByRole('switch', { name: 'Back up automatically' })).toBeChecked()
    // The section at the top of the screen, with the file backup's under it.
    await page.getByRole('heading', { level: 2, name: 'Cloud backup' }).evaluate((h) => h.scrollIntoView({ block: 'start' }))
    await expect(page.getByRole('heading', { level: 2, name: 'Backup file' })).toBeInViewport()
    await shoot(page, `web-settings-cloud-${scheme}`)
  })
}
