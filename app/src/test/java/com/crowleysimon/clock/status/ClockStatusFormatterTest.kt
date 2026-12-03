package com.crowleysimon.clock.status

import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.timer.TimerState
import com.crowleysimon.family.ui.status.FamilyStatusContract
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClockStatusFormatterTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val now: ZonedDateTime = ZonedDateTime.of(2026, 6, 15, 6, 0, 0, 0, zone)
    private val nowMs: Long = now.toInstant().toEpochMilli()

    private fun alarm(
        id: String,
        hour: Int,
        minute: Int,
        enabled: Boolean = true,
        repeat: Repeat = Repeat.ONCE,
    ) = AlarmEntity(
        id = id,
        hour = hour,
        minute = minute,
        repeat = repeat.name,
        enabled = enabled,
        createdAt = nowMs,
        updatedAt = nowMs,
    )

    @Test
    fun `active running timer takes priority over enabled alarms`() {
        val timer = TimerState(
            id = "t1",
            durationMs = 5 * 60_000L,
            endsAt = nowMs + 4 * 60_000L + 30_000L,
        )
        val alarm = alarm(id = "a1", hour = 7, minute = 0)

        val snapshot = ClockStatusFormatter.format(
            timers = listOf(timer),
            alarms = listOf(alarm),
            nowEpochMs = nowMs,
            zone = zone,
        )

        assertEquals(
            ClockStatusSnapshot(
                text = "Timer 04:30",
                kind = FamilyStatusContract.Clock.KIND_TIMER,
                targetEpochMs = timer.endsAt,
                label = "",
            ),
            snapshot,
        )
    }

    @Test
    fun `picks earliest active timer and formats hours when at least one hour remains`() {
        val later = TimerState(id = "later", durationMs = 2 * 3_600_000L, endsAt = nowMs + 2 * 3_600_000L)
        val earlier = TimerState(
            id = "earlier",
            durationMs = 3_900_000L,
            endsAt = nowMs + 3_900_000L, // 1h 05m 00s
        )

        val snapshot = ClockStatusFormatter.format(
            timers = listOf(later, earlier),
            alarms = emptyList(),
            nowEpochMs = nowMs,
            zone = zone,
        )

        assertEquals("Timer 1:05:00", snapshot?.text)
        assertEquals(FamilyStatusContract.Clock.KIND_TIMER, snapshot?.kind)
        assertEquals(earlier.endsAt, snapshot?.targetEpochMs)
    }

    @Test
    fun `expired timer falls back to next enabled alarm`() {
        val expired = TimerState(id = "t1", durationMs = 60_000L, endsAt = nowMs)
        val disabled = alarm(id = "a0", hour = 6, minute = 30, enabled = false)
        val later = alarm(id = "a2", hour = 8, minute = 15, enabled = true)
        val earlier = alarm(id = "a1", hour = 7, minute = 0, enabled = true)

        val snapshot = ClockStatusFormatter.format(
            timers = listOf(expired),
            alarms = listOf(disabled, later, earlier),
            nowEpochMs = nowMs,
            zone = zone,
        )

        val expectedFire = ZonedDateTime.of(2026, 6, 15, 7, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(
            ClockStatusSnapshot(
                text = "Alarm 07:00",
                kind = FamilyStatusContract.Clock.KIND_ALARM,
                targetEpochMs = expectedFire,
                label = "",
            ),
            snapshot,
        )
    }

    @Test
    fun `returns null when neither timers nor enabled alarms are active`() {
        val disabled = alarm(id = "a1", hour = 7, minute = 0, enabled = false)
        val snapshot = ClockStatusFormatter.format(
            timers = emptyList(),
            alarms = listOf(disabled),
            nowEpochMs = nowMs,
            zone = zone,
        )

        assertNull(snapshot)
    }
}
