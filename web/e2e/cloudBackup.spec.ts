import { expect, test, type BrowserContext, type Page } from '@playwright/test'
import { handleBackup, type BackupOp } from '../api/_lib/backupServer'
import { memoryStore } from '../api/_lib/memoryStore'
import type { BlobStore } from '../api/_lib/store'
import { deriveKeys } from '../src/cloud/crypto'
import { GritDomain } from '../src/domain/generated/powertracker-domain.mjs'
import { WEDNESDAY, dialogListening, readAllTables, seedFlatBench, tabBar, tap } from './helpers'
import { CLOUD_ON } from './storage'

// The cloud backup (1.31) as a lifter meets it: on, which every other spec keeps off (e2e/storage.ts). The server is the
// real one (api/_lib/backupServer.ts) on a memory store, answering the page's requests here in the test, as Vercel would.
// The service worker is blocked so that every request reaches the route.
test.use({ storageState: CLOUD_ON, serviceWorkers: 'block' })

const CODE_SCREEN = 'Your cloud backup is on'
const NOW_MS = WEDNESDAY.getTime()

type Seen = { op: BackupOp; device: string | null; status: number }

/** Answers `/api/backup/<op>` for `target` from `store`; returns the requests it answered, in order. */
async function serve(target: Page | BrowserContext, store: BlobStore): Promise<Seen[]> {
  const seen: Seen[] = []
  await target.route('**/api/backup/*', async (route) => {
    const request = route.request()
    const op = new URL(request.url()).pathname.split('/').pop() as BackupOp
    const headers = await request.allHeaders()
    const forwarded = Object.fromEntries(Object.entries(headers).filter(([name]) => name.startsWith('x-grit-') || name === 'content-type'))
    const body = request.postDataBuffer()
    const answer = await handleBackup(op, new Request(`https://grit.test/api/backup/${op}`, { method: 'POST', headers: forwarded, body: body == null ? undefined : new Uint8Array(body) }), store, NOW_MS, 'preview/')
    seen.push({ op, device: headers['x-grit-device'] ?? null, status: answer.status })
    await route.fulfill({ status: answer.status, headers: Object.fromEntries(answer.headers), body: Buffer.from(await answer.arrayBuffer()) })
  })
  return seen
}

const codeScreen = (page: Page) => page.getByRole('dialog', { name: CODE_SCREEN })
const shownCode = async (page: Page) => (await codeScreen(page).getByTestId('cloud-code').textContent()) ?? ''

/** Opens Grit on the sample Wednesday on a new device: the code screen first; "I've saved it" leads to Today. */
async function firstOpen(page: Page): Promise<string> {
  await page.clock.setFixedTime(WEDNESDAY)
  await page.goto('/#/today')
  await expect(codeScreen(page)).toBeVisible()
  const code = await shownCode(page)
  expect(code).toMatch(/^GRIT(-[0-9A-HJKMNP-TV-Z]{5}){5}$/)
  await codeScreen(page).getByRole('button', { name: "I've saved it" }).click()
  await expect(codeScreen(page)).toHaveCount(0)
  await expect(tabBar(page)).toBeVisible()
  return code
}

/** A session finished: with its first planned set logged, or with nothing logged when there is no plan. */
async function finishAWorkout(page: Page, logASet = true) {
  await tap(page, 'Start session')
  if (logASet) await tap(page, 'Log set 1')
  await tap(page, 'Finish')
  await expect(page.getByRole('heading', { name: 'Session saved' })).toBeVisible()
}

/** Writes `cloud:*` rows straight into the database, as a phone would have them. */
async function putCloudState(page: Page, rows: Record<string, unknown>) {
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
}

