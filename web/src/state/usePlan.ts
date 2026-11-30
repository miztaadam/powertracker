import { liveQuery } from 'dexie'
import { useCallback, useEffect, useMemo, useState } from 'react'
import { addPlanItem, applyPlanChange, deletePlanItem, movePlanItem, planFor, planItemsOn, resolveCatalogue, updatePlanItem } from '../db/catalogue'
import { activeTrainingDays, getSettings, historyOf, type AppSettings, type GritDb } from '../db/db'
import { exerciseToJs, planItemToJs } from '../db/mapping'
import { sideOf, type ExerciseRow, type PlanItemRow, type TrainingMode } from '../db/schema'
import { setSuperset, supersetHalves } from '../db/supersets'
import { loadedJoints } from './injuries'
import { grit, type JsHistory } from '../domain'
import { toHalfKg } from './useProgress'
import { slideNextChange } from '../ui/viewTransition'
import { DEFAULT_SETS, createCustomExercise, defaultReps, recentExerciseIds, type CustomExercise, type PickerEntry } from './exercisePicker'

export type PlanItem = PlanItemRow & { id: number }
export type PlanExercise = ExerciseRow & { id: number }

/**
 * A plan item with its exercise's name. 1.24: `superset` says which half of a superset it is (null: in none), and
 * `canLink` whether "Superset with the one above" is offered for it.
 */
export type PlanRow = {
  item: PlanItem
  exerciseName: string
  superset: 'FIRST' | 'SECOND' | null
  canLink: boolean
  /** 1.29: the `Joint` names, among those marked as injured, that the exercise loads; empty for none. */
  injured: readonly string[]
  /** 1.29: the exercises to swap it for that load none of them; empty for a main lift and when nothing fits. */
  alternatives: readonly string[]
}

/** One weekday (1 = Monday) with its plan items in order. */
export type DaySection = { weekday: number; rows: PlanRow[] }

export type PlanState = {
  loading: boolean
  /** The training days plus any other day that has plan items, Monday first. */
  sections: DaySection[]
  /** Exercises that are not archived, for the picker. */
  exercises: PlanExercise[]
  /** Exercise ids, most recently logged first, for the picker's "Your exercises". */
  recentIds: number[]
  /**
   * The main lifts' own exercises (squat, bench, deadlift and, once it has a row, strict press), for "Set best". With
   * the strict press switch on and no strict press row yet, the catalogue's strict press (`CATALOGUE_STRICT_PRESS`, id
   * 0) comes last: its Set best makes its row.
   */
  mainExercises: PlanExercise[]
  /**
   * The best e1RM of each row's lift to the half kilo (`grit.knownBest`: the higher of the typed best and the best
   * logged), by exercise id. A row with no best has no entry and shows no line.
   */
  bests: Readonly<Record<number, number>>
  defaultRpe: number
  /** The days the lifter trains on this side (1 = Monday), from Settings; a day can have plan items without being one. */
  trainingDays: number[]
  /** The side whose plan this is: the side the app is on. */
  side: TrainingMode
}

/** How adding an exercise from the Exercises tab went: added, or already on that day and left alone. */
export type PlanAdd = 'ADDED' | 'ALREADY_THERE'

/** The days "Add to plan" offers: the lifter's training days in weekday order, or the whole week when none are set. */
export function planDayChoices(trainingDays: readonly number[]): number[] {
  const days = [...new Set(trainingDays)].sort((a, b) => a - b)
  return days.length > 0 ? days : [1, 2, 3, 4, 5, 6, 7]
}

export const MIN_RPE = 6
export const MAX_RPE = 10

/** The numbers of a plan item not stored yet: what the add form opens with, and what it gives back to `add`. */
export type PlanDraft = { sets: number; reps: number; targetRpe: number; repsHigh?: number }

