package com.crowleysimon.clock.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.test.onAllNodesWithText
import com.crowleysimon.clock.R
import org.junit.Assert.assertTrue

/** Layer-4 robot for the timer duration entry screen. */
class TimerEntryRobot(
    private val app: ClockAppRobot,
) {
    fun openViaCall() {
        app.press(KeyEvent.KEYCODE_CALL)
        assertTrue("TimerEntry opened", awaitEmpty())
    }

    fun openViaNewRow() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("TimerEntry opened", awaitEmpty())
    }

    fun typeDigits(vararg digits: Int) {
        digits.forEach { app.press(app.digitKey(it)) }
    }

    fun eraseDigit() {
        app.press(KeyEvent.KEYCODE_BACK)
    }

    fun clear() {
        var guard = 0
        while (!isEmpty() && guard++ < 10) {
            eraseDigit()
        }
    }

    fun confirm() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun startTimer(vararg digits: Int) {
        openViaCall()
        typeDigits(*digits)
        confirm()
        assertTrue(
            "returned to Timers tab",
            app.pumpUntil { textPresent(app.string(R.string.timer_new_row)) },
        )
    }

    fun isOpen(): Boolean =
        textPresent(app.string(R.string.timer_unit_seconds))

    fun awaitOpen(): Boolean =
        app.pumpUntil { isOpen() }

    fun isEmpty(): Boolean =
        textPresent("0:00")

    fun awaitEmpty(): Boolean =
        app.pumpUntil { isEmpty() }

    fun showsDuration(formatted: String): Boolean =
        textPresent(formatted)

    fun awaitDuration(formatted: String): Boolean =
        app.pumpUntil { showsDuration(formatted) }

    private fun textPresent(text: String, substring: Boolean = false): Boolean =
        app.composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
}