test('firstLaunch_showsCode_thenGuideAfter', async ({ page }) => {
  // A new device with the guide's first-launch gate open, too: the code screen comes first, then the guide.
  await page.addInitScript(() => localStorage.removeItem('grit:guide'))
  await page.clock.setFixedTime(WEDNESDAY)
  await page.goto('/')
  await expect(codeScreen(page)).toBeVisible()
  await expect(codeScreen(page).getByText("Grit backs up your log, locked with this code. You'll need it on a new phone.")).toBeVisible()
  await expect(codeScreen(page).getByRole('button', { name: 'Restore from it' })).toBeVisible()
  await expect(page.getByTestId('guide')).toHaveCount(0)

  // Escape: skipped, not saved. The guide follows.
  await dialogListening(codeScreen(page))
  await page.keyboard.press('Escape')
  await expect(codeScreen(page)).toHaveCount(0)
  await expect(page.getByTestId('guide')).toBeVisible()

  // Seen: not shown again.
  await page.getByTestId('guide').getByRole('button', { name: 'Skip' }).click()
  await expect(tabBar(page)).toBeVisible()
  await page.reload()
  await expect(tabBar(page)).toBeVisible()
  await expect(codeScreen(page)).toHaveCount(0)
  // The code was not saved: Today asks for it to be.
  await expect(page.getByText("Save your backup code. You'll need it on a new phone.")).toBeVisible()
})

test('backsUpAfterFinishingAWorkout', async ({ page }) => {
  const seen = await serve(page, memoryStore())
  await firstOpen(page)
  // An empty log is never uploaded.
  await page.waitForTimeout(300)
  expect(seen).toEqual([])

  await finishAWorkout(page, false)
  await expect.poll(() => seen.map((s) => `${s.op} ${s.status}`)).toEqual(['upload 200'])
  await page.waitForTimeout(300)
  expect(seen).toHaveLength(1)

  await page.goto('/#/settings')
  await expect(page.getByTestId('cloud-status')).toHaveText('Last saved today, 09:41')
})

test('restoreFromCodeOnANewPage_takesOver_oldPageSeesNewCode', async ({ page, browser, baseURL, userAgent, viewport, isMobile, hasTouch, deviceScaleFactor }) => {
  const store = memoryStore()
  // The old phone: a log, backed up when it opens.
  const seen = await serve(page, store)
  const code = await firstOpen(page)
  await seedFlatBench(page)
  await expect.poll(() => seen.map((s) => `${s.op} ${s.status}`)).toEqual(['upload 200'])
  const oldDevice = seen[0]!.device

  // The new phone: another browser, the same server.
  const context = await browser.newContext({ baseURL, userAgent, viewport, isMobile, hasTouch, deviceScaleFactor, storageState: CLOUD_ON, serviceWorkers: 'block' })
  try {
    const fresh = await context.newPage()
    const seenFresh = await serve(fresh, store)
    await fresh.clock.setFixedTime(WEDNESDAY)
    await fresh.goto('/#/today')
    await expect(codeScreen(fresh)).toBeVisible()
    await codeScreen(fresh).getByRole('button', { name: 'Restore from it' }).click()
    const restore = fresh.getByRole('dialog', { name: 'Restore from cloud backup' })
    await restore.getByRole('textbox', { name: 'Recovery code' }).fill(code.toLowerCase())
    await restore.getByRole('button', { name: 'Find backup' }).click()
    await expect(restore.getByText(/^Backup from .+, 09:41 · 6 workouts$/)).toBeVisible()
    // Nothing logged on this phone: nothing to replace, so no question.
    await restore.getByRole('button', { name: 'Restore' }).click()
    await expect(fresh.getByRole('dialog')).toHaveCount(0)
    await expect(fresh.getByText('Wednesday · 1 exercise')).toBeVisible()
    expect((await readAllTables(fresh)).sessions).toHaveLength(6)
    // It claims the code, then backs the restored log up under itself.
    await expect.poll(() => seenFresh.map((s) => `${s.op} ${s.status}`)).toEqual(['list 200', 'download 200', 'takeover 200', 'upload 200'])
    const newDevice = seenFresh[2]!.device
    expect(newDevice).not.toBe(oldDevice)
    expect(seenFresh[3]!.device).toBe(newDevice)
    // Not walked through the code screen again: the code it typed is saved.
    await fresh.reload()
    await expect(tabBar(fresh)).toBeVisible()
    await expect(codeScreen(fresh)).toHaveCount(0)
    await expect(fresh.getByText("Save your backup code. You'll need it on a new phone.")).toHaveCount(0)
  } finally {
    await context.close()
  }

  // The old phone's next backup is refused: it makes a new code, and says nothing while the lifter is logging.
  await finishAWorkout(page)
  await expect.poll(() => seen.map((s) => `${s.op} ${s.status}`)).toEqual(['upload 200', 'upload 409'])
  await page.waitForTimeout(300)
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(page.getByRole('heading', { name: 'Session saved' })).toBeVisible()
  expect((await readAllTables(page)).sessions).toHaveLength(7)
  // The next launch shows the new code, and says why.
  await page.reload()
  await expect(codeScreen(page)).toBeVisible()
  await expect(codeScreen(page).getByText('Your backup code was used to restore another phone. This phone now backs up with a new code.')).toBeVisible()
  expect(await shownCode(page)).not.toBe(code)
})

