import { mkdirSync } from 'node:fs'
import { resolve } from 'node:path'
import { expect, test, type Page } from '@playwright/test'
import { dialogListening, menuListening, openOnWednesday, tabBar, tap, weightField } from './helpers'
import { wrongHere } from './narrowChecks'

// 1.29, working around an injury: a body part marked in Settings is held on Today, marked on Today and Plan, swapped
// round from Plan, and has its own card on Coach until "Healed". The story: Wednesday's bench, cable overhead triceps
// extension and leg extension, each done three times lately, and a sore shoulder. The bench and the overhead extension load the
// shoulder; the leg extension does not.
// A normal run writes the screenshots to test-results/; UPDATE_SCREENSHOTS=1 rewrites the committed PNGs.
const outDir = resolve(process.cwd(), process.env.UPDATE_SCREENSHOTS === '1' ? '../docs/design/web/screens' : 'test-results/screens')
const OVERHEAD = 'Cable overhead triceps extension'

/** Wednesday's three exercises with their last three sessions; `injured` marks those joints as the app stores them. */
async function seed(page: Page, injured: string[] = []) {
  await page.evaluate(
    async ({ injured, overhead }) => {
      const db = await new Promise<IDBDatabase>((done, fail) => {
        const request = indexedDB.open('grit')
        request.onsuccess = () => done(request.result)
        request.onerror = () => fail(request.error)
      })
      const tx = db.transaction(['exercises', 'planItems', 'sessions', 'sets', 'settings'], 'readwrite')
      const settled = new Promise<void>((done, fail) => {
        tx.oncomplete = () => done()
        tx.onerror = () => fail(tx.error)
      })
      const added = (request: IDBRequest<IDBValidKey>) => new Promise<number>((done) => (request.onsuccess = () => done(request.result as number)))
      const exercises = await new Promise<{ id: number; name: string }[]>((done) => {
        const all = tx.objectStore('exercises').getAll()
        all.onsuccess = () => done(all.result)
      })
      // Catalogue exercises get their row with the first plan item or set, as resolveCatalogue writes it.
      const catalogue = (name: string, muscles: string[]) => added(tx.objectStore('exercises').add({ name, category: 'ACCESSORY', parentLift: null, muscles, isBuiltIn: true, archived: false }))
      const rows: [number, number, number][] = [
        [exercises.find((e) => e.name === 'Bench')!.id, 5, 100],
        [await catalogue(overhead, ['Triceps']), 12, 25],
        [await catalogue('Leg extension', ['Quads']), 12, 60],
      ]
      rows.forEach(([exerciseId, reps], order) => tx.objectStore('planItems').add({ weekday: 3, exerciseId, sets: 3, reps, targetRpe: 8, order, mode: 'POWERLIFTING' }))
      // Three easy sessions (RPE 7 against a planned 8), so the coach has what it needs to raise the weight.
      for (const date of ['2026-11-02', '2026-11-04', '2026-11-06']) {
        const session = await added(tx.objectStore('sessions').add({ date, bodyweightKg: null, readiness: null, mode: 'POWERLIFTING' }))
        for (const [exerciseId, reps, weightKg] of rows) tx.objectStore('sets').add({ sessionId: session, exerciseId, weightKg, reps, rpe: 7, failed: false, missPoint: null, isTopSet: false })
      }
      if (injured.length > 0) tx.objectStore('settings').put({ key: 'injured', value: injured })
      await settled
      db.close()
    },
    { injured, overhead: OVERHEAD },
  )
  await page.reload()
  await expect(tabBar(page)).toBeVisible()
}

const openCard = (page: Page) => page.locator('.gr-card', { has: page.getByRole('button', { name: /^Log set \d+$/ }) })
const chip = (page: Page, name: string) => page.getByRole('group', { name: 'Injured body parts' }).getByRole('checkbox', { name, exact: true })
const wednesday = (page: Page) => page.getByRole('region', { name: 'Wednesday' })
const HELD = 'Loads your shoulder · weight held'
/** The coach's target for the bench after last week's easy 100 × 5, where nothing holds it. */
const RAISED = '102.5 × 5 @ 8'

async function shoot(page: Page, name: string, height = 844, fromTheTop = true) {
  await page.setViewportSize({ width: 390, height })
  if (fromTheTop) await page.locator('.shell-main').evaluate((el) => el.scrollTo(0, 0))
  await page.evaluate(() => document.fonts.ready)
  mkdirSync(outDir, { recursive: true })
  await page.screenshot({ path: resolve(outDir, `${name}.png`), animations: 'disabled' })
}

