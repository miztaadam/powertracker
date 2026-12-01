import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { planFor, resolveCatalogue } from '../db/catalogue'
import { getSettings, type GritDb } from '../db/db'
import { setInjury } from '../db/injuries'
import { TODAY, addDays, exerciseNamed, logSet, plan, set, startSession, todayFixture } from '../test/todayFixture'
import { CoachScreen, INJURY_ADVICE } from './coach/CoachScreen'
import { PlanScreen } from './plan/PlanScreen'
import { TodayScreen } from './today/TodayScreen'

// Working around an injury (1.29): a joint marked in Settings is marked on Today and Plan, the coach holds what loads
// it and offers a way round, and its card on Coach says what in the plan it touches.
let fx: ReturnType<typeof todayFixture>
let db: GritDb
let squat: number
let bench: number
let legPress: number

beforeEach(async () => {
  fx = todayFixture()
  db = await fx.open()
  squat = (await exerciseNamed(db, 'Squat')).id
  bench = (await exerciseNamed(db, 'Bench')).id
  legPress = await resolveCatalogue(db, 'Leg press')
})
afterEach(async () => {
  cleanup()
  await fx.dispose()
})

/** Wednesday (today): squat, bench and leg press. The squat was done at 100 x 5 @ 7 three times, so left alone its target is 105. */
async function story() {
  await plan(db, squat, { order: 0 })
  await plan(db, bench, { order: 1, sets: 3 })
  await plan(db, legPress, { order: 2, sets: 3, reps: 10 })
  for (const daysAgo of [9, 7, 5]) {
    const session = await startSession(db, addDays(TODAY, -daysAgo))
    await logSet(db, session, set(squat, 100, { rpe: 7 }))
    await logSet(db, session, set(bench, 80, { rpe: 7 }))
  }
}

const card = async (title: string) => (await screen.findByRole('heading', { name: title })).closest('.gr-card') as HTMLElement
const planNames = async () => {
  const names = new Map((await db.exercises.toArray()).map((e) => [e.id, e.name]))
  return (await planFor(db, 'POWERLIFTING')).sort((a, b) => a.order - b.order).map((p) => [names.get(p.exerciseId), p.sets, p.reps])
}

describe('an injury on Today', () => {
  const show = () => render(<TodayScreen db={db} today={() => TODAY} onOpenCoach={() => {}} />)

  it('marksWhatLoadsTheJoint_andHoldsItsWeight_andLeavesTheRestAlone', async () => {
    await story()
    await startSession(db, TODAY)
    show()
    // Left alone: the squat goes up, and nothing is marked.
    expect(await screen.findByText(/Coach suggests/)).toBeInTheDocument()
    await waitFor(() => expect(screen.getByText('Last time: 100 × 5 @ 7.', { exact: false })).toBeInTheDocument())
    expect(document.body.textContent).toContain('105')
    expect(screen.queryByText(/Loads your/)).toBeNull()

    // The knee is marked while Today is open: the squat and the leg press say so, the bench does not.
    await setInjury(db, 'KNEE', true, TODAY)
    const open = (await screen.findByText('Loads your knee · weight held')).closest('.gr-card') as HTMLElement
    expect(within(open).getByRole('heading', { level: 2 })).toHaveTextContent('Squat')
    const press = screen.getByRole('button', { name: /^Leg press/ })
    expect(within(press).getByText('Loads your knee')).toBeInTheDocument()
    expect(within(screen.getByRole('button', { name: /^Bench/ })).queryByText(/Loads your/)).toBeNull()
    // Today's target was worked out again, held: last time's weight, not five more.
    await waitFor(async () => {
      const squatTargets = (await db.advice.toArray()).filter((a) => a.type === 'TARGET' && a.payloadJson.includes(`"exerciseId":${squat},`))
      expect(squatTargets.map((a) => JSON.parse(a.payloadJson).weightKg)).toEqual([100])
    })

    // The mark comes off: back to five more, and no mark anywhere.
    await setInjury(db, 'KNEE', false, TODAY)
    await waitFor(() => expect(screen.queryByText(/Loads your/)).toBeNull())
    await waitFor(async () => {
      const squatTargets = (await db.advice.toArray()).filter((a) => a.type === 'TARGET' && a.payloadJson.includes(`"exerciseId":${squat},`))
      expect(squatTargets.map((a) => JSON.parse(a.payloadJson).weightKg)).toEqual([105])
    })
  })

  it('oneMarkOffAndAnotherOnAtOnce_leavesNoRaiseBehind', async () => {
    await story()
    await startSession(db, TODAY)
    await setInjury(db, 'KNEE', true, TODAY)
    show()
    expect(await screen.findByText('Loads your knee · weight held')).toBeInTheDocument()
    const squatTargets = async () =>
      (await db.advice.toArray()).filter((a) => a.type === 'TARGET' && a.payloadJson.includes(`"exerciseId":${squat},`)).map((a) => JSON.parse(a.payloadJson).weightKg)
    await waitFor(async () => expect(await squatTargets()).toEqual([100]))

    // A slip of the thumb put right, several times over: one mark off and the other on without waiting for the
    // screen in between. The pass that read "nothing marked" must not leave its five more behind.
    for (let round = 0; round < 4; round++) {
      const [off, on] = round % 2 === 0 ? ['KNEE', 'HIP'] : ['HIP', 'KNEE']
      const first = setInjury(db, off, false, TODAY)
      await setInjury(db, on, true, TODAY)
      await first
    }
    expect((await getSettings(db)).injured).toEqual(['KNEE'])
    expect(await screen.findByText('Loads your knee · weight held')).toBeInTheDocument()
    await waitFor(async () => expect(await squatTargets()).toEqual([100]))
    // And it stays so once every pass has had its turn.
    await new Promise((r) => setTimeout(r, 300))
    expect(await squatTargets()).toEqual([100])
  })

  it('twoJoints_areBothNamed', async () => {
    await story()
    await startSession(db, TODAY)
    await setInjury(db, 'KNEE', true, TODAY)
    await setInjury(db, 'HIP', true, TODAY)
    show()
    expect(await screen.findByText('Loads your hip and knee · weight held')).toBeInTheDocument()
  })
})

