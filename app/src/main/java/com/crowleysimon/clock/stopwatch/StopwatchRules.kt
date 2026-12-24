package com.crowleysimon.clock.stopwatch

import com.crowleysimon.clock.timer.DurationClock

/** A stopwatch run has both calendar (display/restoration) and elapsed origins. */
data class StopwatchState(
    val baseMs: Long = 0,
    val startedAt: Long? = null,
    val running: Boolean = false,
    val laps: List<Long> = emptyList(),
    val startedAtElapsed: Long? = null,
    val bootId: String? = null,
)

object StopwatchRules {
    /** [now] is elapsed realtime for a migrated run, otherwise wall time. */
    fun elapsed(state: StopwatchState, now: Long): Long = if (state.running) {
        val origin = state.startedAtElapsed ?: state.startedAt
        origin?.let { (state.baseMs + (now - origin)).coerceAtLeast(0) } ?: state.baseMs
    } else {
        state.baseMs
    }

    fun paused(state: StopwatchState, now: Long): StopwatchState = state.copy(
        baseMs = elapsed(state, now),
        startedAt = null,
        startedAtElapsed = null,
        bootId = null,
        running = false,
    )

    fun resumed(state: StopwatchState, now: Long): StopwatchState = state.copy(
        startedAt = now,
        startedAtElapsed = null,
        bootId = null,
        running = true,
    )

    fun resumed(state: StopwatchState, durations: DurationClock): StopwatchState = state.copy(
        startedAt = durations.wallMillis(),
        startedAtElapsed = durations.elapsedMillis(),
        bootId = durations.boot(),
        running = true,
    )

    /** Reboot falls back to wall elapsed; a same-boot wall correction is ignored. */
    fun restored(state: StopwatchState, durations: DurationClock): StopwatchState {
        if (!state.running || state.startedAtElapsed == null) return state
        val elapsed = if (state.bootId != null && state.bootId == durations.boot()) {
            elapsed(state, durations.elapsedMillis())
        } else {
            (state.baseMs + (durations.wallMillis() - (state.startedAt ?: durations.wallMillis()))).coerceAtLeast(0)
        }
        return state.copy(
            baseMs = 0,
            startedAt = durations.wallMillis() - elapsed,
            startedAtElapsed = durations.elapsedMillis() - elapsed,
            bootId = durations.boot(),
        )
    }

    fun reset(state: StopwatchState): StopwatchState = StopwatchState()

    fun lapped(state: StopwatchState, now: Long): StopwatchState = state.copy(
        laps = state.laps + elapsed(state, now),
    )

    fun lapDelta(laps: List<Long>, index: Int): Long =
        laps.getOrNull(index)?.let { it - (laps.getOrNull(index - 1) ?: 0L) } ?: 0L

    /** `mm:ss.cc` under an hour, `h:mm:ss.cc` beyond it — always 2-digit centis. */
    fun display(ms: Long): String {
        val totalCentis = (ms / 10).coerceAtLeast(0)
        val centis = (totalCentis % 100).toInt()
        val totalSeconds = totalCentis / 100
        val seconds = (totalSeconds % 60).toInt()
        val minutes = ((totalSeconds / 60) % 60).toInt()
        val hours = totalSeconds / 3_600
        return if (hours > 0) {
            "%d:%02d:%02d.%02d".format(hours, minutes, seconds, centis)
        } else {
            "%02d:%02d.%02d".format(minutes, seconds, centis)
        }
    }
}
