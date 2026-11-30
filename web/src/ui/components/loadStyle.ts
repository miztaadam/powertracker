import type { LoadUnit } from '../../db/schema'
import { grit } from '../../domain'
import { formatKg } from './format'

/**
 * How an exercise's weight field is interpreted and labelled on screen (1.27):
 * - `assisted`: counterweight machine ("Assisted pull-up", "Assisted dip") where less weight is stronger.
 * - `bodyweight`: bodyweight-first catalogue lift ("Chest dip", "Pull-up") where 0 = BW and > 0 = added kg.
 * - `dumbbell`: dumbbell-first catalogue lift where weight is per dumbbell (each hand).
 * - `standard`: barbell, cable, machine, kettlebell, etc.
 */
export type ExerciseLoadStyle = 'standard' | 'bodyweight' | 'dumbbell' | 'assisted'

let equipmentByName: Map<string, string | undefined> | null = null

function normaliseName(name: string): string {
  return name.trim().toLowerCase().replace(/\s+/g, ' ')
}

function primaryEquipment(name: string): string | undefined {
  if (!equipmentByName) {
    equipmentByName = new Map()
    for (const entry of grit.library()) {
      const first = entry.equipment[0]
      equipmentByName.set(normaliseName(entry.name), first)
      for (const alias of entry.aliases) {
        equipmentByName.set(normaliseName(alias), first)
      }
    }
  }
  return equipmentByName.get(normaliseName(name))
}

/** Matches `WarmUp.isAssisted`: the word "assisted" in the exercise name (machine counterweight). */
export function isAssistedName(name: string): boolean {
  const n = normaliseName(name)
  return n === 'assisted' || n.startsWith('assisted ') || n.includes(' assisted') || n.includes('-assisted')
}

export function loadStyleOf(name: string, isBuiltIn: boolean): ExerciseLoadStyle {
  if (isAssistedName(name)) return 'assisted'
  if (!isBuiltIn) return 'standard'
  const first = primaryEquipment(name)
  if (first === 'BODYWEIGHT') return 'bodyweight'
  if (first === 'DUMBBELL') return 'dumbbell'
  return 'standard'
}

/** Subtle helper line shown on Today's open card for bodyweight, dumbbell, and assisted exercises. */
export function loadHint(style: ExerciseLoadStyle, unit: LoadUnit = 'KG'): string | null {
  if (style === 'assisted') return 'Assistance weight · less is stronger'
  if (unit === 'PLATES') return null
  if (style === 'bodyweight') return '0 = bodyweight, or enter added kg'
  if (style === 'dumbbell') return 'Weight per dumbbell (each hand)'
  return null
}

/** Formats the load portion of a set row ("BW", "BW + 10", "30 assist", "plate 6 assist", or "150"). */
export function formatLoadValue(weightKg: number, unit: LoadUnit = 'KG', style: ExerciseLoadStyle = 'standard'): string {
  if (unit === 'PLATES') {
    const base = grit.plateText(weightKg)
    return style === 'assisted' ? `${base} assist` : base
  }
  if (style === 'bodyweight') {
    return weightKg <= 0 ? 'BW' : `BW + ${formatKg(weightKg)}`
  }
  if (style === 'assisted') {
    return `${formatKg(weightKg)} assist`
  }
  return formatKg(weightKg)
}

/** Spoken load phrase for screen readers. */
export function spokenLoadValue(weightKg: number, unit: LoadUnit = 'KG', style: ExerciseLoadStyle = 'standard'): string {
  if (unit === 'PLATES') {
    const base = grit.plateSpoken(weightKg)
    return style === 'assisted' ? `${base} assistance` : base
  }
  if (style === 'bodyweight') {
    return weightKg <= 0 ? 'bodyweight' : `bodyweight plus ${formatKg(weightKg)} kg`
  }
  if (style === 'assisted') {
    return `${formatKg(weightKg)} kg assistance`
  }
  return `${formatKg(weightKg)} kg`
}
