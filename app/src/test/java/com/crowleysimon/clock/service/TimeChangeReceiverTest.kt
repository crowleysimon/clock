package com.crowleysimon.clock.service

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.TimeZone
import javax.inject.Inject
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLooper

/**
 * A clock or time-zone change must re-arm the enabled alarms through the
 * manifest-declared receiver. The zone case is the one that matters most:
 * the injected clock keeps the zone it was created with, so re-scheduling
 * with it would leave 07:30 firing at the old zone's instant. This test pins
 * the clock to Paris before the platform moves to London and expects the
 * alarm at 07:30 London, not 06:30 London.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class TimeChangeReceiverTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @Inject lateinit var dao: AlarmDao

    @Inject lateinit var clock: Clock

    @Inject lateinit var machine: ClockStateMachine

    @Inject lateinit var alarmRepository: com.crowleysimon.clock.data.AlarmRepository

    @Inject lateinit var scheduler: AlarmScheduler

    @Inject lateinit var settings: com.crowleysimon.clock.settings.SettingsStore

    @Inject lateinit var timerStore: com.crowleysimon.clock.timer.TimerStore

    @Inject lateinit var scheduleStore: ScheduleStore

    @Inject lateinit var ringer: Ringer

    @Inject lateinit var appScope: kotlinx.coroutines.CoroutineScope

    @Inject @com.crowleysimon.clock.di.MachineScope lateinit var machineScope: kotlinx.coroutines.CoroutineScope

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alarmManager: AlarmManager = context.getSystemService(AlarmManager::class.java)
    private lateinit var originalZone: TimeZone

    @Before
    fun setUp() {
        originalZone = TimeZone.getDefault()
        // Robolectric's reset restores the host's zone, so pin Paris *after*
        // it: the injected clock is created by the next call and must capture
        // Paris, not whatever zone the machine happens to run in.
        ShadowAlarmManager.reset()
        TimeZone.setDefault(TimeZone.getTimeZone(PARIS.id))
        hiltRule.inject()
        runBlocking {
            dao.upsert(
                AlarmEntity(
                    id = "morning",
                    hour = 7,
                    minute = 30,
                    repeat = Repeat.DAILY.name,
                    enabled = true,
                    createdAt = 0L,
                    updatedAt = 0L,
                ),
            )
        }
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(originalZone)
    }

    @Test
    fun timeZoneChangeReArmsAlarmsAtTheNewWallClock() {
        // The injected clock still resolves wall-clock times in Paris; the
        // receiver must not reuse it for the new zone.
        assertEquals(PARIS, clock.zone)

        TimeZone.setDefault(TimeZone.getTimeZone(LONDON.id))
        context.sendBroadcast(Intent(Intent.ACTION_TIMEZONE_CHANGED))
        ShadowLooper.idleMainLooper()

        assertTrue(
            "the time-zone change broadcast re-arms the enabled alarm",
            pumpUntil { scheduled().isNotEmpty() },
        )
        assertEquals(
            "07:30 must be resolved in the new zone, not the clock's old one",
            LocalTime.of(7, 30),
            fireTimeIn(LONDON),
        )
    }

    @Test
    fun timeChangeReArmsAlarmsAtTheCurrentWallClock() {
        context.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
        ShadowLooper.idleMainLooper()

        assertTrue(
            "the time-change broadcast re-arms the enabled alarm",
            pumpUntil { scheduled().isNotEmpty() },
        )
        assertEquals(LocalTime.of(7, 30), fireTimeIn(clock.zone))
    }

    /**
     * A re-arm is wholesale: [AlarmScheduler.scheduleAll] cancels every
     * pending fire before arming the next ordinary one. A snooze therefore
     * only survives if the re-arm carries the machine's snooze snapshot. A
     * ONCE alarm is the sharpest case — it disabled itself when it fired, so
     * without the snapshot the time change leaves it with no fire at all.
     */
    @Test
    fun timeZoneChangeKeepsAPendingSnooze() {
        runBlocking {
            dao.upsert(
                AlarmEntity(
                    id = "once",
                    hour = 7,
                    minute = 30,
                    repeat = Repeat.ONCE.name,
                    enabled = true,
                    createdAt = 0L,
                    updatedAt = 0L,
                ),
            )
        }
        machine.ring("once")
        assertTrue("the one-shot rings", pumpUntil { machine.ringing.value?.id == "once" })
        assertTrue(
            "the fired one-shot auto-disables",
            pumpUntil { runBlocking { dao.findById("once")?.enabled } == false },
        )

        machine.snoozeRinging()
        var persistedSnooze: Long? = null
        assertTrue("the snooze deadline is persisted", pumpUntil {
            persistedSnooze = runBlocking { timerStore.loadSnoozes()["once"] }
            persistedSnooze != null
        })
        val snoozedAt = checkNotNull(persistedSnooze)
        assertTrue("the persisted snooze fire is armed", pumpUntil { fireOf("once") == snoozedAt })

        TimeZone.setDefault(TimeZone.getTimeZone(LONDON.id))
        context.sendBroadcast(Intent(Intent.ACTION_TIMEZONE_CHANGED))
        ShadowLooper.idleMainLooper()

        assertTrue(
            "the re-arm resolves the daily alarm against the new zone",
            pumpUntil {
                fireOf("morning")?.let {
                    Instant.ofEpochMilli(it).atZone(LONDON).toLocalTime() == LocalTime.of(7, 30)
                } == true
            },
        )
        assertTrue(
            "the pending snooze must survive the wholesale re-arm",
            pumpUntil { fireOf("once") == snoozedAt },
        )
    }

    @Test
    fun coldProcessTimeZoneChangeKeepsAPendingSnooze() {
        runBlocking {
            dao.upsert(
                AlarmEntity(
                    id = "once",
                    hour = 7,
                    minute = 30,
                    repeat = Repeat.ONCE.name,
                    enabled = true,
                    createdAt = 0L,
                    updatedAt = 0L,
                ),
            )
        }
        machine.ring("once")
        assertTrue("the one-shot rings", pumpUntil { machine.ringing.value?.id == "once" })
        assertTrue(
            "the fired one-shot auto-disables",
            pumpUntil { runBlocking { dao.findById("once")?.enabled } == false },
        )

        machine.snoozeRinging()
        var persistedSnooze: Long? = null
        assertTrue("the snooze deadline is persisted", pumpUntil {
            persistedSnooze = runBlocking { timerStore.loadSnoozes()["once"] }
            persistedSnooze != null
        })
        val snoozedAt = checkNotNull(persistedSnooze)
        assertTrue("the persisted snooze fire is armed", pumpUntil { fireOf("once") == snoozedAt })
        // Wait for the snooze deadline to persist to TimerStore before simulating process death.
        assertTrue(
            "the snooze deadline is persisted",
            pumpUntil { runBlocking { timerStore.loadSnoozes()["once"] } == snoozedAt },
        )

        // Simulate Android killing Clock and starting a fresh ClockStateMachine
        // with an empty in-memory snooze map before TIMEZONE_CHANGED arrives.
        val freshReconciler = ScheduleReconciler(scheduler, alarmRepository, scheduleStore, machineScope)
        val freshMachine = ClockStateMachine(
            scope = machineScope,
            clock = clock,
            ringer = ringer,
            alarmRepository = alarmRepository,
            scheduler = scheduler,
            settings = settings,
            timerStore = timerStore,
            reconciler = freshReconciler,
        )
        var rearmed = false
        appScope.launch {
            freshMachine.rearmForTimeChange(LONDON)
            rearmed = true
        }
        assertTrue("fresh machine completes time-zone re-arm", pumpUntil { rearmed })

        assertTrue(
            "07:30 daily alarm resolves in London",
            pumpUntil {
                fireOf("morning")?.let {
                    Instant.ofEpochMilli(it).atZone(LONDON).toLocalTime() == LocalTime.of(7, 30)
                } == true
            },
        )
        assertEquals(
            "the persisted snooze survives a cold-process wholesale re-arm",
            snoozedAt,
            fireOf("once"),
        )
    }

    private fun scheduled() = shadowOf(alarmManager).scheduledAlarms

    private fun fireOf(alarmId: String): Long? =
        scheduled().firstOrNull {
            shadowOf(checkNotNull(it.operation)).savedIntent.data?.let { uri ->
                uri.scheme == "clock" && uri.host == "alarm" && uri.lastPathSegment == alarmId
            } == true
        }?.triggerAtTime

    private fun fireTimeIn(zone: ZoneId): LocalTime =
        Instant.ofEpochMilli(scheduled().single().triggerAtTime).atZone(zone).toLocalTime()

    private fun pumpUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        return condition()
    }

    private companion object {
        val PARIS: ZoneId = ZoneId.of("Europe/Paris")
        val LONDON: ZoneId = ZoneId.of("Europe/London")
    }
}