export type PlanActions = {
  /**
   * The ready-made numbers a pick would be added with on the side the screen shows (`planDraft`). Worked out from
   * what is already read, without waiting, so the add form takes the picker's place in the same render. Stores nothing.
   */
  draft: (entry: PickerEntry) => PlanDraft
  /**
   * Adds what was picked at the end of the day with exactly the numbers chosen in the add form, on the side as
   * stored at the moment of the tap. A catalogue exercise gets its row, if it has none yet, in the same transaction.
   */
  add: (weekday: number, entry: PickerEntry, chosen: PlanDraft) => Promise<void>
  /**
   * `add` for the Exercises tab, where the day is chosen after the exercise: the same defaults and the
   * same single transaction, but an exercise already on that day is left alone. It reads what is
   * stored at the moment of the call. Rejects when the write fails; nothing is changed then.
   */
  addOnce: (weekday: number, entry: PickerEntry) => Promise<PlanAdd>
  /**
   * Updates the item in place. `exercise` is set when the exercise itself was changed. `repsHigh` is the top of
   * a range (`reps` its bottom), for an item on the bodybuilding side; left out, the item keeps what it has.
   */
  save: (existing: PlanItem, exercise: PickerEntry | null, sets: number, reps: number, targetRpe: number, repsHigh?: number) => Promise<void>
  remove: (item: PlanItem) => Promise<void>
  /** 1.24: links the item to the one above it as a superset, or takes the link off. Resolves to false when refused. */
  setSuperset: (item: PlanItem, linked: boolean) => Promise<boolean>
  /**
   * 1.29: swaps the item's exercise for `choice`, one of its row's `alternatives`, on every day of this side that has
   * it. Resolves to what to tell the lifter ("Swapped Leg extension for Hip thrust"; that nothing was swapped when the
   * plan changed meanwhile).
   */
  swapAround: (item: PlanItem, choice: string) => Promise<string>
  /** Swaps the item with its neighbour: -1 up, +1 down. */
  move: (item: PlanItem, direction: -1 | 1) => Promise<void>
  /** Creates a custom exercise and resolves to it as a picker entry, ready to `add` or `save`. A catalogue name gives the catalogue's entry. */
  addCustomExercise: (exercise: CustomExercise) => Promise<PickerEntry>
  /**
   * Stores a known best for a main lift. Values `parseBaselineKg` would not accept are ignored. Id 0 is the catalogue's
   * strict press, stored nowhere yet: its row is found, restored or made as any catalogue pick's is, in the same
   * transaction as the best.
   */
  setBaseline: (exerciseId: number, text: string) => Promise<void>
}

/** What `swapAround` says when its exercise has left the plan meanwhile: the domain's own words for a swap that no longer fits. */
const NOTHING_SWAPPED = 'Your plan has changed since; nothing was swapped'

/** The bodybuilding side's new entries: 3 sets of 8-12 at RPE 8 (the owner's numbers, spec §7.3). */
export const BODYBUILDING_DEFAULTS = { sets: 3, reps: 8, repsHigh: 12, targetRpe: 8 } as const

/** The most reps a plan entry with fixed reps (the powerlifting side) can ask for. */
export const MAX_PLAN_REPS = 20

/** The most reps the top of a range (the bodybuilding side) can ask for. */
export const MAX_RANGE_REPS = 30

/** `history` is null unless Known bests' figures were asked for and the side is powerlifting. */
type Stored = { plan: PlanItem[]; exercises: PlanExercise[]; settings: AppSettings; recentIds: number[]; history: JsHistory | null }

const STRICT_PRESS = 'STRICT_PRESS'

/** The catalogue's strict press as a Known bests row before it has a row of its own: stored nowhere (id 0). */
export function catalogueStrictPress(): PlanExercise {
  const entry = grit.findInLibrary(grit.liftLabel(STRICT_PRESS))
  if (!entry) throw new Error('Strict press is missing from the catalogue')
  return { id: 0, name: entry.name, category: entry.category, parentLift: entry.parentLift ?? null, muscles: [...entry.muscles], isBuiltIn: true, archived: false }
}

/** The Known bests rows: the stored main lifts, then the catalogue's strict press while the switch is on and it has no row. */
export function knownBestRows(exercises: readonly PlanExercise[], showStrictPress: boolean): PlanExercise[] {
  const stored = exercises.filter((e) => grit.isMainLift(exerciseToJs(e)))
  const hasPress = stored.some((e) => grit.mainLiftOf(exerciseToJs(e)) === STRICT_PRESS)
  return showStrictPress && !hasPress ? [...stored, catalogueStrictPress()] : stored
}

