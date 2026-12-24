package com.crowleysimon.clock.service

import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.stopwatch.StopwatchState
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Harness test for the clock state machine: a mutable clock and a fast ticker
 * drive it without a real service (ClockService delegates to the same flows).
 * `pumpUntil` polls with ≤10 ms sleeps — no long Thread.sleep loops.
 */
class ServiceHarnessTest {
    private lateinit var scope: CoroutineScope
    private lateinit var clock: MutableClock
    private lateinit var ringer: FakeRinger
    private lateinit var machine: ClockStateMachine

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        clock = MutableClock(nowMillis = 1_000)
        ringer = FakeRinger()
        machine = ClockStateMachine(
            scope = scope,
            clock = clock,
            ringer = ringer,
            tickIntervalMs = 10,
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun pumpUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        return condition()
    }

    @Test
    fun `starting a timer lists a row ending at now plus the duration`() {
        val id = machine.startTimer(durationMs = 60_000)

        assertTrue(
            pumpUntil {
                machine.timers.value.any { it.id == id } &&
                    machine.running.value == RunningInfo(timerRemainingMs = 60_000, timerCount = 1)
            },
        )
        val timer = machine.timers.value.single()
        assertEquals(61_000L, timer.endsAt)
        assertEquals(60_000L, timer.durationMs)
    }

    @Test
    fun `an expired timer rings while staying listed until dismissed`() {
        val id = machine.startTimer(durationMs = 60_000)
        clock.nowMillis = 62_000

        assertTrue(pumpUntil { machine.ringing.value != null })
        assertEquals(id, machine.ringing.value?.id)
        assertEquals(false, machine.ringing.value?.isAlarm)
        assertTrue("the ringing row stays listed", machine.timers.value.any { it.id == id })
        assertEquals(1, ringer.starts)
        assertEquals(0, ringer.stops)
    }

    @Test
    fun `dismissing removes the row, clears ringing and stops the sound`() {
        val id = machine.startTimer(durationMs = 60_000)
        clock.nowMillis = 62_000
        pumpUntil { machine.ringing.value != null }

        machine.dismissRinging()

        assertTrue(pumpUntil { machine.ringing.value == null && machine.timers.value.isEmpty() })
        assertEquals(1, ringer.stops)
        assertNull("no foreground signal with nothing running", machine.running.value)
    }

    @Test
    fun `dismissal closes coalesced expired timers without replaying each one`() {
        machine.startTimer(durationMs = 60_000)
        val second = machine.startTimer(durationMs = 30_000)
        clock.nowMillis = 70_000
        assertTrue(pumpUntil { machine.ringing.value != null })
        val firstRinging = machine.ringing.value!!.id

        machine.dismissRinging()

        assertTrue(
            "both expired rows close with the coalesced ring: ${machine.timers.value}",
            pumpUntil { machine.ringing.value == null && machine.timers.value.isEmpty() },
        )
        assertFalse(machine.timers.value.any { it.id == firstRinging || it.id == second })
        assertEquals("the expired group rings only once", 1, ringer.starts)
        assertEquals(1, ringer.stops)
    }

    @Test
    fun `cancelling removes a running row and stops the foreground signal`() {
        val id = machine.startTimer(durationMs = 60_000)

        machine.cancelTimer(id)

        assertTrue(pumpUntil { machine.timers.value.isEmpty() })
        assertNull(machine.running.value)
        assertEquals(0, ringer.starts)
    }

    @Test
    fun `cancelling a ringing timer clears the ring and stops the sound`() {
        val id = machine.startTimer(durationMs = 60_000)
        clock.nowMillis = 70_000
        assertTrue(pumpUntil { machine.ringing.value != null })

        machine.cancelTimer(id)

        assertTrue(pumpUntil { machine.ringing.value == null && machine.timers.value.isEmpty() })
        assertEquals("the sound stops", 1, ringer.stops)
        assertNull("no foreground signal with nothing left", machine.running.value)
    }

    @Test
    fun `the running signal reports the first timer's remaining and the count`() {
        machine.startTimer(durationMs = 60_000)
        machine.startTimer(durationMs = 30_000)

        assertTrue(
            pumpUntil {
                machine.running.value == RunningInfo(timerRemainingMs = 60_000, timerCount = 2)
            },
        )
    }

    @Test
    fun `a cancelled timer does not ring even after its deadline`() {
        val id = machine.startTimer(durationMs = 60_000)
        machine.cancelTimer(id)
        clock.nowMillis = 70_000

        pumpUntil(timeoutMs = 100) { false }
        assertNull(machine.ringing.value)
        assertTrue(pumpUntil { machine.running.value == null })
    }

    @Test
    fun `starting the stopwatch raises the foreground signal with the elapsed`() {
        machine.stopwatchStart() // startedAt = 1_000
        clock.nowMillis = 4_000

        assertTrue(pumpUntil { machine.running.value?.stopwatchElapsedMs == 3_000L })
        assertEquals(0, machine.running.value?.timerCount)
    }

    @Test
    fun `starting the stopwatch while it runs does not restart it`() {
        machine.stopwatchStart() // startedAt = 1_000
        clock.nowMillis = 3_000
        pumpUntil { machine.stopwatch.value.running }

        machine.stopwatchStart()

        assertEquals("the start instant is untouched", 1_000L, machine.stopwatch.value.startedAt)
    }

