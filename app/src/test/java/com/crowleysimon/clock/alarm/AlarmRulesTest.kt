package com.crowleysimon.clock.alarm

import com.crowleysimon.clock.timer.DurationInput
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The pure next-fire rules: today when the time is still ahead, else the next
 * qualifying day per repeat, always resolved through the zone rules so DST
 * gaps/overlaps land on the legal wall-clock times (Review Focus 1).
 */
class AlarmRulesTest {
    private val zone: ZoneId = ZoneId.of("Europe/Paris")

    private fun now(date: String, time: String): ZonedDateTime =
        ZonedDateTime.of(LocalDateTime.parse("${date}T$time"), zone)

    private fun fire(hour: Int, minute: Int, repeat: Repeat, at: ZonedDateTime): ZonedDateTime {
        val millis = requireNotNull(AlarmRules.nextFire(hour, minute, repeat, at))
        return ZonedDateTime.ofInstant(Instant.ofEpochMilli(millis), zone)
    }

    @Test
    fun `a future time today fires today`() {
        val result = fire(14, 30, Repeat.DAILY, now("2026-09-21", "10:00"))

        assertEquals(LocalDateTime.parse("2026-09-21T14:30"), result.toLocalDateTime())
    }

    @Test
    fun `a one-shot future time fires today too`() {
        val result = fire(14, 30, Repeat.ONCE, now("2026-09-21", "10:00"))

        assertEquals(LocalDateTime.parse("2026-09-21T14:30"), result.toLocalDateTime())
    }

    @Test
    fun `a time already past today fires tomorrow`() {
        val result = fire(7, 30, Repeat.DAILY, now("2026-09-21", "23:00"))

        assertEquals(LocalDateTime.parse("2026-09-22T07:30"), result.toLocalDateTime())
    }

    @Test
    fun `a one-shot time in the past fires tomorrow`() {
        val result = fire(7, 30, Repeat.ONCE, now("2026-09-21", "23:00"))

        assertEquals(LocalDateTime.parse("2026-09-22T07:30"), result.toLocalDateTime())
    }

    @Test
    fun `a weekday alarm set on a Friday evening fires Monday`() {
        val result = fire(7, 30, Repeat.WEEKDAYS, now("2026-09-25", "22:00"))

        assertEquals(LocalDateTime.parse("2026-09-28T07:30"), result.toLocalDateTime())
        assertEquals(java.time.DayOfWeek.MONDAY, result.dayOfWeek)
    }

    @Test
    fun `a weekday alarm set on a Saturday skips to Monday even though today is future`() {
        val result = fire(14, 30, Repeat.WEEKDAYS, now("2026-09-26", "10:00"))

        assertEquals(LocalDateTime.parse("2026-09-28T14:30"), result.toLocalDateTime())
    }

    @Test
    fun `a weekend alarm set on a Friday evening fires Saturday`() {
        val result = fire(7, 30, Repeat.WEEKENDS, now("2026-09-25", "22:00"))

        assertEquals(LocalDateTime.parse("2026-09-26T07:30"), result.toLocalDateTime())
    }

    @Test
    fun `a weekend alarm set on a Monday waits for Saturday even though today is future`() {
        val result = fire(14, 30, Repeat.WEEKENDS, now("2026-09-21", "10:00"))

        assertEquals(LocalDateTime.parse("2026-09-26T14:30"), result.toLocalDateTime())
    }

    @Test
    fun `a weekend alarm still fires later today on a weekend day`() {
        val result = fire(14, 30, Repeat.WEEKENDS, now("2026-09-26", "10:00"))

        assertEquals(LocalDateTime.parse("2026-09-26T14:30"), result.toLocalDateTime())
    }

    @Test
    fun `a spring-forward gap lands the alarm at the next legal wall-clock time`() {
        // Europe/Paris jumps 02:00 → 03:00 on 2026-03-29; a 02:30 alarm cannot
        // fire at 02:30 that day and must land at 03:30 zone time.
        val result = fire(2, 30, Repeat.DAILY, now("2026-03-28", "23:30"))

        assertEquals(LocalDateTime.parse("2026-03-29T03:30"), result.toLocalDateTime())
        assertEquals(ZoneId.of("Europe/Paris").rules.getOffset(result.toInstant()).toString(), "+02:00")
    }