/** Each stored row's best (`grit.knownBest` of its lift, to the half kilo, as Progress rounds), by id. */
export function knownBests(rows: readonly PlanExercise[], history: JsHistory): Record<number, number> {
  const byLift = new Map<string, number | null>()
  const bests: Record<number, number> = {}
  for (const row of rows) {
    const lift = grit.mainLiftOf(exerciseToJs(row))
    if (row.id === 0 || lift == null) continue
    if (!byLift.has(lift)) byLift.set(lift, grit.knownBest(history, lift) ?? null)
    const kg = byLift.get(lift)
    if (kg != null) bests[row.id] = toHalfKg(kg)
  }
  return bests
}

/** The side the app is on, whose plan the Plan screen (and "Add to plan" on the Exercises tab) reads and edits. */
async function activeSide(db: GritDb): Promise<TrainingMode> {
  return (await getSettings(db)).trainingMode
}

/**
 * One read of everything Plan shows. With `withBests` (Plan itself), and only on the powerlifting side, it also builds
 * the history Known bests' figures come from, from the same sessions and sets plus the baselines, so a logged set or a
 * typed best reads again.
 */
async function readStored(db: GritDb, withBests: boolean): Promise<Stored> {
  const [settings, exercises, sessions, sets, baselines] = await Promise.all([
    getSettings(db),
    db.exercises.toArray(),
    db.sessions.orderBy('date').toArray(),
    db.sets.orderBy('id').toArray(),
    withBests ? db.baselines.toArray() : null,
  ])
  const plan = await planFor(db, settings.trainingMode)
  const recentIds = recentExerciseIds(sessions.map((s) => ({ id: s.id as number, date: s.date, sets: sets.filter((set) => set.sessionId === s.id) })))
  const history = baselines != null && settings.trainingMode === 'POWERLIFTING' ? historyOf(sessions, sets, exercises, baselines) : null
  return { plan: plan as PlanItem[], exercises: exercises as PlanExercise[], settings, recentIds, history }
}

function build({ plan, exercises, settings, recentIds, history }: Stored): Omit<PlanState, 'loading'> {
  const mainExercises = knownBestRows(exercises, settings.showStrictPress)
  const names = new Map(exercises.map((e) => [e.id, e.name]))
  const trainingDays = activeTrainingDays(settings)
  const weekdays = [...new Set([...trainingDays, ...plan.map((p) => p.weekday)])].sort((a, b) => a - b)
  // Supersets (1.24), by the domain's rule: which items pair, and which may be linked to the one above.
  const halves = supersetHalves(plan)
  const asJs = plan.map(planItemToJs)
  // Injuries (1.29): which planned exercises load a joint marked as injured, and what could take their place.
  const injured = settings.injured
  const allJs = injured.length > 0 ? exercises.map(exerciseToJs) : []
  const byId = new Map(allJs.map((e) => [e.id, e]))
  const around = new Map<number, { injured: readonly string[]; alternatives: readonly string[] }>()
  const aroundOf = (exerciseId: number) => {
    let known = around.get(exerciseId)
    if (known == null) {
      const exercise = byId.get(exerciseId)
      const loaded = exercise ? loadedJoints(exercise, injured) : []
      known = { injured: loaded, alternatives: exercise && loaded.length > 0 ? [...grit.injuryAlternatives(exercise, asJs, allJs, settings.trainingMode, [...injured])] : [] }
      around.set(exerciseId, known)
    }
    return known
  }
  return {
    sections: weekdays.map((weekday) => ({
      weekday,
      rows: plan
        .filter((p) => p.weekday === weekday)
        .sort((a, b) => a.order - b.order || a.id - b.id)
        .map((item) => ({
          item,
          exerciseName: names.get(item.exerciseId) ?? 'Unknown exercise',
          superset: halves.get(item.id)?.half ?? null,
          canLink: grit.supersetCanLink(asJs, item.id),
          ...aroundOf(item.exerciseId),
        })),
    })),
    exercises: exercises.filter((e) => !e.archived),
    recentIds,
    mainExercises,
    bests: history == null ? {} : knownBests(mainExercises, history),
    defaultRpe: settings.defaultRpe,
    trainingDays,
    side: settings.trainingMode,
  }
}