test('noServer404_staysQuiet', async ({ page }) => {
  // No route: the test server (vite preview) answers a POST to `/api/backup/` itself, with 404 and an empty body, as
  // a host with no backup function would. That 404 is not the backup server's own (no `{"error":"NOT_FOUND"}`), so the
  // client takes it as no answer at all, as with no signal, and shows nothing.
  const answered: number[] = []
  page.on('response', (response) => {
    if (response.url().includes('/api/backup/')) answered.push(response.status())
  })
  const code = await firstOpen(page)
  await seedFlatBench(page)
  await expect.poll(() => answered.length).toBe(1)
  await finishAWorkout(page)
  await expect.poll(() => answered.length).toBe(2)
  await page.waitForTimeout(300)
  await expect(page.getByRole('dialog')).toHaveCount(0)
  await expect(page.getByText("Your log hasn't been backed up for 7 days.")).toHaveCount(0)

  expect(answered).toEqual([404, 404])

  await page.goto('/#/settings')
  await expect(page.getByTestId('cloud-status')).toHaveText('Not saved yet')
  await expect(page.getByRole('dialog')).toHaveCount(0)

  // Restoring with a code: that 404 does not mean "no backup for this code", but that no backup server answered.
  await page.getByRole('button', { name: 'Restore from cloud backup' }).click()
  const restore = page.getByRole('dialog', { name: 'Restore from cloud backup' })
  await restore.getByRole('textbox', { name: 'Recovery code' }).fill(code)
  await restore.getByRole('button', { name: 'Find backup' }).click()
  await expect(restore.getByText("Couldn't reach the backup. Check your connection and try again.")).toBeVisible()
})

test('htmlAnswer_staysQuiet', async ({ page }) => {
  // A host that answers every path with its app page: 200, but HTML, not the backup server's JSON.
  let answered = 0
  await page.route('**/api/backup/*', async (route) => {
    answered++
    await route.fulfill({ status: 200, contentType: 'text/html', body: '<!doctype html><html></html>' })
  })
  const code = await firstOpen(page)
  await seedFlatBench(page)
  await expect.poll(() => answered).toBe(1)
  await finishAWorkout(page)
  await expect.poll(() => answered).toBe(2)
  await page.waitForTimeout(300)
  await expect(page.getByRole('dialog')).toHaveCount(0)

  await page.goto('/#/settings')
  await expect(page.getByTestId('cloud-status')).toHaveText('Not saved yet')
  await expect(page.getByRole('dialog')).toHaveCount(0)

  // Restoring with a code: the answer is not a backup server's, so it says it could not reach one.
  await page.getByRole('button', { name: 'Restore from cloud backup' }).click()
  const restore = page.getByRole('dialog', { name: 'Restore from cloud backup' })
  await restore.getByRole('textbox', { name: 'Recovery code' }).fill(code)
  await restore.getByRole('button', { name: 'Find backup' }).click()
  await expect(restore.getByText("Couldn't reach the backup. Check your connection and try again.")).toBeVisible()
})

test('restore_newestCopyUnopenable_offersAnOlderOne', async ({ page }) => {
  const store = memoryStore()
  const seen = await serve(page, store)
  const code = await firstOpen(page)
  await seedFlatBench(page)
  await expect.poll(() => seen.map((s) => `${s.op} ${s.status}`)).toEqual(['upload 200'])
  // A day later the same phone's copy is damaged: the right header, then nothing that opens.
  const keys = await deriveKeys(GritDomain.getInstance().recoveryCodeNormalize(code)!)
  const damaged = new Uint8Array([0x47, 0x52, 0x54, 0x31, ...new Array<number>(60).fill(0)])
  const headers = { 'X-Grit-Api': '1', 'X-Grit-Id': keys.backupId, 'X-Grit-Key': keys.writeKey, 'X-Grit-Device': seen[0]!.device! }
  const put = await handleBackup('upload', new Request('https://grit.test/api/backup/upload', { method: 'POST', headers, body: damaged }), store, NOW_MS + 86_400_000, 'preview/')
  expect(put.status).toBe(200)

  await page.goto('/#/settings')
  await page.getByRole('button', { name: 'Restore from cloud backup' }).click()
  const restore = page.getByRole('dialog', { name: 'Restore from cloud backup' })
  await restore.getByRole('textbox', { name: 'Recovery code' }).fill(code)
  await restore.getByRole('button', { name: 'Find backup' }).click()
  await expect(restore.getByText("The newest copy can't be opened. Choose an older one.")).toBeVisible()
  // Only the older copy is offered, and it opens.
  await expect(restore.getByRole('listitem')).toHaveCount(1)
  await restore.getByRole('button', { name: /, 09:41$/ }).click()
  await expect(restore.getByText(/^Backup from .+, 09:41 · 6 workouts$/)).toBeVisible()
})

