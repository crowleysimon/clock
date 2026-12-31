package com.crowleysimon.clock

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.service.AlarmScheduler
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.service.Notifications
import com.crowleysimon.clock.stopwatch.StopwatchState
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.HomeRobot
import com.crowleysimon.clock.testing.robots.StopwatchRobot
import com.crowleysimon.clock.testing.robots.TimerEntryRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * Layer-4/5 integration flows for multi-timer digit shortcuts and AlarmManager
 * re-arming, held-key guards on Timers and Stopwatch, multi-lap stopwatch
 * lifecycle, simultaneous timer + stopwatch foreground notifications, and
 * touch tab switching (guidelines §6).
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class MultiTimerAndStopwatchFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val app = ClockAppRobot(defaultTimeoutMillis = 10_000)

    private val home = HomeRobot(app)
    private val timerEntry = TimerEntryRobot(app)
    private val stopwatch = StopwatchRobot(app)

    @Inject lateinit var machine: ClockStateMachine

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        ShadowAlarmManager.reset()
        hiltRule.inject()
    }

    private fun savedIntent(operation: PendingIntent?): Intent =
        shadowOf(checkNotNull(operation) { "no operation" }).savedIntent

    private fun timerFire() =
        shadowOf(context.getSystemService(AlarmManager::class.java))
            .scheduledAlarms
            .singleOrNull { savedIntent(it.operation).action == AlarmScheduler.ACTION_FIRE_TIMER }

    // -- multi-timer digit shortcuts & AlarmManager ----------------------------

    @Test
    fun timerDigitOneCancelsFirstTimerAndReArmsAlarmManagerForSecond() {
        app.waitForIdle()
        timerEntry.startTimer(1, 0, 0) // 1:00 = 60_000ms
        assertTrue(app.pumpUntil { machine.timers.value.size == 1 })
        timerEntry.startTimer(3, 0, 0) // 3:00 = 180_000ms
        assertTrue(app.pumpUntil { machine.timers.value.size == 2 })

        val first = machine.timers.value[0]
        val second = machine.timers.value[1]
        assertTrue(
            "AlarmManager initially armed for earliest timer in elapsed realtime",
            app.pumpUntil { timerFire()?.triggerAtTime == first.endsAtElapsed },
        )

        // Digit 1 targets timer 1 (row 0 is unnumbered "New timer").
        app.press(app.digitKey(1))
        assertTrue("cancel dialog opened", home.awaitCancelTimerDialog())
        home.confirmCancelTimer()

        assertTrue(
            "only timer 2 survives",
            app.pumpUntil { machine.timers.value.map { it.id } == listOf(second.id) },
        )
        assertTrue(
            "AlarmManager re-armed timer 2's elapsed-realtime end",
            app.pumpUntil { timerFire()?.triggerAtTime == second.endsAtElapsed },
        )
        assertEquals(1, machine.running.value?.timerCount)
    }

    @Test
    fun timerDigitTwoCancelsSecondTimerWhileFirstSurvives() {
        app.waitForIdle()
        timerEntry.startTimer(2, 0, 0) // 2:00
        assertTrue(app.pumpUntil { machine.timers.value.size == 1 })
        timerEntry.startTimer(4, 0, 0) // 4:00
        assertTrue(app.pumpUntil { machine.timers.value.size == 2 })
        val firstId = machine.timers.value[0].id

        app.press(app.digitKey(2))
        assertTrue("cancel dialog opened for timer 2", home.awaitCancelTimerDialog())
        home.confirmCancelTimer()

        assertTrue(
            "timer 1 survived and timer 2 was removed",
            app.pumpUntil { machine.timers.value.map { it.id } == listOf(firstId) },
        )
    }

    // -- held-key repeat guards on Timers & Stopwatch --------------------------

    @Test
    fun heldOkOnNewTimerRowPushesOnlyOneTimerEntry() {
        app.waitForIdle()
        assertTrue(home.isOnTimersTab())

        app.hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        assertTrue("TimerEntry opened", timerEntry.awaitEmpty())

        // One Back must return to Timers tab; a stacked second entry would stay on TimerEntry.
        app.pressBack()
        assertTrue("one Back returned to Timers tab", home.awaitTimersTab())
        assertFalse("TimerEntry is gone", timerEntry.isEmpty())
    }

    @Test
    fun heldOkAndHeldDigitOnStopwatchActOnce() {
        stopwatch.open(checkAlarmsTab = true)

        // Held OK on Start must start once (not start then immediately pause).
        app.hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        assertTrue("stopwatch is running after held Start", app.pumpUntil { machine.stopwatch.value.running })
        assertTrue(stopwatch.isPauseShown())

        // Move to Lap and hold OK -> exactly one lap recorded.
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        assertTrue("a lap was recorded", app.pumpUntil { machine.stopwatch.value.laps.size == 1 })
        assertEquals("held OK recorded exactly one lap", 1, machine.stopwatch.value.laps.size)

        // Reset via row 3, then hold digit 1 -> starts once and stays running.
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("stopwatch reset", app.pumpUntil { machine.stopwatch.value == StopwatchState() })

        app.hold(app.digitKey(1), repeats = 3)
        assertTrue("held digit 1 started once and stayed running", app.pumpUntil { machine.stopwatch.value.running })
    }

    // -- multi-lap ordering & pause/resume/reset -------------------------------

    @Test
    fun stopwatchShowsNewestLapFirstPreservesLapsAcrossPauseResumeAndClearsOnReset() {
        stopwatch.open(checkAlarmsTab = true)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(app.pumpUntil { machine.stopwatch.value.running })

        app.press(KeyEvent.KEYCODE_DPAD_DOWN) // Lap
        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Lap 1
        assertTrue(app.pumpUntil { machine.stopwatch.value.laps.size == 1 })
        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Lap 2
        assertTrue(app.pumpUntil { machine.stopwatch.value.laps.size == 2 })

        assertTrue("Lap 1 rendered", stopwatch.awaitLap(1))
        assertTrue("Lap 2 rendered", stopwatch.awaitLap(2))
        stopwatch.assertLapRenderedAbove(newerLap = 2, olderLap = 1)

        // Pause -> laps stay visible; Resume -> continues with laps intact.
        app.press(KeyEvent.KEYCODE_DPAD_UP) // Pause
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(app.pumpUntil { !machine.stopwatch.value.running })
        assertEquals(2, machine.stopwatch.value.laps.size)
        assertTrue("laps remain visible while paused", stopwatch.hasLap(2))

        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Resume
        assertTrue(app.pumpUntil { machine.stopwatch.value.running })
        assertEquals(2, machine.stopwatch.value.laps.size)

        // Reset -> clears both elapsed and laps.
        stopwatch.activateControl(3) // Reset is control 3 while running
        assertTrue("Reset zeroed stopwatch", app.pumpUntil { machine.stopwatch.value == StopwatchState() })
        assertTrue("lap rows cleared", stopwatch.awaitNoLap(1))
        assertFalse(stopwatch.hasLap(2))
    }

    // -- simultaneous timer + stopwatch foreground notification ----------------

    @Test
    fun simultaneousTimerAndStopwatchDriveCombinedForegroundNotification() {
        app.waitForIdle()
        val service = app.startClockService(context)

        // Start a 2:00 timer.
        timerEntry.startTimer(2, 0, 0)
        assertTrue(
            "running notification shows 1 timer running",
            app.pumpUntil {
                shadowOf(service).lastForegroundNotificationId == Notifications.ID_RUNNING &&
                    shadowOf(service).lastForegroundNotification?.extras?.getString(Notification.EXTRA_TEXT) ==
                    "1 timer running"
            },
        )

        // Also start the stopwatch.
        stopwatch.open(checkAlarmsTab = true)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(app.pumpUntil { machine.stopwatch.value.running })

        assertTrue(
            "notification combines timer and stopwatch",
            app.pumpUntil {
                shadowOf(service).lastForegroundNotification?.extras?.getString(Notification.EXTRA_TEXT) ==
                    "1 timer + stopwatch running"
            },
        )
        assertNotNull(machine.running.value?.timerRemainingMs)
        assertNotNull(machine.running.value?.stopwatchElapsedMs)

        // Reset stopwatch -> notification reverts to timer only.
        stopwatch.activateControl(3)
        assertTrue(
            "notification reverts to timer only after stopwatch reset",
            app.pumpUntil {
                shadowOf(service).lastForegroundNotification?.extras?.getString(Notification.EXTRA_TEXT) ==
                    "1 timer running"
            },
        )

        // Restart stopwatch (control 1 = Start) and cancel timer -> notification switches to stopwatch only.
        stopwatch.activateControl(1)
        assertTrue(app.pumpUntil { machine.stopwatch.value.running })
        val timerId = machine.timers.value.single().id
        machine.cancelTimer(timerId)

        assertTrue(
            "notification switches to Stopwatch running",
            app.pumpUntil {
                shadowOf(service).lastForegroundNotification?.extras?.getString(Notification.EXTRA_TEXT) ==
                    app.string(R.string.notification_stopwatch_running)
            },
        )
        assertNull(machine.running.value?.timerRemainingMs)
        assertNotNull(machine.running.value?.stopwatchElapsedMs)
    }

    // -- touch tab switching ---------------------------------------------------

    @Test
    fun tappingHomeTabsSwitchesBetweenTimersAlarmsAndStopwatch() {
        app.waitForIdle()
        assertTrue(home.isOnTimersTab())

        home.tapAlarmsTab()
        assertTrue("Alarms tab shown", home.awaitAlarmsTab())

        home.tapStopwatchTab()
        assertTrue("Stopwatch tab shown", home.awaitStopwatchTab())

        home.tapTimersTab()
        assertTrue("Timers tab shown", home.awaitTimersTab())
    }
}
