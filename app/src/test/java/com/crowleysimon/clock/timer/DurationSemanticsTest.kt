package com.crowleysimon.clock.timer

import com.crowleysimon.clock.stopwatch.StopwatchRules
import com.crowleysimon.clock.stopwatch.StopwatchState
import com.crowleysimon.clock.testing.MutableClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DurationSemanticsTest {
    private val wall = MutableClock(nowMillis = 10_000)
    private var elapsed = 1_000L
    private var boot: String? = "boot-1"
    private val durations = DurationClock(wall, { elapsed }, { boot })

    @Test
    fun `same boot wall corrections do not change remaining duration`() {
        val timer = TimerRules.started("one", 60_000, durations)
        elapsed = 6_000
        wall.nowMillis = -10_000_000

        val restored = TimerRules.restored(timer, durations)

        assertEquals(55_000L, TimerRules.remaining(restored, elapsed))
        assertEquals(61_000L, restored.endsAtElapsed)
    }

    @Test
    fun `reboot uses the saved wall snapshot and closes an overdue timer`() {
        val timer = TimerRules.started("one", 60_000, durations)
        wall.nowMillis += 61_000
        elapsed = 50 // a new device's elapsed time has no relationship to its old one
        boot = "boot-2"

        val restored = TimerRules.restored(timer, durations)

        assertTrue(TimerRules.isRinging(restored, elapsed))
        assertEquals(wall.nowMillis, restored.endsAt)
    }

    @Test
    fun `stopwatch ignores same boot epoch shifts and counts downtime across reboot`() {
        val running = StopwatchRules.resumed(StopwatchState(baseMs = 5_000), durations)
        elapsed = 7_000
        wall.nowMillis = -1_000_000
        val sameBoot = StopwatchRules.restored(running, durations)
        assertEquals(11_000L, StopwatchRules.elapsed(sameBoot, elapsed))

        wall.nowMillis = 16_000
        elapsed = 10
        boot = "boot-2"
        val afterReboot = StopwatchRules.restored(running, durations)
        assertEquals(11_000L, StopwatchRules.elapsed(afterReboot, elapsed))
        assertFalse(afterReboot.baseMs < 0)
    }

    @Test
    fun `legacy epoch records retain their previous meaning`() {
        val timer = TimerState("old", 60_000, 70_000)
        assertEquals(timer, TimerRules.restored(timer, durations))
        val stopwatch = StopwatchState(startedAt = 9_000, running = true)
        assertEquals(stopwatch, StopwatchRules.restored(stopwatch, durations))
    }
}
