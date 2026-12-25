package com.crowleysimon.clock

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.service.AlarmScheduler
import com.crowleysimon.clock.service.ClockService
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.service.Notifications
import com.crowleysimon.clock.stopwatch.StopwatchState
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.timeractivity.TimerActivityRobot
import com.crowleysimon.clock.testing.robots.timeractivity.openStopwatchCheckingAlarms
import com.crowleysimon.clock.testing.robots.timeractivity.pressBackDispatcher
import com.crowleysimon.clock.testing.robots.timeractivity.startTimerViaKeypad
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
import org.robolectric.Robolectric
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
    val app = ClockAppRobot()

    @Inject lateinit var machine: ClockStateMachine

    private val clock = TimerActivityRobot(app, defaultTimeoutMillis = 10_000)
    private val activity get() = app.activity

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context.getString(id)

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
        clock.waitForIdle()
        clock.startTimerViaKeypad(1, 0, 0) // 1:00 = 60_000ms
        assertTrue(clock.pumpUntil { machine.timers.value.size == 1 })
        clock.startTimerViaKeypad(3, 0, 0) // 3:00 = 180_000ms
        assertTrue(clock.pumpUntil { machine.timers.value.size == 2 })

        val first = machine.timers.value[0]
        val second = machine.timers.value[1]
        assertTrue(
            "AlarmManager initially armed for earliest timer in elapsed realtime",
            clock.pumpUntil { timerFire()?.triggerAtTime == first.endsAtElapsed },
        )

        // Digit 1 targets timer 1 (row 0 is unnumbered "New timer").
        clock.press(clock.digit(1))
        assertTrue("cancel dialog opened", clock.pumpUntil { clock.present(str(R.string.timer_cancel_title)) })
        clock.clickText(str(R.string.timer_cancel_confirm))
        clock.settle()

        assertTrue(
            "only timer 2 survives",
            clock.pumpUntil { machine.timers.value.map { it.id } == listOf(second.id) },
        )
        assertTrue(
            "AlarmManager re-armed timer 2's elapsed-realtime end",
            clock.pumpUntil { timerFire()?.triggerAtTime == second.endsAtElapsed },
        )
        assertEquals(1, machine.running.value?.timerCount)
    }

    @Test
    fun timerDigitTwoCancelsSecondTimerWhileFirstSurvives() {
        clock.waitForIdle()
        clock.startTimerViaKeypad(2, 0, 0) // 2:00
        assertTrue(clock.pumpUntil { machine.timers.value.size == 1 })
        clock.startTimerViaKeypad(4, 0, 0) // 4:00
        assertTrue(clock.pumpUntil { machine.timers.value.size == 2 })
        val firstId = machine.timers.value[0].id

        clock.press(clock.digit(2))
        assertTrue("cancel dialog opened for timer 2", clock.pumpUntil { clock.present(str(R.string.timer_cancel_title)) })
        clock.clickText(str(R.string.timer_cancel_confirm))
        clock.settle()

        assertTrue(
            "timer 1 survived and timer 2 was removed",
            clock.pumpUntil { machine.timers.value.map { it.id } == listOf(firstId) },
        )
    }

    // -- held-key repeat guards on Timers & Stopwatch --------------------------

    @Test
    fun heldOkOnNewTimerRowPushesOnlyOneTimerEntry() {
        clock.waitForIdle()
        assertTrue(clock.present(str(R.string.timer_new_row)))

        clock.hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        assertTrue("TimerEntry opened", clock.pumpUntil { clock.present("0:00") })

        // One Back must return to Timers tab; a stacked second entry would stay on TimerEntry.
        clock.pressBackDispatcher()
        assertTrue("one Back returned to Timers tab", clock.pumpUntil { clock.present(str(R.string.timer_new_row)) })
        assertFalse("TimerEntry is gone", clock.present("0:00"))
    }

    @Test
    fun heldOkAndHeldDigitOnStopwatchActOnce() {
        clock.openStopwatchCheckingAlarms()

        // Held OK on Start must start once (not start then immediately pause).
        clock.hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        assertTrue("stopwatch is running after held Start", clock.pumpUntil { machine.stopwatch.value.running })
        assertTrue(clock.present(str(R.string.stopwatch_pause)))

        // Move to Lap and hold OK -> exactly one lap recorded.
        clock.press(KeyEvent.KEYCODE_DPAD_DOWN)
        clock.hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        assertTrue("a lap was recorded", clock.pumpUntil { machine.stopwatch.value.laps.size == 1 })
        assertEquals("held OK recorded exactly one lap", 1, machine.stopwatch.value.laps.size)

        // Reset via row 3, then hold digit 1 -> starts once and stays running.
        clock.press(KeyEvent.KEYCODE_DPAD_DOWN)
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("stopwatch reset", clock.pumpUntil { machine.stopwatch.value == StopwatchState() })

        clock.hold(clock.digit(1), repeats = 3)
        assertTrue("held digit 1 started once and stayed running", clock.pumpUntil { machine.stopwatch.value.running })
    }

    // -- multi-lap ordering & pause/resume/reset -------------------------------

    @Test
    fun stopwatchShowsNewestLapFirstPreservesLapsAcrossPauseResumeAndClearsOnReset() {
        clock.openStopwatchCheckingAlarms()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(clock.pumpUntil { machine.stopwatch.value.running })

        clock.press(KeyEvent.KEYCODE_DPAD_DOWN) // Lap
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Lap 1
        assertTrue(clock.pumpUntil { machine.stopwatch.value.laps.size == 1 })
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Lap 2
        assertTrue(clock.pumpUntil { machine.stopwatch.value.laps.size == 2 })

        assertTrue("Lap 1 rendered", clock.pumpUntil { clock.present("Lap 1 · ", substring = true) })
        assertTrue("Lap 2 rendered", clock.pumpUntil { clock.present("Lap 2 · ", substring = true) })
        val lap1Top = clock.topOfText("Lap 1 · ", substring = true)
        val lap2Top = clock.topOfText("Lap 2 · ", substring = true)
        assertTrue("newest lap (Lap 2) renders above Lap 1", lap2Top < lap1Top)

        // Pause -> laps stay visible; Resume -> continues with laps intact.
        clock.press(KeyEvent.KEYCODE_DPAD_UP) // Pause
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(clock.pumpUntil { !machine.stopwatch.value.running })
        assertEquals(2, machine.stopwatch.value.laps.size)
        assertTrue("laps remain visible while paused", clock.present("Lap 2 · ", substring = true))

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Resume
        assertTrue(clock.pumpUntil { machine.stopwatch.value.running })
        assertEquals(2, machine.stopwatch.value.laps.size)

        // Reset -> clears both elapsed and laps.
        clock.press(clock.digit(3)) // Reset is control 3 while running
        assertTrue("Reset zeroed stopwatch", clock.pumpUntil { machine.stopwatch.value == StopwatchState() })
        assertTrue("lap rows cleared", clock.pumpUntil { !clock.present("Lap 1 · ", substring = true) })
        assertFalse(clock.present("Lap 2 · ", substring = true))
    }

    // -- simultaneous timer + stopwatch foreground notification ----------------

    @Test
    fun simultaneousTimerAndStopwatchDriveCombinedForegroundNotification() {
        clock.waitForIdle()
        val serviceIntent = Intent(context, ClockService::class.java)
        val service = Robolectric.buildService(ClockService::class.java, serviceIntent).create().get()

        // Start a 2:00 timer.
        clock.startTimerViaKeypad(2, 0, 0)
        assertTrue(
            "running notification shows 1 timer running",
            clock.pumpUntil {
                shadowOf(service).lastForegroundNotificationId == Notifications.ID_RUNNING &&
                    shadowOf(service).lastForegroundNotification?.extras?.getString(Notification.EXTRA_TEXT) ==
                    "1 timer running"
            },
        )

        // Also start the stopwatch.
        clock.openStopwatchCheckingAlarms()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(clock.pumpUntil { machine.stopwatch.value.running })

        assertTrue(
            "notification combines timer and stopwatch",
            clock.pumpUntil {
                shadowOf(service).lastForegroundNotification?.extras?.getString(Notification.EXTRA_TEXT) ==
                    "1 timer + stopwatch running"
            },
        )
        assertNotNull(machine.running.value?.timerRemainingMs)
        assertNotNull(machine.running.value?.stopwatchElapsedMs)

        // Reset stopwatch -> notification reverts to timer only.
        clock.press(clock.digit(3))
        assertTrue(
            "notification reverts to timer only after stopwatch reset",
            clock.pumpUntil {
                shadowOf(service).lastForegroundNotification?.extras?.getString(Notification.EXTRA_TEXT) ==
                    "1 timer running"
            },
        )

        // Restart stopwatch (control 1 = Start) and cancel timer -> notification switches to stopwatch only.
        clock.press(clock.digit(1))
        assertTrue(clock.pumpUntil { machine.stopwatch.value.running })
        val timerId = machine.timers.value.single().id
        machine.cancelTimer(timerId)

        assertTrue(
            "notification switches to Stopwatch running",
            clock.pumpUntil {
                shadowOf(service).lastForegroundNotification?.extras?.getString(Notification.EXTRA_TEXT) ==
                    str(R.string.notification_stopwatch_running)
            },
        )
        assertNull(machine.running.value?.timerRemainingMs)
        assertNotNull(machine.running.value?.stopwatchElapsedMs)
    }

    // -- touch tab switching ---------------------------------------------------

    @Test
    fun tappingHomeTabsSwitchesBetweenTimersAlarmsAndStopwatch() {
        clock.waitForIdle()
        assertTrue(clock.present(str(R.string.timer_new_row)))

        clock.clickText(str(R.string.tab_alarms))
        clock.settle()
        assertTrue("Alarms tab shown", clock.pumpUntil { clock.present(str(R.string.alarm_new_row)) })

        clock.clickText(str(R.string.tab_stopwatch))
        clock.settle()
        assertTrue("Stopwatch tab shown", clock.pumpUntil { clock.present(str(R.string.stopwatch_start)) })

        clock.clickText(str(R.string.tab_timers))
        clock.settle()
        assertTrue("Timers tab shown", clock.pumpUntil { clock.present(str(R.string.timer_new_row)) })
    }
}
