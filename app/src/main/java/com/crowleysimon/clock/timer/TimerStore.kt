package com.crowleysimon.clock.timer

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.crowleysimon.clock.stopwatch.StopwatchState
import kotlinx.coroutines.flow.first

/**
 * The running timers, persisted as `{id, durationMs, endsAt}` rows so a
 * process death cannot erase a countdown. One preference holds the whole
 * ordered list; timers are few and only change on start/cancel/dismiss.
 */
class TimerStore(private val dataStore: DataStore<Preferences>) {
    suspend fun load(): List<TimerState> =
        dataStore.data.first()[TIMERS_KEY]?.let(::decode) ?: emptyList()

    suspend fun save(timers: List<TimerState>) {
        dataStore.edit { prefs ->
            if (timers.isEmpty()) {
                prefs.remove(TIMERS_KEY)
            } else {
                prefs[TIMERS_KEY] = encode(timers)
            }
        }
    }

    suspend fun loadSnoozes(): Map<String, Long> =
        dataStore.data.first()[SNOOZES_KEY]?.let(::decodeSnoozes) ?: emptyMap()

    suspend fun saveSnoozes(snoozes: Map<String, Long>) {
        dataStore.edit { prefs ->
            if (snoozes.isEmpty()) {
                prefs.remove(SNOOZES_KEY)
            } else {
                prefs[SNOOZES_KEY] = encodeSnoozes(snoozes)
            }
        }
    }

    suspend fun loadStopwatch(): StopwatchState? =
        dataStore.data.first()[STOPWATCH_KEY]?.let(::decodeStopwatch)

    suspend fun saveStopwatch(state: StopwatchState) {
        dataStore.edit { prefs ->
            if (state == StopwatchState()) {
                prefs.remove(STOPWATCH_KEY)
            } else {
                prefs[STOPWATCH_KEY] = encodeStopwatch(state)
            }
        }
    }

    private fun encode(timers: List<TimerState>): String =
        timers.joinToString(ENTRY_SEPARATOR) {
            "${it.id}$FIELD_SEPARATOR${it.durationMs}$FIELD_SEPARATOR${it.endsAt}"
        }

    private fun decode(encoded: String): List<TimerState> =
        encoded.lineSequence().mapNotNull { line ->
            val fields = line.split(FIELD_SEPARATOR)
            if (fields.size != 3) return@mapNotNull null
            val durationMs = fields[1].toLongOrNull() ?: return@mapNotNull null
            val endsAt = fields[2].toLongOrNull() ?: return@mapNotNull null
            TimerState(id = fields[0], durationMs = durationMs, endsAt = endsAt)
        }.toList()

    private fun encodeSnoozes(snoozes: Map<String, Long>): String =
        snoozes.entries.joinToString(ENTRY_SEPARATOR) { (id, fireAt) ->
            "$id$FIELD_SEPARATOR$fireAt"
        }

    private fun decodeSnoozes(encoded: String): Map<String, Long> =
        encoded.lineSequence().mapNotNull { line ->
            val fields = line.split(FIELD_SEPARATOR)
            if (fields.size != 2) return@mapNotNull null
            val fireAt = fields[1].toLongOrNull() ?: return@mapNotNull null
            fields[0] to fireAt
        }.toMap()

    private fun encodeStopwatch(state: StopwatchState): String {
        val startedAt = state.startedAt?.toString().orEmpty()
        val running = if (state.running) "1" else "0"
        val laps = state.laps.joinToString(LAP_SEPARATOR)
        return "${state.baseMs}$FIELD_SEPARATOR$startedAt$FIELD_SEPARATOR$running$FIELD_SEPARATOR$laps"
    }

    private fun decodeStopwatch(encoded: String): StopwatchState? {
        val fields = encoded.split(FIELD_SEPARATOR)
        if (fields.size != 4) return null
        val baseMs = fields[0].toLongOrNull() ?: return null
        val startedAt = if (fields[1].isEmpty()) {
            null
        } else {
            fields[1].toLongOrNull() ?: return null
        }
        val running = when (fields[2]) {
            "1" -> true
            "0" -> false
            else -> return null
        }
        val laps = if (fields[3].isEmpty()) {
            emptyList()
        } else {
            fields[3].split(LAP_SEPARATOR).map { it.toLongOrNull() ?: return null }
        }
        return StopwatchState(
            baseMs = baseMs,
            startedAt = startedAt,
            running = running,
            laps = laps,
        )
    }

    private companion object {
        val TIMERS_KEY = stringPreferencesKey("timers")
        val SNOOZES_KEY = stringPreferencesKey("snoozes")
        val STOPWATCH_KEY = stringPreferencesKey("stopwatch")
        const val ENTRY_SEPARATOR = "\n"
        const val FIELD_SEPARATOR = "|"
        const val LAP_SEPARATOR = ","
    }
}
