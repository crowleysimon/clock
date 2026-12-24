package com.crowleysimon.clock

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.service.AlarmScheduler
import com.crowleysimon.clock.service.ClockService
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.service.Notifications
import com.crowleysimon.clock.stopwatch.StopwatchState
import com.crowleysimon.clock.testing.dispatchHeldKey
import com.crowleysimon.clock.testing.dispatchKey
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.util.concurrent.TimeUnit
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
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject lateinit var machine: ClockStateMachine

    private val activity get() = composeRule.activity

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context.getString(id)

    @Before
    fun setUp() {
        ShadowAlarmManager.reset()
        hiltRule.inject()
    }

    // -- pumping & input -------------------------------------------------------

    private fun pump(millis: Long = 50) {
        shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS)
        composeRule.mainClock.advanceTimeBy(millis)
        composeRule.waitForIdle()
    }

    private fun settle(frames: Int = 8) {
        repeat(frames) { pump() }
    }

    private fun pumpUntil(timeoutMillis: Long = 10_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < deadline) {
            pump()
            Thread.sleep(5)
        }
        return condition()
    }

    private fun present(text: String, substring: Boolean = false): Boolean =
        composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun press(keyCode: Int) {
        composeRule.runOnUiThread { activity.dispatchKey(keyCode, 0) }
        settle()
    }

    private fun hold(keyCode: Int, repeats: Int = 3) {
        activity.dispatchHeldKey(keyCode, repeats) { pump() }
    }

    private fun pressBackDispatcher() {
        composeRule.activityRule.scenario.onActivity {
            it.onBackPressedDispatcher.onBackPressed()
        }
        settle()
    }

    private fun digit(d: Int): Int = KeyEvent.KEYCODE_0 + d

    private fun startTimerViaKeypad(vararg digits: Int) {
        press(KeyEvent.KEYCODE_CALL)
        assertTrue("TimerEntry opened", pumpUntil { present("0:00") })
        digits.forEach { press(digit(it)) }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("returned to Timers tab", pumpUntil { present(str(R.string.timer_new_row)) })
    }

    private fun openStopwatch() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(pumpUntil { present(str(R.string.alarm_new_row)) })
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(pumpUntil { present(str(R.string.stopwatch_start)) })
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
        composeRule.waitForIdle()
        startTimerViaKeypad(1, 0, 0) // 1:00 = 60_000ms
        assertTrue(pumpUntil { machine.timers.value.size == 1 })
        startTimerViaKeypad(3, 0, 0) // 3:00 = 180_000ms
        assertTrue(pumpUntil { machine.timers.value.size == 2 })

        val first = machine.timers.value[0]
        val second = machine.timers.value[1]
        assertTrue(
            "AlarmManager initially armed for earliest timer in elapsed realtime",
            pumpUntil { timerFire()?.triggerAtTime == first.endsAtElapsed },
        )

        // Digit 1 targets timer 1 (row 0 is unnumbered "New timer").
        press(digit(1))
        assertTrue("cancel dialog opened", pumpUntil { present(str(R.string.timer_cancel_title)) })
        composeRule.onNodeWithText(str(R.string.timer_cancel_confirm)).performClick()
        settle()

        assertTrue(
            "only timer 2 survives",
            pumpUntil { machine.timers.value.map { it.id } == listOf(second.id) },
        )
        assertTrue(
            "AlarmManager re-armed timer 2's elapsed-realtime end",
            pumpUntil { timerFire()?.triggerAtTime == second.endsAtElapsed },
        )
        assertEquals(1, machine.running.value?.timerCount)
    }

    @Test
    fun timerDigitTwoCancelsSecondTimerWhileFirstSurvives() {
        composeRule.waitForIdle()
        startTimerViaKeypad(2, 0, 0) // 2:00
        assertTrue(pumpUntil { machine.timers.value.size == 1 })
        startTimerViaKeypad(4, 0, 0) // 4:00
        assertTrue(pumpUntil { machine.timers.value.size == 2 })
        val firstId = machine.timers.value[0].id

        press(digit(2))
        assertTrue("cancel dialog opened for timer 2", pumpUntil { present(str(R.string.timer_cancel_title)) })
        composeRule.onNodeWithText(str(R.string.timer_cancel_confirm)).performClick()
        settle()

        assertTrue(
            "timer 1 survived and timer 2 was removed",
            pumpUntil { machine.timers.value.map { it.id } == listOf(firstId) },
        )
    }

    // -- held-key repeat guards on Timers & Stopwatch --------------------------

    @Test
    fun heldOkOnNewTimerRowPushesOnlyOneTimerEntry() {
        composeRule.waitForIdle()
        assertTrue(present(str(R.string.timer_new_row)))

        hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        assertTrue("TimerEntry opened", pumpUntil { present("0:00") })

        // One Back must return to Timers tab; a stacked second entry would stay on TimerEntry.
        pressBackDispatcher()
        assertTrue("one Back returned to Timers tab", pumpUntil { present(str(R.string.timer_new_row)) })
        assertFalse("TimerEntry is gone", present("0:00"))
    }

    @Test
    fun heldOkAndHeldDigitOnStopwatchActOnce() {
        openStopwatch()

        // Held OK on Start must start once (not start then immediately pause).
        hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        assertTrue("stopwatch is running after held Start", pumpUntil { machine.stopwatch.value.running })
        assertTrue(present(str(R.string.stopwatch_pause)))

        // Move to Lap and hold OK -> exactly one lap recorded.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        hold(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3)
        assertTrue("a lap was recorded", pumpUntil { machine.stopwatch.value.laps.size == 1 })
        assertEquals("held OK recorded exactly one lap", 1, machine.stopwatch.value.laps.size)

        // Reset via row 3, then hold digit 1 -> starts once and stays running.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("stopwatch reset", pumpUntil { machine.stopwatch.value == StopwatchState() })

        hold(digit(1), repeats = 3)
        assertTrue("held digit 1 started once and stayed running", pumpUntil { machine.stopwatch.value.running })
    }

    // -- multi-lap ordering & pause/resume/reset -------------------------------

    @Test
    fun stopwatchShowsNewestLapFirstPreservesLapsAcrossPauseResumeAndClearsOnReset() {
        openStopwatch()
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(pumpUntil { machine.stopwatch.value.running })

        press(KeyEvent.KEYCODE_DPAD_DOWN) // Lap
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Lap 1
        assertTrue(pumpUntil { machine.stopwatch.value.laps.size == 1 })
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Lap 2
        assertTrue(pumpUntil { machine.stopwatch.value.laps.size == 2 })

        assertTrue("Lap 1 rendered", pumpUntil { present("Lap 1 · ", substring = true) })
        assertTrue("Lap 2 rendered", pumpUntil { present("Lap 2 · ", substring = true) })
        val lap1Top = composeRule.onNodeWithText("Lap 1 · ", substring = true).getUnclippedBoundsInRoot().top
        val lap2Top = composeRule.onNodeWithText("Lap 2 · ", substring = true).getUnclippedBoundsInRoot().top
        assertTrue("newest lap (Lap 2) renders above Lap 1", lap2Top < lap1Top)

        // Pause -> laps stay visible; Resume -> continues with laps intact.
        press(KeyEvent.KEYCODE_DPAD_UP) // Pause
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(pumpUntil { !machine.stopwatch.value.running })
        assertEquals(2, machine.stopwatch.value.laps.size)
        assertTrue("laps remain visible while paused", present("Lap 2 · ", substring = true))

        press(KeyEvent.KEYCODE_DPAD_CENTER) // Resume
        assertTrue(pumpUntil { machine.stopwatch.value.running })
        assertEquals(2, machine.stopwatch.value.laps.size)

        // Reset -> clears both elapsed and laps.
        press(digit(3)) // Reset is control 3 while running
        assertTrue("Reset zeroed stopwatch", pumpUntil { machine.stopwatch.value == StopwatchState() })
        assertTrue("lap rows cleared", pumpUntil { !present("Lap 1 · ", substring = true) })
        assertFalse(present("Lap 2 · ", substring = true))
    }

    // -- simultaneous timer + stopwatch foreground notification ----------------

    @Test
    fun simultaneousTimerAndStopwatchDriveCombinedForegroundNotification() {
        composeRule.waitForIdle()
        val serviceIntent = Intent(context, ClockService::class.java)
        val service = Robolectric.buildService(ClockService::class.java, serviceIntent).create().get()

        // Start a 2:00 timer.
        startTimerViaKeypad(2, 0, 0)
        assertTrue(
            "running notification shows 1 timer running",
            pumpUntil {
                shadowOf(service).lastForegroundNotificationId == Notifications.ID_RUNNING &&
                    shadowOf(service).lastForegroundNotification?.extras?.getString(Notification.EXTRA_TEXT) ==
                    "1 timer running"
            },
        )

        // Also start the stopwatch.
        openStopwatch()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(pumpUntil { machine.stopwatch.value.running })

        assertTrue(
            "notification combines timer and stopwatch",
            pumpUntil {
                shadowOf(service).lastForegroundNotification?.extras?.getString(Notification.EXTRA_TEXT) ==
                    "1 timer + stopwatch running"
            },
        )
        assertNotNull(machine.running.value?.timerRemainingMs)
        assertNotNull(machine.running.value?.stopwatchElapsedMs)

        // Reset stopwatch -> notification reverts to timer only.
        press(digit(3))
        assertTrue(
            "notification reverts to timer only after stopwatch reset",
            pumpUntil {
                shadowOf(service).lastForegroundNotification?.extras?.getString(Notification.EXTRA_TEXT) ==
                    "1 timer running"
            },
        )

        // Restart stopwatch (control 1 = Start) and cancel timer -> notification switches to stopwatch only.
        press(digit(1))
        assertTrue(pumpUntil { machine.stopwatch.value.running })
        val timerId = machine.timers.value.single().id
        machine.cancelTimer(timerId)

        assertTrue(
            "notification switches to Stopwatch running",
            pumpUntil {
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
        composeRule.waitForIdle()
        assertTrue(present(str(R.string.timer_new_row)))

        composeRule.onNodeWithText(str(R.string.tab_alarms)).performClick()
        settle()
        assertTrue("Alarms tab shown", pumpUntil { present(str(R.string.alarm_new_row)) })

        composeRule.onNodeWithText(str(R.string.tab_stopwatch)).performClick()
        settle()
        assertTrue("Stopwatch tab shown", pumpUntil { present(str(R.string.stopwatch_start)) })

        composeRule.onNodeWithText(str(R.string.tab_timers)).performClick()
        settle()
        assertTrue("Timers tab shown", pumpUntil { present(str(R.string.timer_new_row)) })
    }
}