    @Test
    fun `pausing freezes the stopwatch and stops the foreground signal`() {
        machine.stopwatchStart() // startedAt = 1_000
        clock.nowMillis = 3_000
        pumpUntil { machine.stopwatch.value.running }

        machine.stopwatchPause()
        clock.nowMillis = 30_000

        assertTrue(pumpUntil { machine.running.value == null })
        assertEquals("elapsed frozen at the base", 2_000L, machine.stopwatch.value.baseMs)
        assertFalse(machine.stopwatch.value.running)
    }

    @Test
    fun `resuming the stopwatch accumulates onto the frozen base`() {
        machine.stopwatchStart() // startedAt = 1_000
        clock.nowMillis = 3_000
        machine.stopwatchPause() // base = 2_000

        machine.stopwatchResume() // startedAt = 3_000
        clock.nowMillis = 5_500

        assertTrue(pumpUntil { machine.running.value?.stopwatchElapsedMs == 4_500L })
        assertTrue(machine.stopwatch.value.running)
    }

    @Test
    fun `lapping records the total elapsed and the run keeps going`() {
        machine.stopwatchStart() // startedAt = 1_000
        clock.nowMillis = 2_000

        machine.stopwatchLap()

        assertEquals(listOf(1_000L), machine.stopwatch.value.laps)
        assertTrue(pumpUntil { machine.running.value != null })
    }

    @Test
    fun `reset clears the stopwatch and the foreground signal`() {
        machine.stopwatchStart()
        machine.stopwatchLap()

        machine.stopwatchReset()

        assertTrue(pumpUntil { machine.stopwatch.value == StopwatchState() })
        assertTrue(pumpUntil { machine.running.value == null })
    }

    @Test
    fun `the running signal reports the timer first while both run`() {
        machine.startTimer(durationMs = 60_000)
        machine.stopwatchStart() // startedAt = 1_000
        clock.nowMillis = 4_000

        assertTrue(pumpUntil { machine.running.value?.timerRemainingMs == 57_000L })
        assertTrue(pumpUntil { machine.running.value?.stopwatchElapsedMs == 3_000L })
        assertEquals(1, machine.running.value?.timerCount)
    }

    @Test
    fun `a ringing timer does not stop the stopwatch foreground signal`() {
        machine.startTimer(durationMs = 60_000)
        machine.stopwatchStart() // startedAt = 1_000
        clock.nowMillis = 70_000

        assertTrue(pumpUntil { machine.ringing.value != null })
        assertTrue(
            "the stopwatch alone keeps the signal up",
            pumpUntil {
                val info = machine.running.value
                info != null && info.timerRemainingMs == null && info.stopwatchElapsedMs != null
            },
        )
    }

    @Test
    fun `an alarm fires into the ringing state and starts the sound`() {
        machine.ring("alarm-1")

        assertTrue(pumpUntil { machine.ringing.value == RingingState(id = "alarm-1", isAlarm = true) })
        assertEquals(1, ringer.starts)
    }

    @Test
    fun `a second alarm does not interrupt the ringing alarm`() {
        machine.ring("alarm-1")

        machine.ring("alarm-2")

        assertTrue(pumpUntil { machine.ringing.value == RingingState(id = "alarm-1", isAlarm = true) })
        assertEquals("only the first ring starts the sound", 1, ringer.starts)
    }

    @Test
    fun `dismissing an alarm ring clears it without touching timers`() {
        val timerId = machine.startTimer(durationMs = 60_000)
        machine.ring("alarm-1")
        pumpUntil { machine.ringing.value != null }

        machine.dismissRinging()

        assertTrue(pumpUntil { machine.ringing.value == null })
        assertEquals("the sound stops", 1, ringer.stops)
        assertTrue("the timer row survives", machine.timers.value.any { it.id == timerId })
    }

    @Test
    fun `saving an alarm lists it and the store actions follow through`() {
        val dao = FakeAlarmDao()
        val alarmMachine = ClockStateMachine(
            scope = scope,
            clock = clock,
            ringer = ringer,
            tickIntervalMs = 10,
            alarmRepository = AlarmRepository(dao, clock),
        )
        val alarm = alarmMachine.newAlarm()

        alarmMachine.saveAlarm(alarm)
        assertTrue(pumpUntil { alarmMachine.alarms.value.any { it.id == alarm.id } })

        alarmMachine.setAlarmEnabled(alarm.id, enabled = false)
        assertTrue(pumpUntil { dao.rows.value.firstOrNull { it.id == alarm.id }?.enabled == false })

        alarmMachine.deleteAlarm(alarm.id)
        assertTrue(pumpUntil { dao.rows.value.isEmpty() && alarmMachine.alarms.value.isEmpty() })
    }

    @Test
    fun `a new alarm defaults to 07h00 once enabled`() {
        val alarm = machine.newAlarm()

        assertEquals(7, alarm.hour)
        assertEquals(0, alarm.minute)
        assertEquals(Repeat.ONCE.name, alarm.repeat)
        assertTrue(alarm.enabled)
        assertEquals("the repository stamps createdAt from 0", 0L, alarm.createdAt)
    }
}
