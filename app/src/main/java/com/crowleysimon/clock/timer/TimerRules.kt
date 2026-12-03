package com.crowleysimon.clock.timer

/**
 * A running countdown timer, stored as timestamps only — no 1 Hz state
 * mutation: progress is derived from `now` on demand.
 */
data class TimerState(
    val id: String,
    val durationMs: Long,
    val endsAt: Long,
)

/** Pure timer decisions; the injected clock supplies `now`. */
object TimerRules {
    /** Time left on the timer, never negative. */
    fun remaining(timer: TimerState, now: Long): Long = (timer.endsAt - now).coerceAtLeast(0)

    /** Rings once `now` reaches `endsAt`; dismissing is the caller's job. */
    fun isRinging(timer: TimerState, now: Long): Boolean = remaining(timer, now) == 0L
}
