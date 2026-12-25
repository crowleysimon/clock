package com.crowleysimon.clock.testing.robots.timeractivity

import android.view.KeyEvent
import com.crowleysimon.clock.R
import org.junit.Assert.assertTrue

/** Timer, stopwatch and settings entry operations over the real activity. */

fun TimerActivityRobot.openStopwatch() {
    waitForIdle()
    press(KeyEvent.KEYCODE_DPAD_RIGHT)
    press(KeyEvent.KEYCODE_DPAD_RIGHT)
    assertTrue("on the stopwatch tab", pumpUntil { present(string(R.string.stopwatch_start)) })
}

/** Multi-timer flows also verified the intermediate Alarms tab on this route. */
fun TimerActivityRobot.openStopwatchCheckingAlarms() {
    waitForIdle()
    press(KeyEvent.KEYCODE_DPAD_RIGHT)
    assertTrue(pumpUntil { present(string(R.string.alarm_new_row)) })
    press(KeyEvent.KEYCODE_DPAD_RIGHT)
    assertTrue(pumpUntil { present(string(R.string.stopwatch_start)) })
}

fun TimerActivityRobot.openSettings() {
    waitForIdle()
    press(KeyEvent.KEYCODE_STAR)
    // Identify the pushed screen by its first row; the Timers hint also names Settings.
    assertTrue("`*` opened Settings", pumpUntil { present("Snooze length", substring = true) })
}

fun TimerActivityRobot.openLicences() {
    openSettings()
    repeat(6) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
    press(KeyEvent.KEYCODE_DPAD_CENTER)
    assertTrue("Licences is up", pumpUntil { present(string(R.string.licences_title)) })
}

fun TimerActivityRobot.startTimerViaKeypad(vararg digits: Int) {
    press(KeyEvent.KEYCODE_CALL)
    assertTrue("TimerEntry opened", pumpUntil { present("0:00") })
    digits.forEach { press(digit(it)) }
    press(KeyEvent.KEYCODE_DPAD_CENTER)
    assertTrue("returned to Timers tab", pumpUntil { present(string(R.string.timer_new_row)) })
}
