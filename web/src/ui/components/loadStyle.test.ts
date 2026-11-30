import { describe, expect, it } from 'vitest'
import { formatLoadValue, isAssistedName, loadHint, loadStyleOf, spokenLoadValue } from './loadStyle'

describe('loadStyle', () => {
  it('classifies bodyweight, dumbbell, assisted, and standard exercises', () => {
    expect(loadStyleOf('Chest dip', true)).toBe('bodyweight')
    expect(loadStyleOf('Pull-up', true)).toBe('bodyweight')
    expect(loadStyleOf('Dumbbell bench press', true)).toBe('dumbbell')
    expect(loadStyleOf('Assisted dip', true)).toBe('assisted')
    expect(loadStyleOf('Assisted pull-up', true)).toBe('assisted')
    expect(loadStyleOf('Band-assisted pull-up', true)).toBe('assisted')
    expect(loadStyleOf('My assisted row', false)).toBe('assisted')
    expect(loadStyleOf('Bench', true)).toBe('standard')
    expect(loadStyleOf('Squat', true)).toBe('standard')
    expect(isAssistedName('Assisted chin-up')).toBe(true)
    expect(isAssistedName('Chest dip')).toBe(false)
  })

  it('formats and speaks BW, BW+, and assist loads cleanly', () => {
    expect(formatLoadValue(0, 'KG', 'bodyweight')).toBe('BW')
    expect(formatLoadValue(10, 'KG', 'bodyweight')).toBe('BW + 10')
    expect(formatLoadValue(30, 'KG', 'assisted')).toBe('30 assist')
    expect(formatLoadValue(6, 'PLATES', 'assisted')).toBe('plate 6 assist')
    expect(formatLoadValue(150, 'KG', 'standard')).toBe('150')

    expect(spokenLoadValue(0, 'KG', 'bodyweight')).toBe('bodyweight')
    expect(spokenLoadValue(12.5, 'KG', 'bodyweight')).toBe('bodyweight plus 12.5 kg')
    expect(spokenLoadValue(25, 'KG', 'assisted')).toBe('25 kg assistance')
  })

  it('provides helpful hints for bodyweight, dumbbell, and assisted lifts', () => {
    expect(loadHint('bodyweight', 'KG')).toBe('0 = bodyweight, or enter added kg')
    expect(loadHint('dumbbell', 'KG')).toBe('Weight per dumbbell (each hand)')
    expect(loadHint('assisted', 'KG')).toBe('Assistance weight · less is stronger')
    expect(loadHint('assisted', 'PLATES')).toBe('Assistance weight · less is stronger')
    expect(loadHint('standard', 'KG')).toBeNull()
  })
})