test('failingCardAfter7Days', async ({ page }) => {
  // No signal at first.
  let up = false
  let refused = 0
  const seen = await serve(page, memoryStore())
  // Registered last, so asked first (Playwright tries the newest route first): with no signal, nothing gets through.
  await page.route('**/api/backup/*', async (route) => {
    if (up) return route.fallback()
    refused++
    return route.abort('internetdisconnected')
  })
  await firstOpen(page)
  await seedFlatBench(page)
  // The launch's upload has tried, and so has written its own pendingSince (it does before it sends): only then is the
  // day put back, or that upload could write over it.
  await expect.poll(() => refused).toBe(1)
  // Pending for eight days.
  await putCloudState(page, { pendingSince: NOW_MS - 8 * 86_400_000 })
  await page.reload()
  const card = page.getByText("Your log hasn't been backed up for 7 days.")
  await expect(card).toBeVisible()

  // Try now with still no signal: the card stays, and nothing else is said.
  await tap(page, 'Try now')
  await page.waitForTimeout(300)
  await expect(card).toBeVisible()
  await expect(page.getByRole('dialog')).toHaveCount(0)

  // With a signal, Try now backs up, and the card goes.
  up = true
  await tap(page, 'Try now')
  await expect(card).toHaveCount(0)
  expect(seen.map((s) => `${s.op} ${s.status}`)).toEqual(['upload 200'])
})

test('appLock_codeScreenWaitsForUnlock_andLocksOnce', async ({ page }) => {
  // The code screen and the cloud backup's launch start only once the lock is open, and the wait for them does not
  // ask for the lock a second time.
  const cdp = await page.context().newCDPSession(page)
  await cdp.send('WebAuthn.enable')
  const { authenticatorId } = await cdp.send('WebAuthn.addVirtualAuthenticator', {
    options: { protocol: 'ctap2', transport: 'internal', hasResidentKey: true, hasUserVerification: true, isUserVerified: true, automaticPresenceSimulation: true },
  })
  const seen = await serve(page, memoryStore())
  await firstOpen(page)
  await finishAWorkout(page, false)
  await expect.poll(() => seen.length).toBe(1)
  await page.goto('/#/settings')
  const toggle = page.getByRole('switch', { name: 'App lock' })
  await toggle.click()
  await expect(toggle).toHaveAttribute('aria-checked', 'true')
  // The code screen is due again at the next launch, and a backup is due (the log changed, and no recent try).
  await putCloudState(page, { screenSeen: false, codeSaved: false, lastHash: 'stale', lastAttemptAt: null })

  await cdp.send('WebAuthn.setUserVerified', { authenticatorId, isUserVerified: false })
  await page.reload()
  await expect(page.getByRole('heading', { name: 'Grit is locked' })).toBeVisible()
  await page.waitForTimeout(300)
  await expect(codeScreen(page)).toHaveCount(0)
  expect(seen).toHaveLength(1)

  await cdp.send('WebAuthn.setUserVerified', { authenticatorId, isUserVerified: true })
  await page.getByRole('button', { name: 'Unlock', exact: true }).click()
  await expect(codeScreen(page)).toBeVisible()
  await expect.poll(() => seen.length).toBe(2)
  await codeScreen(page).getByRole('button', { name: "I've saved it" }).click()
  await expect(codeScreen(page)).toHaveCount(0)
  await expect(tabBar(page)).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Grit is locked' })).toHaveCount(0)
})
