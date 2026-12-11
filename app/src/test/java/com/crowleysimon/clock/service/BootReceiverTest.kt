package com.crowleysimon.clock.service

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.timer.TimerStore
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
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
 * A reboot must restore the snoozes persisted by the state machine. The
 * wholesale re-arm cancels every pending fire first, so a disabled ONCE alarm
 * whose snooze is still pending is only re-armed if the receiver loads the
 * persisted snooze map before calling the scheduler.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class BootReceiverTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @Inject lateinit var dao: AlarmDao

    @Inject lateinit var clock: Clock

    @Inject lateinit var timerStore: TimerStore

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alarmManager: AlarmManager = context.getSystemService(AlarmManager::class.java)

    @Before
    fun setUp() {
        ShadowAlarmManager.reset()
        hiltRule.inject()
    }

    @Test
    fun bootReArmsAPersistedSnooze() {
        val alarmTime = clock.instant().atZone(clock.zone).plusHours(3)
        val snoozedAt = clock.millis() + 60 * 60_000L
        runBlocking {
            dao.upsert(
                AlarmEntity(
                    id = "once",
                    hour = alarmTime.hour,
                    minute = alarmTime.minute,
                    repeat = Repeat.ONCE.name,
                    enabled = false,
                    createdAt = 0L,
                    updatedAt = 0L,
                ),
            )
            timerStore.saveSnoozes(mapOf("once" to snoozedAt))
        }

        context.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED))
        ShadowLooper.idleMainLooper()

        assertTrue(
            "the reboot re-arms the persisted snooze",
            pumpUntil { fireOf("once") != null },
        )
        assertEquals(
            "the fired one-shot rings at its persisted snooze instant",
            snoozedAt,
            fireOf("once"),
        )
    }

    private fun scheduled() = shadowOf(alarmManager).scheduledAlarms

    private fun fireOf(alarmId: String): Long? =
        scheduled().firstOrNull {
            shadowOf(checkNotNull(it.operation)).savedIntent
                .getStringExtra(AlarmScheduler.EXTRA_ALARM_ID) == alarmId
        }?.triggerAtTime

    private fun pumpUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        return condition()
    }
}
