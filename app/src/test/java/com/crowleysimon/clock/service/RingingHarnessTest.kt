package com.crowleysimon.clock.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLooper

/**
 * The machine + scheduler end to end over the shadow: a snooze lands a
 * pending fire at now + the snooze length, and a fired repeating alarm is
 * re-armed for its next day (the boot-survivable schedule).
 */
@RunWith(RobolectricTestRunner::class)
class RingingHarnessTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val zone: ZoneId = ZoneId.of("Europe/Paris")
    private val clock = MutableClock(nowMillis = NOW_EPOCH, zone = zone)
    private val dao = FakeAlarmDao()
    private lateinit var scope: CoroutineScope
    private lateinit var machine: ClockStateMachine
    private lateinit var scheduler: AlarmScheduler

    @Before
    fun setUp() {
        ShadowAlarmManager.reset()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scheduler = AlarmScheduler(
            context = context,
            alarmManager = context.getSystemService(AlarmManager::class.java),
            repository = AlarmRepository(dao, clock),
            clock = clock,
        )
        machine = ClockStateMachine(
            scope = scope,
            clock = clock,
            ringer = FakeRinger(),
            tickIntervalMs = 10,
            alarmRepository = AlarmRepository(dao, clock),
            scheduler = scheduler,
        )
        // 2026-09-21T05:30:05Z == 07:30:05 in Paris — the fire minute itself.
        dao.rows.value = listOf(
            AlarmEntity("daily-1", 7, 30, Repeat.DAILY.name, true, 0L, 0L),
        )
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun pumpUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        return condition()
    }

    private fun scheduled() = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms

    private fun intentOf(operation: PendingIntent?): android.content.Intent =
        shadowOf(operation ?: throw AssertionError("no operation")).savedIntent

    @Test
    fun `firing a repeating alarm re-arms tomorrow's fire`() {
        machine.ring("daily-1")

        assertTrue(
            pumpUntil { scheduled().isNotEmpty() },
        )
        val scheduledAlarm = scheduled().single()
        assertEquals(
            LocalDateTime.parse("2026-09-22T07:30").atZone(zone).toInstant().toEpochMilli(),
            scheduledAlarm.triggerAtTime,
        )
        assertEquals("daily-1", intentOf(scheduledAlarm.operation).getStringExtra(AlarmScheduler.EXTRA_ALARM_ID))
    }

    @Test
    fun `snoozing re-arms the alarm at now plus the snooze length`() {
        machine.ring("daily-1")
        assertTrue(pumpUntil { scheduled().size == 1 }) // tomorrow's fire is armed
        pumpUntil { machine.ringing.value != null }

        machine.snoozeRinging()

        assertTrue(
            pumpUntil {
                val trigger = scheduled().singleOrNull()?.triggerAtTime
                trigger == NOW_EPOCH + 5 * 60_000
            },
        )
        assertEquals("daily-1", intentOf(scheduled().single().operation).getStringExtra(AlarmScheduler.EXTRA_ALARM_ID))
        assertEquals("the ring clears", null, machine.ringing.value)
    }

    @Test
    fun `dismissing keeps tomorrow's fire armed and the sound stops`() {
        machine.ring("daily-1")
        assertTrue(pumpUntil { scheduled().size == 1 })
        pumpUntil { machine.ringing.value != null }

        machine.dismissRinging()

        assertTrue(pumpUntil { machine.ringing.value == null })
        assertTrue(pumpUntil { scheduled().size == 1 })
        assertEquals(
            LocalDateTime.parse("2026-09-22T07:30").atZone(zone).toInstant().toEpochMilli(),
            scheduled().single().triggerAtTime,
        )
    }

    @Test
    fun `a one-shot alarm disables at fire time and leaves nothing armed`() {
        dao.rows.value = listOf(
            AlarmEntity("once-1", 7, 30, Repeat.ONCE.name, true, 0L, 0L),
        )

        machine.ring("once-1")
        assertTrue(pumpUntil { machine.ringing.value != null })

        assertTrue(pumpUntil { !dao.rows.value.single().enabled })
        assertTrue(
            "the fired one-shot must not be re-armed for tomorrow",
            pumpUntil { scheduled().isEmpty() },
        )
    }

    @Test
    fun `a second fired one-shot queues until the ringing one is dismissed`() {
        dao.rows.value = listOf(
            AlarmEntity("once-a", 7, 30, Repeat.ONCE.name, true, 0L, 0L),
            AlarmEntity("once-b", 7, 30, Repeat.ONCE.name, true, 0L, 0L),
        )

        machine.ring("once-a")
        machine.ring("once-b")

        assertTrue(pumpUntil { machine.ringing.value?.id == "once-a" })
        assertTrue(pumpUntil { !dao.rows.value.first { it.id == "once-a" }.enabled })
        assertTrue(
            "the queued one-shot must stay enabled until it rings",
            dao.rows.value.first { it.id == "once-b" }.enabled,
        )
        assertEquals("once-a", machine.ringing.value?.id)

        machine.dismissRinging()
        assertTrue(
            "the next fired one-shot takes the cleared slot",
            pumpUntil { machine.ringing.value?.id == "once-b" },
        )

        machine.dismissRinging()
        assertTrue(
            "the queued one-shot disables once it has rung",
            pumpUntil { !dao.rows.value.first { it.id == "once-b" }.enabled },
        )
        assertTrue(
            "nothing remains armed after both one-shots have rung",
            pumpUntil { scheduled().isEmpty() },
        )
        assertEquals(null, machine.ringing.value)
    }

    @Test
    fun `snooze survives re-scheduling from another alarm's mutation`() {
        dao.rows.value = listOf(
            AlarmEntity("daily-1", 7, 30, Repeat.DAILY.name, true, 0L, 0L),
            AlarmEntity("daily-2", 8, 0, Repeat.DAILY.name, true, 0L, 0L),
        )
        machine.ring("daily-1")
        assertTrue(pumpUntil { scheduled().size == 2 }) // both tomorrow fires armed
        pumpUntil { machine.ringing.value != null }

        machine.snoozeRinging()
        assertTrue(pumpUntil { scheduled().size == 2 }) // snooze fire + daily-2

        machine.setAlarmEnabled("daily-2", enabled = false)

        assertTrue(
            "the snoozed fire must survive the wholesale re-arm",
            pumpUntil {
                val trigger = scheduled().singleOrNull()?.triggerAtTime
                trigger == NOW_EPOCH + 5 * 60_000
            },
        )
        assertEquals("daily-1", intentOf(scheduled().single().operation).getStringExtra(AlarmScheduler.EXTRA_ALARM_ID))
    }

    @Test
    fun `dismissing one alarm keeps another alarm's pending snooze`() {
        dao.rows.value = listOf(
            AlarmEntity("daily-1", 7, 30, Repeat.DAILY.name, true, 0L, 0L),
            AlarmEntity("daily-2", 8, 0, Repeat.DAILY.name, true, 0L, 0L),
        )
        machine.ring("daily-2")
        assertTrue(pumpUntil { machine.ringing.value?.id == "daily-2" })
        machine.snoozeRinging()
        assertTrue(pumpUntil { scheduled().size == 2 })

        machine.ring("daily-1")
        pumpUntil { machine.ringing.value != null }
        machine.dismissRinging()

        assertTrue(
            pumpUntil {
                scheduled().any {
                    it.triggerAtTime == NOW_EPOCH + 5 * 60_000 &&
                        intentOf(it.operation).getStringExtra(AlarmScheduler.EXTRA_ALARM_ID) == "daily-2"
                }
            },
        )
    }

    private companion object {
        val NOW_EPOCH: Long =
            LocalDateTime.parse("2026-09-21T05:30:05").atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
    }
}
