import { useEffect, useRef, useState, type ReactNode } from 'react'
import type { GritDb } from '../../db/db'
import { setUnit, type LoadUnit, type PlateCount } from '../../db/schema'
import { todayIso } from '../../domain'
import { haptic } from '../../platform/haptics'
import { otherSideLine } from '../../state/sides'
import { useToday, type TodayActions, type TodayItem, type TodayState } from '../../state/useToday'
import { useWelcomeBack } from '../../state/useWelcomeBack'
import { SecondaryButton } from '../../ui/components/Button'
import { EmptyState } from '../../ui/components/EmptyState'
import { AddIcon, FitnessCenterIcon } from '../../ui/components/icons'
import { ScreenHeader } from '../../ui/components/ScreenHeader'
import { ModeLabel } from '../../ui/components/ModeLabel'
import { Snackbar } from '../../ui/components/Snackbar'
import { afterTransition, slideName, withTransition } from '../../ui/viewTransition'
import { BackupReminderCard } from './BackupReminderCard'
import { CloudCards } from '../cloud/CloudCards'
import { ExerciseCard, ExerciseRow, type NextStep } from './ExerciseCard'
import { StartSessionCard, SummaryCard } from './SessionCards'
import { WelcomeBackCard } from '../coach/WelcomeBackCard'
import { ExercisePicker } from '../library/ExercisePicker'
import { TypoDialog } from './TodayDialogs'
import { PlateCountSheet, plateNote } from './PlateCount'
import { SkippedTodayLine, SkipReasonSheet, UNDO, skippedMessage, swappedTodayMessage } from './SkipToday'
import './today.css'

export type TodayScreenProps = {
  db: GritDb
  onOpenCoach: () => void
  /** The real clock, as `YYYY-MM-DD`. Default is the device's local date. */
  today?: () => string
  /** Fires after each saved set (true for a main lift or variation), so a rest timer can start. */
  onSetLogged?: (isMainOrVariation: boolean) => void
  /** Opens Settings, for the backup reminder. Without it there is no reminder. */
  onOpenSettings?: () => void
  /** A card shown above the start card, before the backup reminder: the install card. */
  banner?: ReactNode
  /** Opens Plan, after "My goals have changed" on the welcome-back card. */
  onOpenPlan?: () => void
  /** Opens the plan builder, after "My goals have changed" on the bodybuilding side's welcome-back card. */
  onOpenBuilder?: () => void
  /** Opens an exercise's history screen straight from Today's row menu (1.27). */
  onOpenExercise?: (exerciseId: number) => void
}

/** The logging screen with a session of its own: start card, the session's exercises, or the finish summary. */
export function TodayScreen({ onSetLogged, ...props }: TodayScreenProps) {
  const session = useToday(props.db, props.today ?? todayIso, onSetLogged)
  return <TodayView session={session} {...props} />
}

export type TodayViewProps = Omit<TodayScreenProps, 'onSetLogged'> & {
  /** The session to show, from `useToday`: the app's shell keeps one for the Today and Exercises tabs alike. */
  session: TodayState & TodayActions
}

/** The logging screen over a session kept elsewhere, so that it outlives the screen. */
export function TodayView({ session, db, onOpenCoach, today = todayIso, onOpenSettings, banner, onOpenPlan, onOpenBuilder, onOpenExercise }: TodayViewProps) {
  const welcome = useWelcomeBack(db, today)
  const notice = (
    <>
      {banner}
      {/* 1.31: the cloud backup's code to save, or its seven days without a backup. */}
      <CloudCards db={db} today={today()} />
      {onOpenSettings && <BackupReminderCard db={db} today={today()} onBackUp={onOpenSettings} />}
    </>
  )
  return <TodayContent state={session} actions={session} onOpenCoach={onOpenCoach} onOpenExercise={onOpenExercise} notice={notice} welcome={<WelcomeBackCard welcome={welcome} onOpenPlan={onOpenPlan} onOpenBuilder={onOpenBuilder} />} />
}

function dateParts(isoDate: string): { weekday: string; day: string; month: string } {
  const parts = new Intl.DateTimeFormat(undefined, { weekday: 'long', day: 'numeric', month: 'long', timeZone: 'UTC' }).formatToParts(new Date(`${isoDate}T00:00:00Z`))
  const part = (type: string) => parts.find((p) => p.type === type)?.value ?? ''
  return { weekday: part('weekday'), day: part('day'), month: part('month') }
}