test('a shoulder marked in Settings is held and marked on Today, swapped round on Plan, and healed from Coach', async ({ page }) => {
  await openOnWednesday(page)
  await seed(page)
  await tap(page, 'Start session')
  // Uninjured, the coach raises the bench from last week's easy 100.
  await expect(openCard(page).getByRole('heading', { level: 2 })).toHaveText('Bench')
  await expect(openCard(page).getByText('Last time: 100 × 5 @ 7.', { exact: false })).toBeVisible()
  await expect(openCard(page).getByText(RAISED, { exact: false })).toBeVisible()
  await expect(page.getByText('Loads your', { exact: false })).toHaveCount(0)

  // Settings: every body part is offered; the shoulder is marked.
  await page.goto('/#/settings')
  await expect(page.getByRole('group', { name: 'Injured body parts' }).getByRole('checkbox')).toHaveCount(8)
  await expect(page.getByText('This is not medical advice: for an injury, check with a doctor or physiotherapist.', { exact: false })).toBeVisible()
  // A tap on the chip itself, as a finger does it: the checkbox under it is there for a screen reader.
  await page.getByRole('group', { name: 'Injured body parts' }).locator('.gr-chip', { hasText: 'Shoulder' }).click()
  await expect(chip(page, 'Shoulder')).toBeChecked()
  await expect(chip(page, 'Knee')).not.toBeChecked()

  // Today: the target already worked out for today is worked out again, and the bench is held at last week's weight.
  await page.goto('/#/today')
  await expect(openCard(page).getByText(HELD)).toBeVisible()
  await expect(openCard(page).getByText('Last time: 100 × 5 @ 7.', { exact: false })).toBeVisible()
  await expect(openCard(page).getByText(RAISED, { exact: false })).toHaveCount(0)
  await expect(openCard(page).getByText('100 × 5 @ 8')).toBeVisible()
  await expect(weightField(page)).toHaveValue('100')
  await expect(page.getByRole('button', { name: new RegExp(`^${OVERHEAD}`) })).toContainText('Loads your shoulder')
  await expect(page.getByRole('button', { name: /^Leg extension/ })).not.toContainText('Loads your')

  // Plan: the two rows say so; the bench, a main lift, is never swapped out, and the overhead extension can be.
  await page.goto('/#/plan')
  const rows = wednesday(page).getByRole('listitem')
  await expect(rows).toHaveCount(3)
  await expect(wednesday(page).locator('.plan-row-injury')).toHaveText(['Loads your shoulder', 'Loads your shoulder'])
  await rows.nth(0).getByRole('button', { name: 'More' }).click()
  await expect(page.getByRole('menuitem', { name: 'Edit' })).toBeVisible()
  await expect(page.getByRole('menuitem', { name: 'Swap to work around it' })).toHaveCount(0)
  await menuListening(page.getByRole('menu'))
  await page.keyboard.press('Escape')
  await expect(page.getByRole('menu')).toHaveCount(0)
  await rows.nth(1).getByRole('button', { name: 'More' }).click()
  await page.getByRole('menuitem', { name: 'Swap to work around it' }).click()
  const sheet = page.getByRole('dialog', { name: `Swap ${OVERHEAD}` })
  await expect(sheet.getByText('Loads your shoulder. These train the same body part and do not.')).toBeVisible()
  const offered = await sheet.getByRole('group', { name: 'Exercises' }).getByRole('button').allTextContents()
  expect(offered.length).toBeGreaterThan(0)
  // None of them is a press or an overhead movement: triceps work with the upper arm by the side.
  expect(offered).toContain('Swap for Triceps pushdown')
  for (const text of offered) expect(text).not.toMatch(/overhead|bench|press|dip|push-up/i)
  await sheet.getByRole('button', { name: 'Swap for Triceps pushdown' }).click()
  await expect(sheet).toHaveCount(0)
  await expect(rows.nth(1)).toContainText('Triceps pushdown')
  await expect(rows.nth(1)).toContainText('3 × 12')
  await expect(wednesday(page).locator('.plan-row-injury')).toHaveText(['Loads your shoulder'])

  // Coach: the injury's card names what is left that loads it; Healed takes the mark off everywhere.
  await page.goto('/#/coach')
  const card = page.locator('.gr-card', { has: page.getByRole('heading', { name: 'Working around your shoulder' }) })
  await expect(card).toContainText('Bench loads it. Its weight is held, and the coach suggests nothing that loads it.')
  await expect(card).toContainText('For an injury, check with a doctor or physiotherapist.')
  await card.getByRole('button', { name: 'Healed' }).click()
  await expect(page.getByText('Shoulder is no longer marked as injured')).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Working around your shoulder' })).toHaveCount(0)
  await page.goto('/#/settings')
  await expect(chip(page, 'Shoulder')).not.toBeChecked()
  await page.goto('/#/today')
  await expect(openCard(page).getByRole('heading', { level: 2 })).toHaveText('Bench')
  await expect(page.getByText('Loads your', { exact: false })).toHaveCount(0)
  // Healed, the coach raises the weight again.
  await expect(openCard(page).getByText(RAISED, { exact: false })).toBeVisible()
})

