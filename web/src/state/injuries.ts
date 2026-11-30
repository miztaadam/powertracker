import { grit, type JsExercise } from '../domain'

/** Each joint's name as it reads inside a sentence ("lower back"), by its stored `Joint` name. */
const WORDS = new Map(grit.joints().map((j) => [j.name, j.label.toLowerCase()]))

const NONE: readonly string[] = []

/** The `Joint` names among `injured` that `exercise` loads (1.29), in the joints' own order; the same empty list for none. */
export function loadedJoints(exercise: JsExercise, injured: readonly string[]): readonly string[] {
  if (injured.length === 0) return NONE
  const loaded = grit.injuryLoaded(exercise, [...injured])
  return loaded.length === 0 ? NONE : [...loaded]
}

/** "shoulder", "shoulder and elbow", "shoulder, elbow and wrist". */
export function jointWords(joints: readonly string[]): string {
  const words = joints.map((j) => WORDS.get(j) ?? j.toLowerCase())
  return words.length <= 1 ? (words[0] ?? '') : `${words.slice(0, -1).join(', ')} and ${words[words.length - 1]}`
}

/**
 * The mark on an exercise that loads a joint marked as injured: "Loads your shoulder". It says where the load is, and
 * never that an exercise without it is safe.
 */
export const injuryMark = (joints: readonly string[]): string => `Loads your ${jointWords(joints)}`

/** After the mark on Today's open card: what the coach does about it. */
export const WEIGHT_HELD = 'weight held'

/** A Plan row's menu: opens the exercises that avoid the injured joints. */
export const SWAP_AROUND = 'Swap to work around it'
