package com.crowleysimon.clock.alarm

import com.crowleysimon.clock.timer.DurationEntry
import com.crowleysimon.clock.timer.DurationInput
import java.time.DayOfWeek
import java.time.ZonedDateTime

/** How an alarm repeats (stored by name in Room). */
enum class Repeat { ONCE, DAILY, WEEKDAYS, WEEKENDS }

/**
 * Pure alarm-scheduling decisions. `nextFire` always resolves the target day
 * through the zone rules: an alarm for a time inside a DST gap lands at the
 * next legal wall-clock time (02:30 spring-forward fires 03:30), and an
 * overlapping fall-back time fires at the first of the two occurrences.
 */
object AlarmRules {
    /** A new alarm's defaults (spec §4: 07:00, ONCE, enabled). */
    const val DEFAULT_HOUR = 7
    const val DEFAULT_MINUTE = 0

    /** The hhmm entry holds at most four digits (23:59 is the practical cap). */
    const val MAX_DIGITS = 4

    /**
     * The alarm's next fire time in epoch millis: today when today qualifies
     * and the time is still ahead, else the first later day that qualifies for
     * the repeat — including ONCE, which fires tomorrow when today's time has
     * passed and auto-disables when it rings.
     */
    fun nextFire(hour: Int, minute: Int, repeat: Repeat, now: ZonedDateTime): Long? {
        val zone = now.zone
        if (qualifies(repeat, now.toLocalDate().dayOfWeek)) {
            val today = now.toLocalDate().atTime(hour, minute).atZone(zone)
            if (today.isAfter(now)) return today.toInstant().toEpochMilli()
        }
        var day = now.toLocalDate().plusDays(1)
        while (!qualifies(repeat, day.dayOfWeek)) day = day.plusDays(1)
        return day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    }

    /**
     * When a snoozed alarm fires next: `now + minutes` — relative to NOW, never
     * to the alarm's own fire time (a notification pressed hours later must not
     * resurrect a stale schedule). `fireAtEpoch` is accepted for call-site
     * symmetry with the ringing alarm and deliberately unused.
     */
    fun snooze(fireAtEpoch: Long, minutes: Long, now: ZonedDateTime): Long =
        now.plusMinutes(minutes).toInstant().toEpochMilli()

    // -- hhmm keypad entry (microwave style, like the timer's DurationEntry) --

    /**
     * Appends a digit: four digits cap the entry, and a digit that would make
     * the time out of range (hours past 23) is rejected — same-instance rule
     * as [DurationEntry.append].
     */
    fun appendDigit(current: DurationInput, digit: Int): DurationInput {
        if (digit !in 0..9 || current.digits.size >= MAX_DIGITS) return current
        val next = DurationInput(current.digits + digit)
        return if (toHourMinute(next) == null) current else next
    }

    /** Drops the last digit; erasing an empty entry changes nothing. */
    fun eraseDigit(current: DurationInput): DurationInput = DurationEntry.erase(current)

    /**
     * Digits group into hhmm with the last two as minutes: `0730` = 07:30,
     * `730` = 7:30. Overflowing minutes carry up (`290` = 3:30); hours past 23
     * are invalid. Null for an empty entry.
     */
    fun toHourMinute(input: DurationInput): Pair<Int, Int>? {
        val digits = input.digits
        if (digits.isEmpty()) return null
        val minuteRaw = digits.takeLast(2).fold(0) { acc, digit -> acc * 10 + digit }
        var hour = digits.dropLast(2).fold(0) { acc, digit -> acc * 10 + digit }
        var minute = minuteRaw
        if (minuteRaw > 59) {
            hour += minuteRaw / 60
            minute = minuteRaw % 60
        }
        return if (hour in 0..23) hour to minute else null
    }

    /**
     * The entry's face: normalized hh:mm that keeps a typed leading zero
     * (`07:30` from four digits, `7:30` from three) and pads the minutes.
     */
    fun display(input: DurationInput): String {
        val time = toHourMinute(input) ?: return "0:00"
        val (hour, minute) = time
        return if (input.digits.size >= MAX_DIGITS) {
            "%02d:%02d".format(hour, minute)
        } else {
            "%d:%02d".format(hour, minute)
        }
    }

    /** The stored face of an alarm: `07:30`. */
    fun display(hour: Int, minute: Int): String = "%02d:%02d".format(hour, minute)

    /** The typed four-digit form of a stored time (for the edit entry). */
    fun digits(hour: Int, minute: Int): List<Int> = listOf(hour / 10, hour % 10, minute / 10, minute % 10)

    /** Cycles the repeat in enum order with wrap (direction +1/-1). */
    fun cycleRepeat(current: Repeat, direction: Int): Repeat {
        val values = Repeat.entries
        return values[(values.indexOf(current) + direction).mod(values.size)]
    }

    private fun qualifies(repeat: Repeat, day: DayOfWeek): Boolean = when (repeat) {
        Repeat.ONCE, Repeat.DAILY -> true
        Repeat.WEEKDAYS -> day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY
        Repeat.WEEKENDS -> day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY
    }
}