describe('an injury on Plan', () => {
  const show = () => render(<PlanScreen db={db} onOpenSettings={() => {}} today={() => TODAY} />)
  const wednesday = async () => within(await screen.findByRole('region', { name: 'Wednesday' }))
  /** The row spoken as `label` (its `aria-label`, read as written: the two spaces after the name are part of it). */
  const row = async (label: string) => {
    const day = await wednesday()
    await waitFor(() => expect(day.getAllByRole('listitem').map((li) => li.getAttribute('aria-label'))).toContain(label))
    return day.getAllByRole('listitem').find((li) => li.getAttribute('aria-label') === label) as HTMLElement
  }

  it('marksTheRow_andOffersASwapOnlyWhereSomethingAvoidsIt', async () => {
    await story()
    await setInjury(db, 'ANKLE', true, TODAY)
    show()
    // The squat and the leg press bend the ankle; the bench does not.
    const squatRow = await row('Squat  5 × 5 @ 8, loads your ankle')
    const press = await row('Leg press  3 × 10 @ 8, loads your ankle')
    expect(within(press).getByText('Loads your ankle')).toBeInTheDocument()
    expect(await row('Bench  3 × 5 @ 8')).toBeInTheDocument()

    // A main lift is never swapped out: its menu has no such item.
    await userEvent.click(within(squatRow).getByRole('button', { name: 'More' }))
    expect(screen.getAllByRole('menuitem').map((m) => m.textContent)).toEqual(['Edit', 'Delete'])
    await userEvent.keyboard('{Escape}')

    await userEvent.click(within(press).getByRole('button', { name: 'More' }))
    await userEvent.click(screen.getByRole('menuitem', { name: 'Swap to work around it' }))
    const sheet = within(await screen.findByRole('dialog', { name: 'Swap Leg press' }))
    expect(sheet.getByText('Loads your ankle. These train the same body part and do not.')).toBeInTheDocument()
    const offers = sheet.getAllByRole('button').map((b) => b.textContent)
    expect(offers[0]).toBe('Swap for Leg extension')
    expect(offers.length).toBeLessThanOrEqual(3)

    await userEvent.click(sheet.getByRole('button', { name: 'Swap for Leg extension' }))
    expect(await screen.findByText('Swapped Leg press for Leg extension')).toBeInTheDocument()
    // In the leg press's place, with its sets and reps; and the new row has no mark.
    await waitFor(async () => expect(await planNames()).toEqual([['Squat', 5, 5], ['Bench', 3, 5], ['Leg extension', 3, 10]]))
    expect(await row('Leg extension  3 × 10 @ 8')).toBeInTheDocument()
  })

  it('withNothingMarked_isAsItWas', async () => {
    await story()
    show()
    const press = await row('Leg press  3 × 10 @ 8')
    expect(screen.queryByText(/Loads your/)).toBeNull()
    await userEvent.click(within(press).getByRole('button', { name: 'More' }))
    expect(screen.queryByRole('menuitem', { name: 'Swap to work around it' })).toBeNull()
  })
})