/**
 * The ready-made numbers of a new plan item on `side`: on the powerlifting side 3 × 5 for a compound lift or 3 × 10
 * for an accessory at `defaultRpe` (kept within MIN_RPE-MAX_RPE); on the bodybuilding side 3 × 8-12 at RPE 8.
 */
export function planDraft(side: TrainingMode, defaultRpe: number, entry: PickerEntry): PlanDraft {
  if (side === 'BODYBUILDING') return { ...BODYBUILDING_DEFAULTS }
  return { sets: DEFAULT_SETS, reps: defaultReps(entry), targetRpe: Math.min(MAX_RPE, Math.max(MIN_RPE, defaultRpe)) }
}

/** What was picked as a new plan item for the day on `side`, with `planDraft`'s numbers at the default RPE as stored now. */
async function newItem(db: GritDb, weekday: number, entry: PickerEntry, side: TrainingMode) {
  const defaultRpe = side === 'BODYBUILDING' ? 0 : (await getSettings(db)).defaultRpe
  return { weekday, exerciseId: entry.exerciseId, ...planDraft(side, defaultRpe, entry) }
}

/** The rows of each day in the order they are drawn: what a slide waits for a change to. */
const rowOrder = (stored: Stored | null): string =>
  stored == null
    ? ''
    : [...stored.plan]
        .sort((a, b) => a.weekday - b.weekday || a.order - b.order || a.id - b.id)
        .map((p) => `${p.weekday}:${p.id}`)
        .join()

/** Runs a write of the Plan screen's, asking that the change it makes slides into place; a write that fails asks nothing. */
async function sliding(slide: { arm: () => void; disarm: () => void }, write: () => Promise<unknown>): Promise<void> {
  slide.arm()
  try {
    await write()
  } catch (e) {
    slide.disarm()
    throw e
  }
}

const EMPTY: Omit<PlanState, 'loading'> = { sections: [], exercises: [], recentIds: [], mainExercises: [], bests: {}, defaultRpe: 8, trainingDays: [], side: 'POWERLIFTING' }

/**
 * The weekly plan, read live from the database, and the edits the Plan screen makes to it. `knownBests` (Plan's own
 * use) also works out each Known bests row's figure on the powerlifting side; without it `bests` stays empty.
 */
