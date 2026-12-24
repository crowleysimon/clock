package com.crowleysimon.clock.timer

/** A countdown with its immutable wall instant and optional same-boot deadline. */
data class TimerState(
    val id: String,
    val durationMs: Long,
    val endsAt: Long,
    val endsAtElapsed: Long? = null,
    val bootId: String? = null,
    val syncedWallAt: Long? = null,
    val remainingAtSync: Long? = null,
)

object TimerRules {
    /** For a migrated timer, [now] is elapsed realtime; otherwise it is wall time. */
    fun remaining(timer: TimerState, now: Long): Long =
        ((timer.endsAtElapsed ?: timer.endsAt) - now).coerceAtLeast(0)

    fun isRinging(timer: TimerState, now: Long): Boolean = remaining(timer, now) == 0L

    fun started(id: String, durationMs: Long, durations: DurationClock): TimerState {
        val wall = durations.wallMillis()
        return TimerState(
            id = id,
            durationMs = durationMs,
            endsAt = wall + durationMs,
            endsAtElapsed = durations.elapsedMillis() + durationMs,
            bootId = durations.boot(),
            syncedWallAt = wall,
            remainingAtSync = durationMs,
        )
    }

    /**
     * Reboot has no continuous monotonic timeline, so only then use the last
     * saved wall snapshot. A time-zone change leaves epoch time untouched;
     * manual/NTP epoch changes in the same boot cannot alter this deadline.
     */
    fun restored(timer: TimerState, durations: DurationClock): TimerState {
        if (timer.endsAtElapsed == null) return timer // legacy epoch-only record
        val wall = durations.wallMillis()
        val elapsed = durations.elapsedMillis()
        val sameBoot = timer.bootId != null && timer.bootId == durations.boot()
        val remaining = if (sameBoot) {
            remaining(timer, elapsed)
        } else {
            val savedWall = timer.syncedWallAt ?: timer.endsAt - (timer.remainingAtSync ?: timer.durationMs)
            timer.remainingAtSync?.minus(wall - savedWall) ?: (timer.endsAt - wall)
        }.coerceAtLeast(0)
        return timer.copy(
            endsAt = wall + remaining,
            endsAtElapsed = elapsed + remaining,
            bootId = durations.boot(),
            syncedWallAt = wall,
            remainingAtSync = remaining,
        )
    }
}