/** Whether Today offers "Skip today" for this row (1.13): a planned exercise with nothing logged. */
const canSkip = (item: TodayItem) => item.planned != null && item.sets.length === 0

/** Planned sets still to do, or an added exercise with nothing logged yet. */
const hasWorkLeft = (item: TodayItem) => (item.targetSets != null ? !item.isComplete : item.sets.length === 0)

export type TodayContentProps = {
  state: TodayState
  actions: TodayActions
  onOpenCoach: () => void
  /** Opens an exercise's history screen straight from Today's row menu (1.27). */
  onOpenExercise?: (exerciseId: number) => void
  /** Shown above the start card or the summary, never while a session is being logged. */
  notice?: ReactNode
  /** The welcome-back card: first on the screen, above the start card or the first exercise. */
  welcome?: ReactNode
}

const SAVE_FAILED = "Couldn't save — try again."

/** How long a snackbar stays: the Snackbar's own default, also for the skip's, which has Undo. */
const SNACKBAR_MS = 4000

/** The Today screen without its data source. A write that fails says so; it never fails silently. */
export function TodayContent({ state, actions: raw, onOpenCoach, onOpenExercise, notice, welcome }: TodayContentProps) {
  const { items } = state
  // The snackbar's message: a failed write, or a skip with its Undo (1.13). The newest replaces the one on screen, and each
  // new one shows afresh (its id changes, also when the text repeats).
  const [note, setNote] = useState<{ id: number; text: string; undoSkipId?: number } | null>(null)
  const noteCount = useRef(0)
  const say = (text: string, undoSkipId?: number) => setNote({ id: ++noteCount.current, text, undoSkipId })
  const failed = () => say(SAVE_FAILED)
  const reported =
    <A extends unknown[]>(action: (...args: A) => Promise<void>) =>
    (...args: A) =>
      action(...args).catch(failed)
  const actions: TodayActions = {
    ...raw,
    startSession: reported(raw.startSession),
    logSet: reported(raw.logSet),
    confirmPending: reported(raw.confirmPending),
    setMissPoint: reported(raw.setMissPoint),
    deleteSet: reported(raw.deleteSet),
    applyTarget: reported(raw.applyTarget),
    dismissTarget: reported(raw.dismissTarget),
    finishSession: reported(raw.finishSession),
    undoSkip: reported(raw.undoSkip),
    bringBack: reported(raw.bringBack),
    // The exercise slides out and the rows below close up (stage 3).
    removeExercise: (exerciseId) => withTransition(() => raw.removeExercise(exerciseId)),
  }
  const { resolved } = state
  const inSession = state.sessionId != null && state.summary == null
  const [activeId, setActiveId] = useState<number | null>(null)
  const [picking, setPicking] = useState(false)
  // The exercise whose reason sheet is open (1.13).
  const [skippingId, setSkippingId] = useState<number | null>(null)
  // The exercise whose plate sheet is open (1.17), under the key it opened with, the unit it was in then and whether it
  // had sets in that unit: a choice applies when tapped, so the live values change under the open sheet, and the note is
  // about the unit the sheet opened in.
  const [plating, setPlating] = useState<{ id: number; from: LoadUnit; hadSets: boolean } | null>(null)
  const setPlateCount = raw.setPlateCount
  const openPlates = (item: TodayItem) => {
    const from = setUnit(item)
    setPlating({ id: item.exercise.id, from, hadSets: item.sets.some((s) => setUnit(s) === from) || item.lastWeightKg != null })
  }
  // Offered only where the exercise may count plates and the screen can store the choice: never in the guide, which
  // draws this screen with actions that have none.
  const countPlates = (item: TodayItem) => (item.plateOffered && setPlateCount ? () => openPlates(item) : undefined)
  const setSingleSided = raw.setSingleSided
  const toggleSingleSided = (item: TodayItem) =>
    item.singleSidedOffered && setSingleSided
      ? () => {
          void setSingleSided(item.exercise.id, !item.singleSided).catch(failed)
        }
      : undefined
  const { weekday, day, month } = dateParts(state.date)

  // A catalogue exercise added without a row changes id when its first set saves the row: follow it.
  const chosenId = activeId != null ? (resolved[activeId] ?? activeId) : null
  /** Whether [id] is already on screen in the session (as drawn before the add). */
  const inSessionAlready = (id: number) => items.some((i) => i.exercise.id === (resolved[id] ?? id))
  useEffect(() => {
    if (chosenId !== activeId) setActiveId(chosenId)
  }, [chosenId, activeId])
  // Its card keeps the key it was added under, so it is the same card before and after: no jump, no lost state.
  const keyOf = (item: TodayItem) => Object.keys(resolved).find((standIn) => resolved[Number(standIn)] === item.exercise.id) ?? item.exercise.id

  /** In a superset (1.24) the card to open is the exercise whose turn it is, from the sets logged today. */
  const turnOf = (item: TodayItem | undefined): TodayItem | undefined => {
    const pair = item?.superset
    if (item == null || pair == null || pair.due == null || pair.due === pair.half) return item
    return items.find((i) => i.exercise.id === pair.partnerId) ?? item
  }
  // The exercise being logged: the one the lifter chose, else the first with sets left to do.
  const active = items.find((i) => i.exercise.id === chosenId) ?? turnOf(items.find(hasWorkLeft)) ?? items[items.length - 1]
  const activeExerciseId = active?.exercise.id ?? null
  // Pin it once chosen, so finishing its last set does not whisk the card (and its "where did it stall?") away.
  useEffect(() => {
    if (activeId == null && activeExerciseId != null) setActiveId(activeExerciseId)
  }, [activeId, activeExerciseId])

  // A superset's set was logged and it is the other exercise's turn (1.24): its card opens, once the logged set has slid
  // into place. A request made before this screen was drawn (another tab meanwhile) is not followed again.
  const openRequest = state.openRequest
  const followed = useRef(openRequest?.n ?? 0)
  useEffect(() => {
    if (openRequest == null || openRequest.n === followed.current) return
    followed.current = openRequest.n
    afterTransition(() => withTransition(() => setActiveId(openRequest.exerciseId)))
  }, [openRequest])

  const activeCard = useRef<HTMLDivElement>(null)
  useEffect(() => {
    // After any slide (stage 3): a scroll under the moving pictures would make the screen jump when they land.
    if (inSession && activeExerciseId != null) {
      const reduced =
        document.documentElement.dataset.motion === 'off' ||
        (typeof window.matchMedia === 'function' && window.matchMedia('(prefers-reduced-motion: reduce)').matches)
      afterTransition(() => activeCard.current?.scrollIntoView?.({ block: 'nearest', behavior: reduced ? 'auto' : 'smooth' }))
    }
  }, [inSession, activeExerciseId])

  // The reason sheet closes by itself if the row can no longer be skipped (a set was logged meanwhile, or it left the plan).
  const skipping = skippingId != null ? items.find((i) => i.exercise.id === skippingId) : undefined
  const skippable = skipping != null && canSkip(skipping)
  useEffect(() => {
    if (skippingId != null && !state.loading && !skippable) setSkippingId(null)
  }, [skippingId, skippable, state.loading])
  const skipToday = (item: TodayItem) => (canSkip(item) ? () => setSkippingId(item.exercise.id) : undefined)
  // Swap for today only (1.27): skips the planned exercise with BUSY and adds the chosen substitute to today's session.
  const [swappingId, setSwappingId] = useState<number | null>(null)
  const swapping = swappingId != null ? items.find((i) => i.exercise.id === swappingId) : undefined
  const swappable = swapping != null && canSkip(swapping)
  useEffect(() => {
    if (swappingId != null && !state.loading && !swappable) setSwappingId(null)
  }, [swappingId, swappable, state.loading])
  const swapToday = (item: TodayItem) => (canSkip(item) ? () => setSwappingId(item.exercise.id) : undefined)
  const openHistory = (item: TodayItem) => (onOpenExercise && item.exercise.id > 0 ? () => onOpenExercise(item.exercise.id) : undefined)
  /** An answer in the sheet: the exercise is skipped, and the snackbar offers Undo once it is stored. It ticks (useToday). */
  const chooseReason = (item: TodayItem, reason: Parameters<TodayActions['skip']>[2]) => {
    setSkippingId(null)
    raw
      .skip(item.exercise.id, item.planned?.id ?? null, reason)
      .then((done) => {
        if (done) say(skippedMessage(done.name), done.skipId)
      })
      .catch(failed)
  }
  const applySwap = (item: TodayItem, pickId: number | null) => {
    if (pickId == null || pickId === item.exercise.id) return
    raw
      .skip(item.exercise.id, item.planned?.id ?? null, 'BUSY')
      .then((done) => {
        if (done) say(swappedTodayMessage(done.name), done.skipId)
      })
      .catch(failed)
  }
  // The plate sheet follows a catalogue exercise across to its row, which choosing plates may have just made.
  const platingItem = plating != null ? items.find((i) => i.exercise.id === (resolved[plating.id] ?? plating.id)) : undefined
  const platingShown = platingItem != null && platingItem.plateOffered === true && setPlateCount != null
  useEffect(() => {
    // Gone from the list (removed, or the day moved on): nothing to set.
    if (plating != null && !state.loading && !platingShown) setPlating(null)
  }, [plating, platingShown, state.loading])
  /** A choice in the plate sheet: stored at once. A failed save says so, and the sheet's mark goes back to what is stored. */
  const choosePlates = (item: TodayItem, value: PlateCount) =>
    setPlateCount!(item.exercise.id, value).catch((e: unknown) => {
      failed()
      throw e
    })
  const skippedLine = state.skippedToday.length > 0 && <SkippedTodayLine skipped={state.skippedToday} onBringBack={(id) => void actions.bringBack(id)} />

  function nextStep(index: number): NextStep {
    const upNext = turnOf([...items.slice(index + 1), ...items.slice(0, index)].find(hasWorkLeft))
    return upNext ? { label: `Next: ${upNext.exercise.name}`, onClick: () => withTransition(() => setActiveId(upNext.exercise.id)) } : { label: 'Finish session', onClick: () => void actions.finishSession() }
  }

  return (
    <section className="screen today-screen">
      <ScreenHeader
        title="Today"
        eyebrow={`${weekday} ${day} ${month}`}
        label={<ModeLabel />}
        actions={inSession && <SecondaryButton className="today-finish" text="Finish" onClick={() => void actions.finishSession()} compact />}
      />
      <div className="screen-body">
        {!state.loading && state.sessionId != null && state.side !== state.activeSide && <p className="today-other-side body-medium">{otherSideLine(state.side)}</p>}
        {!state.loading && state.summary == null && welcome}
        {!state.loading && !inSession && notice}
        {state.loading ? null : state.summary != null ? (
          <SummaryCard summary={state.summary} onOpenCoach={onOpenCoach} onKeepLogging={actions.dismissSummary} />
        ) : state.sessionId == null ? (
          <>
            <StartSessionCard
              items={items}
              dayName={weekday}
              onStart={(bodyweightKg, readiness) => void actions.startSession(bodyweightKg, readiness)}
              onSkipToday={(item) => skipToday(item)?.()}
              skipped={state.skippedToday.length}
              onCountPlates={setPlateCount ? openPlates : undefined}
            />
            {skippedLine}
          </>
        ) : (
          <>
            {(() => {
              const plannedTotal = items.reduce((n, i) => n + (i.targetSets ?? 0), 0)
              const doneSets = items.reduce((n, i) => n + i.sets.length, 0)
              if (plannedTotal <= 0) return null
              const pct = Math.min(100, Math.round((doneSets / plannedTotal) * 100))
              const complete = doneSets >= plannedTotal
              return (
                <div className="today-progress" role="progressbar" aria-label="Workout progress" aria-valuenow={doneSets} aria-valuemin={0} aria-valuemax={plannedTotal}>
                  <div className="today-progress-head">
                    <span className="label-small today-progress-label">{complete ? 'Workout complete' : 'Session progress'}</span>
                    <span className="label-small today-progress-count">{`${doneSets} / ${plannedTotal} sets`}</span>
                  </div>
                  <div className="today-progress-track">
                    <div className={`today-progress-fill${complete ? ' today-progress-fill-done' : ''}`} style={{ width: `${pct}%` }} />
                  </div>
                </div>
              )
            })()}
            {items.map((item, i) =>
              item === active ? (
                <div key={keyOf(item)} ref={activeCard} className="today-item" {...slideName(`item-${keyOf(item)}`)}>
                  <ExerciseCard
                    item={item}
                    position={i + 1}
                    count={items.length}
                    weightStepKg={state.weightStepKg}
                    changePlates={state.changePlates}
                    next={nextStep(i)}
                    actions={actions}
                    side={state.side}
                    today={state.date}
                    onSkipToday={skipToday(item)}
                    onSwapToday={swapToday(item)}
                    onOpenHistory={openHistory(item)}
                    onCountPlates={countPlates(item)}
                    onToggleSingleSided={toggleSingleSided(item)}
                    prSetIds={state.prSetIds}
                  />
                </div>
              ) : (
                <div key={keyOf(item)} className="today-item" {...slideName(`item-${keyOf(item)}`)}>
                  <ExerciseRow
                    item={item}
                    onClick={() => withTransition(() => setActiveId(item.exercise.id))}
                    onSkipToday={skipToday(item)}
                    onSwapToday={swapToday(item)}
                    onOpenHistory={openHistory(item)}
                    onCountPlates={countPlates(item)}
                    onToggleSingleSided={toggleSingleSided(item)}
                  />
                </div>
              ),
            )}
            {items.length === 0 && <EmptyState icon={<FitnessCenterIcon />} title="No exercises yet" body="Add what you are training today and log it set by set." />}
            <SecondaryButton className="today-add" text="Add exercise" onClick={() => setPicking(true)} icon={<AddIcon />} />
            {skippedLine}
          </>
        )}
      </div>

      {state.pending && <TypoDialog pending={state.pending} onConfirm={() => void actions.confirmPending()} onEdit={actions.cancelPending} />}

      {/* Back, Escape or a tap outside cancels: nothing is stored. */}
      {skipping && skippable && <SkipReasonSheet name={skipping.exercise.name} onReason={(reason) => chooseReason(skipping, reason)} onDismiss={() => setSkippingId(null)} />}

      {swapping && swappable && (
        <ExercisePicker
          title={`Swap ${swapping.exercise.name}`}
          exercises={state.exercises}
          recentIds={state.recentIds}
          onPick={(entry) => {
            const target = swapping
            setSwappingId(null)
            withTransition(() => {
              let id: number | null = null
              if (entry.library) id = actions.addFromCatalogue(entry.library.name)
              else if (entry.exerciseId != null) {
                actions.addExercise(entry.exerciseId)
                id = entry.exerciseId
              }
              if (id != null && id !== target.exercise.id) {
                haptic('tick')
                setActiveId(id)
                applySwap(target, id)
              }
            })
          }}
          onCreateCustom={(exercise) =>
            raw.createExercise(
              exercise,
              (id) => {
                if (id != null && id !== swapping.exercise.id) {
                  haptic('tick')
                  setActiveId(id)
                  applySwap(swapping, id)
                }
              },
              () => setSwappingId(null),
            )
          }
          onDismiss={() => setSwappingId(null)}
          onCreateFailedWhileClosed={failed}
        />
      )}

      {platingShown && (
        <PlateCountSheet
          name={platingItem.exercise.name}
          current={platingItem.plateCount ?? 'OFF'}
          note={plateNote(plating!.from, setUnit(platingItem), plating!.hadSets)}
          onChoose={(value) => choosePlates(platingItem, value)}
          onDismiss={() => setPlating(null)}
        />
      )}

      {picking && (
        <ExercisePicker
          title="Add exercise"
          exercises={state.exercises}
          recentIds={state.recentIds}
          // Picking one already in the session just opens its card, with no buzz. A new one ticks once it is added; the
          // picker answers once, so once.
          onPick={(entry) => {
            // The picker closes at once, as before; the exercise then slides into the session (stage 3).
            setPicking(false)
            withTransition(() => {
              let id: number | null = null
              if (entry.library) id = actions.addFromCatalogue(entry.library.name)
              else if (entry.exerciseId != null) {
                actions.addExercise(entry.exerciseId)
                id = entry.exerciseId
              }
              if (id != null && !inSessionAlready(id)) haptic('tick')
              setActiveId(id)
            })
          }}
          // The picker closes once the exercise is made, and it then slides in with its card open, like a picked one.
          // If making it fails, the picker's create form stays with what was typed, and says so.
          onCreateCustom={(exercise) =>
            raw.createExercise(
              exercise,
              (id) => {
                if (id != null && !inSessionAlready(id)) haptic('tick')
                setActiveId(id)
              },
              () => setPicking(false),
            )
          }
          onDismiss={() => setPicking(false)}
          onCreateFailedWhileClosed={failed}
        />
      )}

      <Snackbar
        message={note?.text ?? null}
        showId={note?.id}
        actionLabel={note?.undoSkipId != null ? UNDO : undefined}
        // Undo takes back the skip and its still-open card; an answered card stays.
        onAction={() => {
          if (note?.undoSkipId != null) void actions.undoSkip(note.undoSkipId)
          setNote(null)
        }}
        // Undo is on offer for the usual snackbar time.
        durationMs={SNACKBAR_MS}
        onDismiss={() => setNote(null)}
      />
    </section>
  )
}