describe('an injury on Coach', () => {
  const show = () => render(<CoachScreen db={db} today={() => TODAY} />)

  it('saysWhatInThePlanLoadsIt_andHealedTakesTheMarkOff', async () => {
    await story()
    await setInjury(db, 'ANKLE', true, TODAY)
    show()
    const ankle = await card('Working around your ankle')
    expect(
      within(ankle).getByText(
        `2 exercises in your plan load it: Squat and Leg press. Their weight is held, and the coach suggests nothing that loads it. To swap one, open its ⋮ menu on Plan. ${INJURY_ADVICE}`,
      ),
    ).toBeInTheDocument()
    expect(INJURY_ADVICE).toBe('For an injury, check with a doctor or physiotherapist.')
    // It is no suggestion: the count over the feed leaves it out, and it has no Dismiss.
    expect(screen.getByText('Nothing open')).toBeInTheDocument()
    expect(within(ankle).getAllByRole('button').map((b) => b.textContent)).toEqual(['Healed'])

    await userEvent.click(within(ankle).getByRole('button', { name: 'Healed' }))
    expect(await screen.findByText('Ankle is no longer marked as injured')).toBeInTheDocument()
    await waitFor(() => expect(screen.queryByText('Working around your ankle')).toBeNull())
    expect((await getSettings(db)).injured).toEqual([])
  })

  it('oneCardPerJoint_inTheJointsOrder_andOneThatTouchesNothingSaysSo', async () => {
    await story()
    await setInjury(db, 'KNEE', true, TODAY)
    await setInjury(db, 'NECK', true, TODAY)
    show()
    const neck = await card('Working around your neck')
    expect(within(neck).getByText(`Nothing in your plan on this side loads it. The coach suggests nothing that does. ${INJURY_ADVICE}`)).toBeInTheDocument()
    const knee = await card('Working around your knee')
    // Every quad exercise bends the knee: nothing to swap the leg press for, so no pointer to Plan.
    expect(within(knee).getByText(`2 exercises in your plan load it: Squat and Leg press. Their weight is held, and the coach suggests nothing that loads it. ${INJURY_ADVICE}`)).toBeInTheDocument()
    expect(screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent)).toEqual(['Working around your neck', 'Working around your knee'])
  })

  it('aStoredCardWithNothingLeftToOffer_isNotShownWhileTheJointIsMarked', async () => {
    await story()
    const P = 'com.powertracker.domain.model.AdvicePayload'
    // A stuck leg press, stored before the ankle was marked, offering two exercises that load it and one that does not.
    await db.advice.add({
      type: 'SWAP', lift: null, createdAt: TODAY, reason: 'Stuck', severity: 0, status: 'OPEN', mode: 'POWERLIFTING',
      payloadJson: `{"type":"${P}.Swap","exerciseId":${squat + 9999},"name":"Bench","group":"QUADS","since":"2026-10-20","alternatives":["Hack squat","Leg extension","Lunge"]}`,
    } as never)
    await db.advice.update((await db.advice.toArray())[0]!.id as number, { payloadJson: `{"type":"${P}.Swap","exerciseId":${bench},"name":"Bench","group":"QUADS","since":"2026-10-20","alternatives":["Hack squat","Leg extension","Lunge"]}` })
    show()
    const stuck = await card("Bench hasn't moved in 3 weeks")
    expect(within(stuck).getAllByRole('button').map((b) => b.textContent)).toEqual(['Swap for Hack squat', 'Swap for Leg extension', 'Swap for Lunge', 'Dismiss'])

    // The ankle is marked: only what does not load it is still offered.
    await setInjury(db, 'ANKLE', true, TODAY)
    await waitFor(async () => expect(within(await card("Bench hasn't moved in 3 weeks")).getAllByRole('button').map((b) => b.textContent)).toEqual(['Swap for Leg extension', 'Dismiss']))
    // The knee too: nothing is left to offer, so the card is not shown; with the marks off it is back as it was.
    await setInjury(db, 'KNEE', true, TODAY)
    await waitFor(() => expect(screen.queryByText("Bench hasn't moved in 3 weeks")).toBeNull())
    await setInjury(db, 'KNEE', false, TODAY)
    await setInjury(db, 'ANKLE', false, TODAY)
    await waitFor(async () => expect(within(await card("Bench hasn't moved in 3 weeks")).getAllByRole('button')).toHaveLength(4))
  })
})
