package com.powertracker.data

import com.powertracker.data.db.AdviceEntity
import com.powertracker.data.db.AppDatabase
import com.powertracker.domain.model.Advice
import com.powertracker.domain.model.AdvicePayload
import com.powertracker.domain.injury.Joint
import com.powertracker.domain.model.AdviceStatus
import com.powertracker.domain.model.AdviceType
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Open so tests can fake a failing write. */
open class AdviceRepository(private val db: AppDatabase) {
    fun open(): Flow<List<Advice>> = db.advice().observeOpen().map { list -> list.map { it.toDomain() } }

    suspend fun all(): List<Advice> = db.advice().all().map { it.toDomain() }

    open suspend fun insert(advice: List<Advice>) = db.advice().insert(advice.map { it.toEntity() })

    open suspend fun setStatus(id: Long, status: AdviceStatus) = db.advice().setStatus(id, status)

    /**
     * Deletes [date]'s OPEN TARGET advice on both sides (1.29), so that the Today screen works that day's targets out
     * again. A target already applied stays as it was applied.
     */
    open suspend fun forgetOpenTargets(date: LocalDate) {
        db.advice().delete(db.advice().openOf(AdviceType.TARGET, date).map { it.id })
    }
}

/**
 * Marks [joint] as injured, or no longer (1.29). [today]'s open targets are forgotten first and the setting is changed
 * after: it is the change of the setting that makes the Today screen ask the coach again, and by then nothing stored
 * stands in for the target that is now held, or no longer held. Marking a joint already marked changes nothing.
 */
suspend fun setInjury(settings: SettingsRepository, advice: AdviceRepository, joint: Joint, injured: Boolean, today: LocalDate) {
    if ((joint in settings.settings.first().injured) == injured) return
    advice.forgetOpenTargets(today)
    settings.update { it.withInjury(joint, injured) }
}

internal fun Advice.toEntity() = AdviceEntity(
    id, type, lift, createdAt, reason, severity, Json.encodeToString<AdvicePayload>(payload), status, mode,
)

internal fun AdviceEntity.toDomain() = Advice(
    type, lift, createdAt, reason, severity, Json.decodeFromString<AdvicePayload>(payload), status, id, mode,
)
