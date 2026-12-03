package com.crowleysimon.clock.stopwatch

/**
 * The stopwatch, stored as an accumulated base plus the instant the current
 * run started — no 1 Hz state mutation: elapsed is derived from `now` on
 * demand. `laps` holds the total elapsed at each lap instant; per-lap
 * deltas are the differences between consecutive splits.
 */
data class StopwatchState(
    val baseMs: Long = 0,
    val startedAt: Long? = null,
    val running: Boolean = false,
    val laps: List<Long> = emptyList(),
)

/** Pure stopwatch decisions; the injected clock supplies `now`. */
object StopwatchRules {
    /** Total elapsed: the frozen base plus the current run's progress. */
    fun elapsed(state: StopwatchState, now: Long): Long =
        if (state.running) {
            state.startedAt?.let { start -> state.baseMs + (now - start) } ?: state.baseMs
        } else {
            state.baseMs
        }

    /** Freezes the current run into the base; the elapsed display stops. */
    fun paused(state: StopwatchState, now: Long): StopwatchState = state.copy(
        baseMs = elapsed(state, now),
        startedAt = null,
        running = false,
    )

    /** Continues from the frozen base with a fresh run starting at `now`. */
    fun resumed(state: StopwatchState, now: Long): StopwatchState = state.copy(
        startedAt = now,
        running = true,
    )

    /** Zeroes the elapsed time and clears the laps. */
    fun reset(state: StopwatchState): StopwatchState = StopwatchState()

    /** Appends the total elapsed at the lap instant; deltas are differences. */
    fun lapped(state: StopwatchState, now: Long): StopwatchState = state.copy(
        laps = state.laps + elapsed(state, now),
    )

    /** Split of lap `index`: its recorded total minus the previous lap's (first lap from zero). */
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
