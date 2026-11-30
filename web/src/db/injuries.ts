import type { GritDb } from './db'
import { getSettings, withInjury, type AppSettings } from './settings'

/**
 * Marks `joint` (a `Joint` name) as injured, or no longer (1.29), and deletes `today`'s OPEN TARGET advice on both
 * sides, in one transaction: the Today screen then works today's targets out again, held or not, as it does after a
 * pain skip. A target already applied today stays as it was applied. Resolves to the settings as stored.
 */
export function setInjury(db: GritDb, joint: string, injured: boolean, today: string): Promise<AppSettings> {
  return db.transaction('rw', [db.settings, db.advice], async () => {
    const current = await getSettings(db)
    const next = withInjury(current, joint, injured)
    if (JSON.stringify(next.injured) === JSON.stringify(current.injured)) return current
    const stale = (await db.advice.where('status').equals('OPEN').toArray()).filter((a) => a.type === 'TARGET' && a.createdAt === today)
    await db.advice.bulkDelete(stale.map((a) => a.id as number))
    await db.settings.put({ key: 'injured', value: next.injured })
    return next
  })
}
