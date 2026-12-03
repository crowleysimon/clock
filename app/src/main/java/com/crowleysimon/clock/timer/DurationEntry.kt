package com.crowleysimon.clock.timer

/**
 * A duration being typed on the keypad, microwave style: digits group from the
 * right into seconds (2), minutes (2) and hours (the rest), so `123` = 1m 23s
 * and `10000` = 1h 00m 00s. Six digits cap the entry at 99:59:59.
 */
data class DurationInput(val digits: List<Int> = emptyList()) {
    val isFull: Boolean get() = digits.size >= MAX_DIGITS

    companion object {
        const val MAX_DIGITS = 6
    }
}

/** Pure decisions for typing and rendering countdown durations. */
object DurationEntry {
    const val MAX_TOTAL_SECONDS = 99 * 3_600L + 59 * 60 + 59

    /** Appends a digit; full entries, null and out-of-range digits are ignored. */
    fun append(current: DurationInput, digit: Int?): DurationInput {
        if (digit == null || digit !in 0..9 || current.isFull) return current
        return DurationInput(current.digits + digit)
    }

    /** Drops the last digit; erasing an empty entry changes nothing. */
    fun erase(current: DurationInput): DurationInput =
        if (current.digits.isEmpty()) current else DurationInput(current.digits.dropLast(1))

    /**
     * h/m/s left-to-right: [1,2,3] = 83_000 ms; [1,0,0,0,0] = 3_600_000 ms.
     * Overflowing minute/second pairs carry up (90 = 1m 30s) and the total
     * clamps at 99:59:59 — six digits can never express more.
     */
    fun toMillis(input: DurationInput): Long? {
        if (input.digits.isEmpty()) return null
        var value = 0L
        for (digit in input.digits) value = value * 10 + digit
        val seconds = value % 100
        val minutes = (value / 100) % 100
        val hours = value / 10_000
        val totalSeconds = (hours * 3_600 + minutes * 60 + seconds).coerceAtMost(MAX_TOTAL_SECONDS)
        return totalSeconds * 1_000
    }

    /** `1:23` under an hour, `1:00:00` from one hour up (units are UI labels). */
    fun display(millis: Long): String {
        val total = (millis / 1_000).coerceAtLeast(0)
        val hours = total / 3_600
        val minutes = (total % 3_600) / 60
        val seconds = total % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%d:%02d".format(minutes, seconds)
        }
    }
}
