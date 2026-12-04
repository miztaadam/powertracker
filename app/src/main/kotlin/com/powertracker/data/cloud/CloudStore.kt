package com.powertracker.data.cloud

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The cloud backup's state on this phone (1.31), as web/src/cloud/state.ts keeps it. The table is in
 * docs/exec-plans/2026-12-04-cloud-backup.md, "Per-phone state".
 */
data class CloudState(
    /** The normalized 25-character recovery code. */
    val code: String? = null,
    /** A random id of this install. */
    val device: String? = null,
    /** The "Back up automatically" switch. */
    val on: Boolean = true,
    /** The code screen was shown and closed, by any way out. */
    val screenSeen: Boolean = false,
    /** "I've saved it" was tapped, or the code was typed to restore. */
    val codeSaved: Boolean = false,
    /** The next code screen leads with the takeover line. */
    val takenOver: Boolean = false,
    /** This phone restored with a code and must claim it before uploading. */
    val takeoverPending: Boolean = false,
    val lastSuccessAt: Long? = null,
    /** SHA-256 hex of the last uploaded content, hashed with `exportedAt = 0`. */
    val lastHash: String? = null,
    /** When an upload first became needed and had not yet succeeded. */
    val pendingSince: Long? = null,
    val lastAttemptAt: Long? = null,
    /** The server answered UPDATE_GRIT. */
    val updateNeeded: Boolean = false,
)

/**
 * `cloud:*` keys in the app's settings store ([com.powertracker.data.SettingsRepository.store]; one DataStore per file).
 * They live outside AppSettings, as "guide seen" does: a backup file never carries them, and a file restore, which
 * rewrites only the AppSettings keys, keeps them.
 */
class CloudStore(private val store: DataStore<Preferences>) {
    val state: Flow<CloudState> = store.data.map { it.toCloudState() }.distinctUntilChanged()

    suspend fun current(): CloudState = state.first()

    /** Changes the state in one write, from what is stored at that moment. */
    suspend fun update(patch: (CloudState) -> CloudState) {
        store.edit { prefs ->
            val before = prefs.toCloudState()
            val after = patch(before)
            if (after != before) prefs.write(after)
        }
    }

    /** Creates the code and the device id, each only once; returns the state with both. */
    suspend fun ensureCode(): CloudState {
        var result = CloudState()
        store.edit { prefs ->
            val state = prefs.toCloudState()
            result = state.copy(code = state.code ?: CloudCrypto.newCode(), device = state.device ?: UUID.randomUUID().toString())
            if (result != state) prefs.write(result)
        }
        return result
    }

    /** A new code for this phone, after another phone took the old one over. The device id stays. */
    suspend fun startNewCode(nowMs: Long, takenOver: Boolean) = update {
        it.copy(
            code = CloudCrypto.newCode(),
            screenSeen = false,
            codeSaved = false,
            takenOver = takenOver,
            lastHash = null,
            lastSuccessAt = null,
            pendingSince = nowMs,
            takeoverPending = false,
        )
    }

    private companion object {
        val CODE = stringPreferencesKey("cloud:code")
        val DEVICE = stringPreferencesKey("cloud:device")
        val ON = booleanPreferencesKey("cloud:on")
        val SCREEN_SEEN = booleanPreferencesKey("cloud:screenSeen")
        val CODE_SAVED = booleanPreferencesKey("cloud:codeSaved")
        val TAKEN_OVER = booleanPreferencesKey("cloud:takenOver")
        val TAKEOVER_PENDING = booleanPreferencesKey("cloud:takeoverPending")
        val LAST_SUCCESS_AT = longPreferencesKey("cloud:lastSuccessAt")
        val LAST_HASH = stringPreferencesKey("cloud:lastHash")
        val PENDING_SINCE = longPreferencesKey("cloud:pendingSince")
        val LAST_ATTEMPT_AT = longPreferencesKey("cloud:lastAttemptAt")
        val UPDATE_NEEDED = booleanPreferencesKey("cloud:updateNeeded")

        fun Preferences.toCloudState(): CloudState {
            val d = CloudState()
            return CloudState(
                code = this[CODE],
                device = this[DEVICE],
                on = this[ON] ?: d.on,
                screenSeen = this[SCREEN_SEEN] ?: d.screenSeen,
                codeSaved = this[CODE_SAVED] ?: d.codeSaved,
                takenOver = this[TAKEN_OVER] ?: d.takenOver,
                takeoverPending = this[TAKEOVER_PENDING] ?: d.takeoverPending,
                lastSuccessAt = this[LAST_SUCCESS_AT],
                lastHash = this[LAST_HASH],
                pendingSince = this[PENDING_SINCE],
                lastAttemptAt = this[LAST_ATTEMPT_AT],
                updateNeeded = this[UPDATE_NEEDED] ?: d.updateNeeded,
            )
        }

        fun MutablePreferences.write(s: CloudState) {
            put(CODE, s.code)
            put(DEVICE, s.device)
            this[ON] = s.on
            this[SCREEN_SEEN] = s.screenSeen
            this[CODE_SAVED] = s.codeSaved
            this[TAKEN_OVER] = s.takenOver
            this[TAKEOVER_PENDING] = s.takeoverPending
            put(LAST_SUCCESS_AT, s.lastSuccessAt)
            put(LAST_HASH, s.lastHash)
            put(PENDING_SINCE, s.pendingSince)
            put(LAST_ATTEMPT_AT, s.lastAttemptAt)
            this[UPDATE_NEEDED] = s.updateNeeded
        }

        /** Null is stored as no key. */
        fun <T> MutablePreferences.put(key: Preferences.Key<T>, value: T?) {
            if (value != null) this[key] = value else remove(key)
        }
    }
}