export function usePlan(db: GritDb, today: () => string, { knownBests: withBests = false }: { knownBests?: boolean } = {}): PlanState & PlanActions {
  const [stored, setStored] = useState<Stored | null>(null)
  const [readError, setReadError] = useState<unknown>(null)
  // Stage 3: the read after an add, a move or a delete on the Plan screen slides the rows into place (the rows of each
  // day, in order, are its shape). Every other read lands at once: "Add to plan" on the Exercises tab never slides.
  const [slide] = useState(() => slideNextChange<Stored | null>(setStored, rowOrder))
  useEffect(() => {
    const subscription = liveQuery(() => readStored(db, withBests)).subscribe({ next: slide.next, error: setReadError })
    return () => subscription.unsubscribe()
  }, [db, slide, withBests])
  // A failed read is for the app's error boundary, not for an empty screen that looks like no plan.
  if (readError != null) throw readError

  // The side and default RPE the screen shows, as last read.
  const draft = useCallback<PlanActions['draft']>((entry) => planDraft(stored?.settings.trainingMode ?? EMPTY.side, stored?.settings.defaultRpe ?? EMPTY.defaultRpe, entry), [stored])

  const add = useCallback<PlanActions['add']>(
    (weekday, entry, chosen) =>
      sliding(slide, async () => {
        // The side as stored at the moment of the tap, which the screen shows.
        const side = await activeSide(db)
        const { sets, reps, targetRpe, repsHigh } = chosen
        // The form's numbers win, even if the side changed while it was open. No `repsHigh` key at all for fixed reps.
        const item = { weekday, exerciseId: entry.exerciseId, sets, reps, targetRpe, ...(repsHigh != null ? { repsHigh } : {}) }
        await addPlanItem(db, item, entry.library?.name ?? null, side)
      }),
    [db, slide],
  )

  const addOnce = useCallback<PlanActions['addOnce']>(
    (weekday, entry) =>
      // One transaction: the check, the exercise's row and the plan item stand or fall together.
      db.transaction('rw', db.exercises, db.planItems, db.settings, async () => {
        const name = entry.library?.name ?? null
        const side = await activeSide(db)
        // The row a catalogue name would be saved to (the oldest live one, as resolveCatalogue picks it), if it has one yet.
        const rowId = name == null ? entry.exerciseId : ((await db.exercises.toArray()).find((e) => !e.archived && e.name.toLowerCase() === name.toLowerCase())?.id ?? null)
        if (rowId != null && (await planItemsOn(db, weekday, side)).some((p) => p.exerciseId === rowId)) return 'ALREADY_THERE'
        await addPlanItem(db, await newItem(db, weekday, entry, side), name, side)
        return 'ADDED'
      }),
    [db],
  )

  const save = useCallback<PlanActions['save']>(
    async (existing, exercise, sets, reps, targetRpe, repsHigh) => {
      await updatePlanItem(db, existing.id, { exerciseId: exercise ? exercise.exerciseId : existing.exerciseId, sets, reps, targetRpe, ...(repsHigh != null ? { repsHigh } : {}) }, exercise?.library?.name ?? null)
    },
    [db],
  )

  const remove = useCallback<PlanActions['remove']>(
    (item) =>
      sliding(slide, async () => {
        await deletePlanItem(db, item.id)
      }),
    [db, slide],
  )

  const move = useCallback<PlanActions['move']>(
    (item, direction) =>
      sliding(slide, () => movePlanItem(db, item, direction)),
    [db, slide],
  )

  // The pair's two rows keep their places; only how they are drawn changes, so nothing slides.
  const setSupersetLink = useCallback<PlanActions['setSuperset']>((item, linked) => setSuperset(db, item.id, linked), [db])

  // 1.29: read and written in one transaction, so the swap is worked out on the plan as it is stored now.
  const swapAround = useCallback<PlanActions['swapAround']>(
    (item, choice) =>
      db.transaction('rw', db.exercises, db.planItems, db.settings, db.skips, async () => {
        const [settings, rows] = await Promise.all([getSettings(db), db.exercises.toArray()])
        const side = sideOf(item)
        const plan = await planFor(db, side)
        const exercises = rows.map((row) => exerciseToJs(row as PlanExercise))
        const exercise = exercises.find((e) => e.id === item.exerciseId)
        if (exercise == null) return NOTHING_SWAPPED
        const change = grit.injurySwap(exercise, choice, plan.map(planItemToJs), exercises, side, [...settings.injured])
        if (change.changed) await applyPlanChange(db, change)
        return change.message
      }),
    [db],
  )

  const addCustomExercise = useCallback<PlanActions['addCustomExercise']>((exercise) => createCustomExercise(db, exercise), [db])

  const setBaseline = useCallback<PlanActions['setBaseline']>(
    async (exerciseId, text) => {
      const e1rmKg = grit.parseBaselineKg(text)
      if (e1rmKg == null) return
      if (exerciseId !== 0) {
        await db.baselines.put({ exerciseId, e1rmKg, date: today() })
        return
      }
      // The catalogue's strict press: its row and its best land together or not at all.
      await db.transaction('rw', db.exercises, db.baselines, async () => {
        const id = await resolveCatalogue(db, catalogueStrictPress().name)
        await db.baselines.put({ exerciseId: id, e1rmKg, date: today() })
      })
    },
    [db, today],
  )

  const state = useMemo(() => (stored ? build(stored) : EMPTY), [stored])
  return { loading: stored == null, ...state, draft, add, addOnce, save, remove, move, setSuperset: setSupersetLink, swapAround, addCustomExercise, setBaseline }
}
