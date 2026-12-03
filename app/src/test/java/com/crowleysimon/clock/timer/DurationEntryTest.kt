package com.crowleysimon.clock.timer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Pins the microwave digit semantics: digits are grouped from the right into
 * seconds (2), minutes (2), hours (rest) — `123` = 1m 23s, `10000` = 1h 00m.
 */
class DurationEntryTest {
    private fun input(vararg digits: Int) = DurationInput(digits.toList())

    @Test
    fun `append builds the digit sequence`() {
        var current = DurationInput()
        for (digit in listOf(1, 2, 3)) current = DurationEntry.append(current, digit)

        assertEquals(input(1, 2, 3), current)
    }

    @Test
    fun `append ignores a null digit and keeps the same instance`() {
        val current = input(1, 2)

        assertSame(current, DurationEntry.append(current, null))
    }

    @Test
    fun `append ignores out-of-range digits`() {
        val current = input(1, 2)

        assertSame(current, DurationEntry.append(current, 10))
        assertSame(current, DurationEntry.append(current, -1))
    }

    @Test
    fun `append at the six digit cap returns the same instance`() {
        var current = DurationInput()
        for (digit in listOf(9, 9, 9, 9, 9, 9)) current = DurationEntry.append(current, digit)
        val full = current

        assertSame(full, DurationEntry.append(full, 5))
        assertEquals(6, full.digits.size)
    }

    @Test
    fun `erase drops the last digit`() {
        val erased = DurationEntry.erase(input(1, 2, 3))

        assertEquals(input(1, 2), erased)
    }

    @Test
    fun `erase on an empty entry is a no-op`() {
        val empty = DurationInput()

        assertEquals(empty, DurationEntry.erase(empty))
    }

    @Test
    fun `toMillis reads h, m, s left-to-right`() {
        assertEquals(83_000L, DurationEntry.toMillis(input(1, 2, 3)))
        assertEquals(3_600_000L, DurationEntry.toMillis(input(1, 0, 0, 0, 0)))
        assertEquals(645_000L, DurationEntry.toMillis(input(1, 0, 4, 5)))
    }

    @Test
    fun `toMillis handles leading zeros`() {
        assertEquals(12_000L, DurationEntry.toMillis(input(0, 0, 1, 2)))
        assertEquals(0L, DurationEntry.toMillis(input(0)))
    }

    @Test
    fun `toMillis of an empty entry is null`() {
        assertNull(DurationEntry.toMillis(DurationInput()))
    }

    @Test
    fun `six digits cap out at 99h 59m 59s`() {
        assertEquals(359_999_000L, DurationEntry.toMillis(input(9, 9, 9, 9, 9, 9)))
    }

    @Test
    fun `display renders m and s without zero padding the minutes`() {
        assertEquals("1:23", DurationEntry.display(83_000))
        assertEquals("10:45", DurationEntry.display(645_000))
        assertEquals("0:05", DurationEntry.display(5_000))
    }

    @Test
    fun `display renders hours as h mm ss`() {
        assertEquals("1:00:00", DurationEntry.display(3_600_000))
        assertEquals("99:59:59", DurationEntry.display(359_999_000))
    }

    @Test
    fun `display clamps negatives to zero`() {
        assertEquals("0:00", DurationEntry.display(-1))
        assertEquals("0:00", DurationEntry.display(0))
    }
}
