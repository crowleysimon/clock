package com.crowleysimon.clock.stopwatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StopwatchRulesTest {
    private val zero = StopwatchState()

    @Test
    fun `elapsed is zero before the first start`() {
        assertEquals(0L, StopwatchRules.elapsed(zero, now = 5_000))
    }

    @Test
    fun `elapsed grows from the start instant while running`() {
        val started = StopwatchState(baseMs = 0, startedAt = 1_000, running = true)

        assertEquals(4_000L, StopwatchRules.elapsed(started, now = 5_000))
    }

    @Test
    fun `elapsed is frozen at the base while paused`() {
        val paused = StopwatchState(baseMs = 9_000, startedAt = null, running = false)

        assertEquals(9_000L, StopwatchRules.elapsed(paused, now = 50_000))
    }

    @Test
    fun `pausing freezes the accumulated elapsed into the base`() {
        val running = StopwatchState(baseMs = 1_000, startedAt = 5_000, running = true)

        val paused = StopwatchRules.paused(running, now = 8_500)

        assertEquals(4_500L, paused.baseMs)
        assertNull(paused.startedAt)
        assertFalse(paused.running)
        assertEquals("the frozen display no longer moves", 4_500L, StopwatchRules.elapsed(paused, now = 99_999))
    }

    @Test
    fun `resuming continues from the frozen base`() {
        val paused = StopwatchState(baseMs = 4_500)

        val resumed = StopwatchRules.resumed(paused, now = 20_000)

        assertEquals(4_500L, resumed.baseMs)
        assertEquals(20_000L, resumed.startedAt)
        assertTrue(resumed.running)
        assertEquals(6_500L, StopwatchRules.elapsed(resumed, now = 22_000))
    }

    @Test
    fun `pause and resume accumulate across runs`() {
        var state = StopwatchRules.resumed(zero, now = 0)
        state = StopwatchRules.paused(state, now = 2_000)
        state = StopwatchRules.resumed(state, now = 10_000)
        state = StopwatchRules.paused(state, now = 11_500)

        assertEquals(3_500L, StopwatchRules.elapsed(state, now = 50_000))
    }

    @Test
    fun `lapping records the total elapsed at the lap instant`() {
        val running = StopwatchRules.resumed(zero, now = 1_000)

        val lapped = StopwatchRules.lapped(running, now = 2_500)

        assertEquals(listOf(1_500L), lapped.laps)
        assertTrue("the run itself is untouched", lapped.running)
        assertEquals(1_000L, lapped.startedAt)
    }

    @Test
    fun `lap deltas are the differences between consecutive splits`() {
        val laps = listOf(1_500L, 4_000L, 9_250L)

        assertEquals(1_500L, StopwatchRules.lapDelta(laps, 0))
        assertEquals(2_500L, StopwatchRules.lapDelta(laps, 1))
        assertEquals(5_250L, StopwatchRules.lapDelta(laps, 2))
    }

    @Test
    fun `reset zeroes the elapsed time and clears the laps`() {
        val running = StopwatchState(
            baseMs = 4_500,
            startedAt = 20_000,
            running = true,
            laps = listOf(1_500L, 4_000L),
        )

        assertEquals(StopwatchState(), StopwatchRules.reset(running))
    }

    @Test
    fun `display renders minutes seconds and two-digit centiseconds`() {
        assertEquals("00:00.00", StopwatchRules.display(0))
        assertEquals("00:01.23", StopwatchRules.display(1_234))
        assertEquals("01:02.00", StopwatchRules.display(62_000))
        assertEquals("01:02.03", StopwatchRules.display(62_039))
    }

    @Test
    fun `display rolls past an hour`() {
        assertEquals("1:00:00.00", StopwatchRules.display(3_600_000))
        assertEquals("1:02:03.45", StopwatchRules.display(3_723_450))
    }

    @Test
    fun `display clamps negatives to zero`() {
        assertEquals("00:00.00", StopwatchRules.display(-1))
    }
}
