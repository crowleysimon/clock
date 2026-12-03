package com.crowleysimon.clock.timer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerRulesTest {
    /** A timer that ends at 61_000. */
    private val timer = TimerState(id = "t1", durationMs = 60_000, endsAt = 61_000)

    @Test
    fun `remaining counts down from now to endsAt`() {
        assertEquals(61_000L, TimerRules.remaining(timer, now = 0))
        assertEquals(1_000L, TimerRules.remaining(timer, now = 60_000))
    }

    @Test
    fun `remaining never goes negative`() {
        assertEquals(0L, TimerRules.remaining(timer, now = 61_000))
        assertEquals(0L, TimerRules.remaining(timer, now = 120_000))
    }

    @Test
    fun `a timer rings exactly once its deadline passes`() {
        assertFalse(TimerRules.isRinging(timer, now = 60_999))
        assertTrue(TimerRules.isRinging(timer, now = 61_000))
        assertTrue(TimerRules.isRinging(timer, now = 90_000))
    }

    @Test
    fun `a zero-length timer rings immediately`() {
        val instant = TimerState(id = "t2", durationMs = 0, endsAt = 5_000)

        assertTrue(TimerRules.isRinging(instant, now = 5_000))
    }
}
