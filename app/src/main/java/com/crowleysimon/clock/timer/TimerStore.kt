package com.crowleysimon.clock.timer

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.crowleysimon.clock.service.AlarmFire
import com.crowleysimon.clock.service.RingingRecovery
import com.crowleysimon.clock.stopwatch.StopwatchState
import java.util.Base64
import kotlinx.coroutines.flow.first

/**
 * Small, atomic snapshots for countdowns, stopwatch, snoozes and consumed alarm
 * ringing. New duration fields are optional; pre-monotonic records stay valid.
 */
class TimerStore(private val dataStore: DataStore<Preferences>) {
    suspend fun load(): List<TimerState> =
        dataStore.data.first()[TIMERS_KEY]?.let(::decode) ?: emptyList()

    suspend fun save(timers: List<TimerState>) {
        dataStore.edit { prefs ->
            if (timers.isEmpty()) prefs.remove(TIMERS_KEY) else prefs[TIMERS_KEY] = encode(timers)
        }
    }

    suspend fun loadSnoozes(): Map<String, Long> =
        dataStore.data.first()[SNOOZES_KEY]?.let(::decodeSnoozes) ?: emptyMap()

    suspend fun saveSnoozes(snoozes: Map<String, Long>) {
        dataStore.edit { prefs ->
            if (snoozes.isEmpty()) prefs.remove(SNOOZES_KEY) else prefs[SNOOZES_KEY] = encodeSnoozes(snoozes)
        }
    }

    suspend fun loadStopwatch(): StopwatchState? = dataStore.data.first()[STOPWATCH_KEY]?.let(::decodeStopwatch)

    suspend fun saveStopwatch(state: StopwatchState) {
        dataStore.edit { prefs ->
            if (state == StopwatchState()) prefs.remove(STOPWATCH_KEY) else prefs[STOPWATCH_KEY] = encodeStopwatch(state)
        }
    }

    suspend fun loadRinging(): RingingRecovery =
        dataStore.data.first()[RINGING_KEY]?.let(::decodeRinging) ?: RingingRecovery()

    /**
     * One transactional edit for a ring transition and its snooze effect. The
     * complete snapshot also keeps active + ordered queue recovery atomic.
     * [snoozes] is omitted by restores which must not overwrite concurrently
     * loaded values; dismiss/snooze always supplies the full target map.
     */
    suspend fun saveRinging(snapshot: RingingRecovery, snoozes: Map<String, Long>? = null) {
        dataStore.edit { prefs ->
            if (snapshot.active == null) {
                prefs.remove(RINGING_KEY)
            } else {
                prefs[RINGING_KEY] = (listOf(snapshot.active) + snapshot.pending)
                    .filterNotNull().joinToString(ENTRY_SEPARATOR, transform = ::encodeFire)
            }
            if (snoozes != null) {
                if (snoozes.isEmpty()) prefs.remove(SNOOZES_KEY)
                else prefs[SNOOZES_KEY] = encodeSnoozes(snoozes)
            }
        }
    }

    private fun encode(timers: List<TimerState>): String = timers.joinToString(ENTRY_SEPARATOR) {
        listOf(
            it.id, it.durationMs, it.endsAt, it.endsAtElapsed, it.bootId,
            it.syncedWallAt, it.remainingAtSync,
        ).joinToString(FIELD_SEPARATOR) { value -> value?.toString().orEmpty() }
    }

    private fun decode(encoded: String): List<TimerState> = encoded.lineSequence().mapNotNull { line ->
        val f = line.split(FIELD_SEPARATOR, limit = 7)
        if (f.size != 3 && f.size != 7) return@mapNotNull null
        val duration = f[1].toLongOrNull() ?: return@mapNotNull null
        val endsAt = f[2].toLongOrNull() ?: return@mapNotNull null
        TimerState(
            id = f[0], durationMs = duration, endsAt = endsAt,
            endsAtElapsed = f.getOrNull(3)?.toLongOrNull(),
            bootId = f.getOrNull(4)?.takeIf { it.isNotEmpty() },
            syncedWallAt = f.getOrNull(5)?.toLongOrNull(),
            remainingAtSync = f.getOrNull(6)?.toLongOrNull(),
        )
    }.toList()