for (const scheme of ['dark', 'light'] as const) {
  test(`the injury screens (${scheme})`, async ({ page }) => {
    await page.emulateMedia({ colorScheme: scheme })
    await openOnWednesday(page, '#/settings')
    await seed(page, ['SHOULDER'])
    await expect(chip(page, 'Shoulder')).toBeChecked()
    await chip(page, 'Shoulder').scrollIntoViewIfNeeded()
    await page.getByRole('heading', { name: 'Injuries' }).evaluate((el) => el.scrollIntoView({ block: 'start' }))
    await shoot(page, `settings-injury-${scheme}`, 844, false)

    await page.goto('/#/today')
    await tap(page, 'Start session')
    await expect(openCard(page).getByText(HELD)).toBeVisible()
    // Tall enough for the open bench card and the two folded rows under it.
    await shoot(page, `today-injury-${scheme}`, 1480)

    await page.goto('/#/plan')
    await expect(wednesday(page).locator('.plan-row-injury')).toHaveCount(2)
    await shoot(page, `plan-injury-${scheme}`)
    await wednesday(page).getByRole('listitem').nth(1).getByRole('button', { name: 'More' }).click()
    await page.getByRole('menuitem', { name: 'Swap to work around it' }).click()
    const sheet = page.getByRole('dialog', { name: `Swap ${OVERHEAD}` })
    await expect(sheet.getByRole('button', { name: 'Swap for Triceps pushdown' })).toBeVisible()
    await shoot(page, `plan-injury-swap-${scheme}`)
    await dialogListening(sheet)
    await page.keyboard.press('Escape')
    await expect(sheet).toHaveCount(0)

    await page.goto('/#/coach')
    await expect(page.getByRole('heading', { name: 'Working around your shoulder' })).toBeVisible()
    await shoot(page, `coach-injury-${scheme}`)
  })
}

test('three body parts marked: the longest mark fits an ordinary phone, on Today, Plan and Coach', async ({ page }) => {
  await openOnWednesday(page)
  // The bench loads all three, and so does the overhead extension: "Loads your shoulder, elbow and wrist".
  await seed(page, ['SHOULDER', 'ELBOW', 'WRIST'])
  await tap(page, 'Start session')
  await expect(openCard(page).getByText('Loads your shoulder, elbow and wrist · weight held')).toBeVisible()
  const row = page.getByRole('button', { name: new RegExp(`^${OVERHEAD}`) })
  await expect(row.locator('.today-injury-pill')).toHaveText('Loads your shoulder, elbow and wrist')
  expect(await wrongHere(page)).toEqual([])
  await page.goto('/#/plan')
  await expect(wednesday(page).locator('.plan-row-injury')).toHaveText(['Loads your shoulder, elbow and wrist', 'Loads your shoulder, elbow and wrist'])
  expect(await wrongHere(page)).toEqual([])
  await page.goto('/#/coach')
  await expect(page.getByRole('heading', { name: 'Working around your wrist' })).toBeVisible()
  expect(await wrongHere(page)).toEqual([])
})

test.describe('injuries at 320 px and 200 % text', () => {
  test.use({ viewport: { width: 160, height: 284 } })

  test('the chips, the marks, the swap sheet and the card fit', async ({ page }) => {
    await openOnWednesday(page, '#/settings')
    // Two joints, so the marks carry their longest ordinary wording.
    await seed(page, ['SHOULDER', 'LOWER_BACK', 'ELBOW'])
    await expect(chip(page, 'Lower back')).toBeChecked()
    expect(await wrongHere(page)).toEqual([])

    await page.goto('/#/today')
    await tap(page, 'Start session')
    await expect(openCard(page).getByText('Loads your shoulder and elbow · weight held')).toBeVisible()
    expect(await wrongHere(page)).toEqual([])

    await page.goto('/#/plan')
    await expect(wednesday(page).locator('.plan-row-injury')).toHaveCount(2)
    expect(await wrongHere(page)).toEqual([])

    await page.goto('/#/coach')
    await expect(page.getByRole('heading', { name: 'Working around your shoulder' })).toBeVisible()
    await expect(page.getByRole('heading', { name: 'Working around your lower back' })).toBeVisible()
    expect(await wrongHere(page)).toEqual([])
  })

  test('the swap sheet fits', async ({ page }) => {
    await openOnWednesday(page, '#/plan')
    await seed(page, ['SHOULDER'])
    await wednesday(page).getByRole('listitem').nth(1).getByRole('button', { name: 'More' }).click()
    await page.getByRole('menuitem', { name: 'Swap to work around it' }).click()
    await expect(page.getByRole('dialog', { name: `Swap ${OVERHEAD}` }).getByRole('button', { name: 'Swap for Triceps pushdown' })).toBeVisible()
    expect(await wrongHere(page)).toEqual([])
  })
})
