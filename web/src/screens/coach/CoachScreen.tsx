import type { ReactNode } from 'react'
import type { GritDb } from '../../db/db'
import { todayIso } from '../../domain'
import { useCoach, type CoachActions, type CoachState, type InjuryNote } from '../../state/useCoach'
import { useWelcomeBack } from '../../state/useWelcomeBack'
import { AdviceCard } from '../../ui/components/AdviceCard'
import { EmptyState } from '../../ui/components/EmptyState'
import { PrimaryButton } from '../../ui/components/Button'
import { Card } from '../../ui/components/Card'
import { BoltIcon, HealthAndSafetyIcon } from '../../ui/components/icons'
import { ScreenHeader } from '../../ui/components/ScreenHeader'
import { ModeLabel } from '../../ui/components/ModeLabel'
import { Snackbar } from '../../ui/components/Snackbar'
import { slideName } from '../../ui/viewTransition'
import { CoachAdviceCard } from './CoachAdviceCard'
import { WelcomeBackCard } from './WelcomeBackCard'
import './coach.css'

export type CoachScreenProps = {
  db: GritDb
  /** The real clock, as `YYYY-MM-DD`. Default is the device's local date. */
  today?: () => string
  /** Opens Plan, after "My goals have changed" on the welcome-back card. */
  onOpenPlan?: () => void
  /** Opens the plan builder, after "My goals have changed" on the bodybuilding side's welcome-back card. */
  onOpenBuilder?: () => void
  /** Opens the check-in, from its card on the bodybuilding side. */
  onOpenCheckIn?: () => void
}

export const CHECK_IN_TITLE = 'Time for your check-in'
export const CHECK_IN_LINE = 'Four weeks on this plan. Mark the body parts that stand out; everything else stays on track.'

/**
 * A check-in is due (bodybuilding side, stage 3). It has no dismiss: a check-in with nothing marked is a valid answer
 * and takes two taps.
 */
export function CheckInDueCard({ onCheckIn }: { onCheckIn: () => void }) {
  return (
    <Card className="checkin-due">
      <section aria-label="Check-in">
        <h2 className="headline-small">{CHECK_IN_TITLE}</h2>
        <p className="body-medium">{CHECK_IN_LINE}</p>
      </section>
      <PrimaryButton text="Check in" onClick={onCheckIn} />
    </Card>
  )
}

/** "Squat", "Squat and Leg press", "Squat, Leg press and Lunge". */
const listed = (names: readonly string[]) => (names.length <= 1 ? (names[0] ?? '') : `${names.slice(0, -1).join(', ')} and ${names[names.length - 1]}`)

/** The line every injury card ends with: the form guides' own advice. */
export const INJURY_ADVICE = 'For an injury, check with a doctor or physiotherapist.'

/** What an injury card says of the plan: which exercises load the joint, and what the coach does about it. */
export function injuryBody(note: InjuryNote): string {
  const n = note.affected.length
  if (n === 0) return `Nothing in your plan on this side loads it. The coach suggests nothing that does. ${INJURY_ADVICE}`
  const load = n === 1 ? `${note.affected[0]} loads it` : `${n} exercises in your plan load it: ${listed(note.affected)}`
  const held = n === 1 ? 'Its weight is held' : 'Their weight is held'
  const swap = note.swappable > 0 ? ' To swap one, open its ⋮ menu on Plan.' : ''
  return `${load}. ${held}, and the coach suggests nothing that loads it.${swap} ${INJURY_ADVICE}`
}

/**
 * A joint marked as injured (1.29), over the advice: what in the plan loads it and what the coach does about it. It is
 * no suggestion (the count over the feed leaves it out) and has no Dismiss: "Healed" takes the mark off.
 */
export function InjuryCard({ note, onHealed }: { note: InjuryNote; onHealed?: () => void }) {
  return (
    <AdviceCard
      tone="warning"
      icon={<HealthAndSafetyIcon />}
      tag="Injury"
      title={`Working around your ${note.label.toLowerCase()}`}
      body={injuryBody(note)}
      secondaryAction={onHealed ? 'Healed' : undefined}
      onSecondary={onHealed}
    />
  )
}

/** The coach's open advice for the side the app is on, most urgent first. Nothing changes until the lifter taps Apply. */
export function CoachScreen({ db, today = todayIso, onOpenPlan, onOpenBuilder, onOpenCheckIn = () => {} }: CoachScreenProps) {
  const coach = useCoach(db, today)
  const welcome = useWelcomeBack(db, today)
  return (
    <CoachContent
      state={coach}
      actions={coach}
      welcome={<WelcomeBackCard welcome={welcome} onOpenPlan={onOpenPlan} onOpenBuilder={onOpenBuilder} />}
      checkIn={coach.checkInDue ? <CheckInDueCard onCheckIn={onOpenCheckIn} /> : undefined}
    />
  )
}

export type CoachContentProps = {
  state: CoachState
  actions: CoachActions
  /** The welcome-back card, at the top of the feed. */
  welcome?: ReactNode
  /** The check-in card when one is due, under the welcome-back card and above the advice. */
  checkIn?: ReactNode
}

/** The Coach screen without its data source. */
export function CoachContent({ state, actions, welcome, checkIn }: CoachContentProps) {
  const count = state.cards.length
  const eyebrow = state.loading ? undefined : count === 0 ? 'Nothing open' : count === 1 ? '1 open suggestion' : `${count} open suggestions`
  return (
    <section className="screen">
      <ScreenHeader title="Coach" eyebrow={eyebrow} label={<ModeLabel />} />
      <div className="screen-body">
        {welcome}
        {checkIn}
        {(state.injuries ?? []).map((note) => (
          <div key={note.joint} {...slideName(`injury-${note.joint}`)}>
            <InjuryCard note={note} onHealed={actions.healed ? () => void actions.healed?.(note.joint) : undefined} />
          </div>
        ))}
        {!state.loading && count === 0 && checkIn == null && (state.injuries ?? []).length === 0 && (
          <EmptyState icon={<BoltIcon />} title="No advice right now. Keep logging." body="The coach looks at your training each time you finish a session." />
        )}
        {state.cards.map((card) => (
          <div key={card.advice.id} {...slideName(`advice-${card.advice.id}`)}>
            <CoachAdviceCard card={card} side={state.side} onApply={(choice) => void actions.apply(card.advice.id, choice)} onDismiss={() => void actions.dismiss(card.advice.id)} />
          </div>
        ))}
      </div>
      {/* The newest confirmation replaces the one on screen. */}
      <Snackbar message={state.message?.text ?? null} showId={state.message?.id} onDismiss={actions.clearMessage} />
    </section>
  )
}