    private fun encodeSnoozes(snoozes: Map<String, Long>): String =
        snoozes.entries.joinToString(ENTRY_SEPARATOR) { (id, fireAt) -> "$id$FIELD_SEPARATOR$fireAt" }

    private fun decodeSnoozes(encoded: String): Map<String, Long> = encoded.lineSequence().mapNotNull { line ->
        val f = line.split(FIELD_SEPARATOR)
        if (f.size != 2) return@mapNotNull null
        val fireAt = f[1].toLongOrNull() ?: return@mapNotNull null
        f[0] to fireAt
    }.toMap()

    private fun encodeStopwatch(state: StopwatchState): String = listOf(
        state.baseMs, state.startedAt, if (state.running) "1" else "0",
        state.laps.joinToString(LAP_SEPARATOR), state.startedAtElapsed, state.bootId,
    ).joinToString(FIELD_SEPARATOR) { it?.toString().orEmpty() }

    private fun decodeStopwatch(encoded: String): StopwatchState? {
        val f = encoded.split(FIELD_SEPARATOR, limit = 6)
        if (f.size != 4 && f.size != 6) return null
        val base = f[0].toLongOrNull() ?: return null
        val startedAt = if (f[1].isEmpty()) null else f[1].toLongOrNull() ?: return null
        val running = when (f[2]) { "1" -> true; "0" -> false; else -> return null }
        val laps = if (f[3].isEmpty()) emptyList() else f[3].split(LAP_SEPARATOR).map {
            it.toLongOrNull() ?: return null
        }
        return StopwatchState(
            baseMs = base, startedAt = startedAt, running = running, laps = laps,
            startedAtElapsed = f.getOrNull(4)?.toLongOrNull(),
            bootId = f.getOrNull(5)?.takeIf { it.isNotEmpty() },
        )
    }

    private fun encodeFire(fire: AlarmFire): String = listOf(
        encodeId(fire.id), fire.firedAtEpochMs, fire.autoStopAtEpochMs,
        if (fire.isOneShot) 1 else 0, if (fire.wasEnabled) 1 else 0,
        if (fire.transitionComplete) 1 else 0, if (fire.wasSnoozed) 1 else 0,
    ).joinToString(FIELD_SEPARATOR) { it?.toString().orEmpty() }

    private fun decodeFire(line: String): AlarmFire? {
        val f = line.split(FIELD_SEPARATOR)
        if (f.size != 7) return null
        val firedAt = f[1].toLongOrNull() ?: return null
        val flags = listOf(f[3], f[4], f[5], f[6])
        if (flags.any { it != "0" && it != "1" }) return null
        return AlarmFire(
            id = decodeId(f[0]) ?: return null,
            firedAtEpochMs = firedAt,
            autoStopAtEpochMs = f[2].toLongOrNull(),
            isOneShot = flags[0] == "1",
            wasEnabled = flags[1] == "1",
            transitionComplete = flags[2] == "1",
            wasSnoozed = flags[3] == "1",
        )
    }

    private fun decodeRinging(encoded: String): RingingRecovery {
        val fires = encoded.lineSequence().mapNotNull(::decodeFire).toList()
        return if (fires.isEmpty()) RingingRecovery() else RingingRecovery(fires.first(), fires.drop(1))
    }

    private fun encodeId(id: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(id.toByteArray(Charsets.UTF_8))

    private fun decodeId(encoded: String): String? = runCatching {
        String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8)
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    private companion object {
        val TIMERS_KEY = stringPreferencesKey("timers")
        val SNOOZES_KEY = stringPreferencesKey("snoozes")
        val STOPWATCH_KEY = stringPreferencesKey("stopwatch")
        val RINGING_KEY = stringPreferencesKey("ringing")
        const val ENTRY_SEPARATOR = "\n"
        const val FIELD_SEPARATOR = "|"
        const val LAP_SEPARATOR = ","
    }
}