    @Test
    fun `a fall-back overlap fires at the first of the two wall-clock times`() {
        // Europe/Paris repeats 02:00–03:00 on 2026-10-25; the earlier offset wins.
        val expected = LocalDateTime.parse("2026-10-25T02:30").atZone(zone).toInstant().toEpochMilli()
        val result = AlarmRules.nextFire(2, 30, Repeat.ONCE, now("2026-10-25", "01:30"))

        assertEquals(expected, result)
    }

    @Test
    fun `snooze is relative to now, not to the alarm's own fire time`() {
        val at = now("2026-09-21", "10:00")
        val forgottenFireAt = at.minusHours(3).toInstant().toEpochMilli()

        val result = AlarmRules.snooze(forgottenFireAt, minutes = 5, now = at)

        assertEquals(at.plusMinutes(5).toInstant().toEpochMilli(), result)
    }

    // -- hhmm keypad entry ------------------------------------------------

    private fun input(vararg digits: Int) = DurationInput(digits.toList())

    @Test
    fun `digits group into hhmm with the last two as minutes`() {
        assertEquals(7 to 30, AlarmRules.toHourMinute(input(0, 7, 3, 0)))
        assertEquals(7 to 30, AlarmRules.toHourMinute(input(7, 3, 0)))
        assertEquals(0 to 7, AlarmRules.toHourMinute(input(0, 7)))
        assertEquals("12 typed means twelve minutes", 0 to 12, AlarmRules.toHourMinute(input(1, 2)))
        assertEquals(0 to 0, AlarmRules.toHourMinute(input(0, 0, 0, 0)))
    }

    @Test
    fun `an empty entry has no time`() {
        assertNull(AlarmRules.toHourMinute(input()))
    }

    @Test
    fun `overflowing minutes carry into the hour`() {
        assertEquals(3 to 30, AlarmRules.toHourMinute(input(2, 9, 0)))
        assertEquals(10 to 39, AlarmRules.toHourMinute(input(9, 9, 9)))
    }

    @Test
    fun `hours past 23 are rejected`() {
        assertNull(AlarmRules.toHourMinute(input(2, 5, 0, 0)))
        assertNull(AlarmRules.toHourMinute(input(9, 9, 9, 9)))
    }

    @Test
    fun `appends cap at four digits and reject an out-of-range result`() {
        assertEquals(input(0, 7, 3, 0), AlarmRules.appendDigit(input(0, 7, 3), 0))
        assertEquals("fifth digit ignored", input(0, 7, 3, 0), AlarmRules.appendDigit(input(0, 7, 3, 0), 9))
        assertEquals("2500 would be 25:00", input(2, 5, 0), AlarmRules.appendDigit(input(2, 5, 0), 0))
        assertEquals("9999 would be 100:39", input(9, 9, 9), AlarmRules.appendDigit(input(9, 9, 9), 9))
    }

    @Test
    fun `erase drops the last digit`() {
        assertEquals(input(0, 7, 3), AlarmRules.eraseDigit(input(0, 7, 3, 0)))
        assertEquals("erasing an empty entry changes nothing", input(), AlarmRules.eraseDigit(input()))
    }

    @Test
    fun `display keeps the typed leading zero and pads minutes`() {
        assertEquals("07:30", AlarmRules.display(input(0, 7, 3, 0)))
        assertEquals("7:30", AlarmRules.display(input(7, 3, 0)))
        assertEquals("0:12", AlarmRules.display(input(1, 2)))
        assertEquals("0:00", AlarmRules.display(input()))
    }

    @Test
    fun `display shows carried minutes normalized`() {
        assertEquals("3:30", AlarmRules.display(input(2, 9, 0)))
    }

    @Test
    fun `display renders the stored face with a leading zero`() {
        assertEquals("07:30", AlarmRules.display(7, 30))
        assertEquals("23:59", AlarmRules.display(23, 59))
    }

    @Test
    fun `digits builds the typed form of a stored time`() {
        assertEquals(listOf(0, 7, 3, 0), AlarmRules.digits(7, 30))
        assertEquals(listOf(0, 7, 0, 0), AlarmRules.digits(7, 0))
    }

    @Test
    fun `the repeat cycles with wrap in both directions`() {
        assertEquals(Repeat.DAILY, AlarmRules.cycleRepeat(Repeat.ONCE, +1))
        assertEquals(Repeat.ONCE, AlarmRules.cycleRepeat(Repeat.WEEKENDS, +1))
        assertEquals(Repeat.WEEKENDS, AlarmRules.cycleRepeat(Repeat.ONCE, -1))
        assertEquals(Repeat.WEEKDAYS, AlarmRules.cycleRepeat(Repeat.WEEKENDS, -1))
    }
}
