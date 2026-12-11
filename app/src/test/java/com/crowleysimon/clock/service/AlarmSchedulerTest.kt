package com.crowleysimon.clock.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.data.ClockDatabase
import com.crowleysimon.clock.di.AppModule
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.MutableClock
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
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
 * The AlarmScheduler against the platform shadow: one pending intent per
 * enabled alarm with the FIRE_ALARM action and the alarm id as its extra,
 * exact while the permission holds, inexact fallback otherwise (Review
 * Focus 5), and cancellations that actually remove alarms.
 */
@RunWith(RobolectricTestRunner::class)
class AlarmSchedulerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = MutableClock(nowMillis = PARIS_NOW_EPOCH)
    private val dao = FakeAlarmDao()
    private val zone: ZoneId = ZoneId.of("Europe/Paris")
    private val alarmManager: AlarmManager = context.getSystemService(AlarmManager::class.java)
    private lateinit var scheduler: AlarmScheduler

    @Before
    fun setUp() {
        context.deleteDatabase("clock.db")
        ShadowAlarmManager.reset()
        scheduler = AlarmScheduler(
            context = context,
            alarmManager = alarmManager,
            repository = AlarmRepository(dao, clock),
            clock = clock,
        )
    }

    @After
    fun tearDown() {
        context.deleteDatabase("clock.db")
    }

    private fun alarm(
        id: String,
        hour: Int,
        minute: Int,
        repeat: Repeat = Repeat.ONCE,
        enabled: Boolean = true,
    ) = AlarmEntity(
        id = id,
        hour = hour,
        minute = minute,
        repeat = repeat.name,
        enabled = enabled,
        createdAt = 0L,
        updatedAt = 0L,
    )

    private fun scheduled() = shadowOf(alarmManager).scheduledAlarms

    private fun pumpUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        return condition()
    }

    @Test
    fun `scheduleAll schedules every enabled alarm at its next fire`() = runTest {
        dao.rows.value = listOf(
            alarm("morning", 7, 30, Repeat.DAILY),
            alarm("weekend", 9, 0, Repeat.WEEKENDS),
        )

        scheduler.scheduleAll(zone = zone)

        val byId = scheduled().associate { scheduledAlarm ->
            savedIntent(scheduledAlarm.operation).getStringExtra(AlarmScheduler.EXTRA_ALARM_ID)!! to scheduledAlarm
        }
        assertEquals(2, byId.size)
        val morning = checkNotNull(byId["morning"])
        assertEquals(
            LocalDateTime.parse("2026-09-21T07:30").atZone(zone).toInstant().toEpochMilli(),
            morning.triggerAtTime,
        )
        val weekend = checkNotNull(byId["weekend"])
        assertEquals(
            "Saturday's next fire",
            LocalDateTime.parse("2026-09-26T09:00").atZone(zone).toInstant().toEpochMilli(),
            weekend.triggerAtTime,
        )
    }

    @Test
    fun `the injected clock follows the platform default zone`() = runTest {
        val originalZone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Paris"))
            // The production clock, pinned to a fixed instant so only its zone
            // can move: ZoneId.systemDefault() must be read on every call.
            val dynamicClock = object : Clock() {
                private val dynamic = AppModule.clock()

                override fun getZone(): ZoneId = dynamic.zone
                override fun withZone(zone: ZoneId): Clock = dynamic.withZone(zone)
                override fun instant(): Instant = Instant.ofEpochMilli(PARIS_NOW_EPOCH)
            }
            val dynamicScheduler = AlarmScheduler(
                context = context,
                alarmManager = alarmManager,
                repository = AlarmRepository(dao, dynamicClock),
                clock = dynamicClock,
            )
            dao.rows.value = listOf(alarm("morning", 7, 30, Repeat.DAILY))

            // ACTION_TIMEZONE_CHANGED has moved the platform to London.
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
            dynamicScheduler.scheduleAll()

            assertEquals(
                "07:30 must follow the new zone instead of the clock's creation zone",
                LocalDateTime.parse("2026-09-21T07:30")
                    .atZone(ZoneId.of("Europe/London")).toInstant().toEpochMilli(),
                scheduled().single().triggerAtTime,
            )
        } finally {
            TimeZone.setDefault(originalZone)
        }
    }

    @Test
    fun `a disabled alarm is never scheduled`() = runTest {
        dao.rows.value = listOf(alarm("off", 7, 30, enabled = false))

        scheduler.scheduleAll(zone = zone)

        assertTrue(scheduled().isEmpty())
    }

    @Test
    fun `the fire intent carries the FIRE_ALARM action and the alarm id extra`() = runTest {
        dao.rows.value = listOf(alarm("morning", 7, 30, Repeat.DAILY))

        scheduler.scheduleAll(zone = zone)

        val intent = savedIntent(scheduled().single().operation)
        assertEquals(AlarmScheduler.ACTION_FIRE_ALARM, intent.action)
        assertEquals("morning", intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID))
    }

    @Test
    fun `exact alarms are exact while the permission is granted`() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        dao.rows.value = listOf(alarm("morning", 7, 30, Repeat.DAILY))

        scheduler.scheduleAll(zone = zone)

        val scheduledAlarm = scheduled().single()
        assertEquals("setExactAndAllowWhileIdle: no window", 0L, scheduledAlarm.windowLengthMs)
        assertTrue(scheduledAlarm.allowWhileIdle)
    }

    @Test
    fun `without the exact-alarm permission the alarm still schedules, just inexact`() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        dao.rows.value = listOf(alarm("morning", 7, 30, Repeat.DAILY))

        scheduler.scheduleAll(zone = zone)

        val scheduledAlarm = scheduled().single()
        assertEquals(
            "the trigger time stays the intended fire time",
            LocalDateTime.parse("2026-09-21T07:30").atZone(zone).toInstant().toEpochMilli(),
            scheduledAlarm.triggerAtTime,
        )
        assertTrue("setWindow fallback keeps a window", scheduledAlarm.windowLengthMs > 0)
    }

    @Test
    fun `cancel removes one alarm's pending fire and leaves the rest`() = runTest {
        dao.rows.value = listOf(alarm("a", 7, 30), alarm("b", 9, 0))
        scheduler.scheduleAll(zone = zone)

        scheduler.cancel("a")

        val remaining = scheduled().single()
        assertEquals("b", savedIntent(remaining.operation).getStringExtra(AlarmScheduler.EXTRA_ALARM_ID))
    }

    @Test
    fun `cancelAll clears every pending fire`() = runTest {
        dao.rows.value = listOf(alarm("a", 7, 30), alarm("b", 9, 0))
        scheduler.scheduleAll(zone = zone)

        scheduler.cancelAll()

        assertTrue(scheduled().isEmpty())
    }

    @Test
    fun `a snooze lands one pending fire at the given epoch`() = runTest {
        dao.rows.value = listOf(alarm("a", 7, 30))

        scheduler.scheduleSnooze("a", fireAtEpoch = clock.nowMillis + 5 * 60_000)

        val scheduledAlarm = scheduled().single()
        assertEquals(clock.nowMillis + 5 * 60_000, scheduledAlarm.triggerAtTime)
        assertEquals("a", savedIntent(scheduledAlarm.operation).getStringExtra(AlarmScheduler.EXTRA_ALARM_ID))
    }

    @Test
    fun bootReceiverReArmsAlarmsBeforeFinishingThePendingResult() {
        // The receiver's scheduler reads the production file-backed database;
        // this independent instance on the same file seeds it.
        context.deleteDatabase("clock.db")
        val seedDatabase = Room.databaseBuilder(context, ClockDatabase::class.java, "clock.db")
            .allowMainThreadQueries()
            .build()
        try {
            runBlocking {
                seedDatabase.alarmDao().upsert(alarm("morning", 7, 30, Repeat.DAILY))
                seedDatabase.alarmDao().upsert(alarm("off", 8, 0, enabled = false))
            }
        } finally {
            seedDatabase.close()
        }

        // Deliver through the platform so the receiver gets a real pending
        // result: goAsync() only works from a framework-dispatched onReceive.
        val receiver = BootReceiver()
        context.registerReceiver(
            receiver,
            IntentFilter(Intent.ACTION_BOOT_COMPLETED),
            Context.RECEIVER_NOT_EXPORTED,
        )
        context.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED))
        ShadowLooper.idleMainLooper()

        assertTrue(
            "the receiver holds the process open with goAsync()",
            shadowOf(receiver).wentAsync(),
        )
        val pendingResult = checkNotNull(shadowOf(receiver).getOriginalPendingResult())
        val finished = shadowOf(pendingResult).getFuture()

        assertTrue(
            "the pending result finishes once the coroutine completes",
            pumpUntil { finished.isDone },
        )
        assertTrue(
            "the enabled alarm is re-armed and the disabled one stays out",
            scheduled().size == 1 &&
                savedIntent(scheduled().single().operation).getStringExtra(AlarmScheduler.EXTRA_ALARM_ID) == "morning",
        )
    }

    private fun savedIntent(operation: PendingIntent?): Intent =
        shadowOf(checkNotNull(operation)).savedIntent

    private companion object {
        // 2026-09-21T04:00:00Z == 06:00 in Paris — a Monday morning.
        val PARIS_NOW_EPOCH: Long =
            LocalDateTime.parse("2026-09-21T04:00").atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
    }
}
