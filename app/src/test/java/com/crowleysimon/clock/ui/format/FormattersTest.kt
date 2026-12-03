package com.crowleysimon.clock.ui.format

import org.junit.Assert.assertEquals
import org.junit.Test

class FormattersTest {
    @Test
    fun `countdown formats minutes and seconds`() {
        assertEquals("14:32", Formatters.countdown(872_000))
        assertEquals("0:05", Formatters.countdown(5_000))
    }

    @Test
    fun `countdown rolls into hours`() {
        assertEquals("1:00:00", Formatters.countdown(3_600_000))
        assertEquals("1:23", Formatters.countdown(83_000))
    }

    @Test
    fun `countdown clamps negatives to zero`() {
        assertEquals("0:00", Formatters.countdown(-1))
    }

    @Test
    fun `stopwatch formats minutes seconds and centiseconds`() {
        assertEquals("00:01.23", Formatters.stopwatch(1_234))
        assertEquals("00:00.00", Formatters.stopwatch(0))
    }

    @Test
    fun `stopwatch rolls past an hour`() {
        assertEquals("1:02:03.45", Formatters.stopwatch(3_723_450))
    }
}
