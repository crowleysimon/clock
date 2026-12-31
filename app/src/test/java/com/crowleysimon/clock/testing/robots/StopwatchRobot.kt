package com.crowleysimon.clock.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.crowleysimon.clock.R
import org.junit.Assert.assertTrue

/** Layer-4 robot for the Stopwatch tab. */
class StopwatchRobot(
    private val app: ClockAppRobot,
) {
    fun open(checkAlarmsTab: Boolean = false) {
        app.waitForIdle()
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        if (checkAlarmsTab) {
            assertTrue(
                "passed Alarms tab",
                app.pumpUntil {
                    textPresent(app.string(R.string.alarms_empty)) ||
                        textPresent(app.string(R.string.hint_new_alarm))
                },
            )
        }
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("on the stopwatch tab", awaitStartShown())
    }

    fun tapStart() {
        app.composeRule.onNodeWithText(app.string(R.string.stopwatch_start)).performClick()
        app.settle()
    }

    fun activateControl(index: Int) {
        app.press(app.digitKey(index))
    }

    fun isStartShown(): Boolean =
        textPresent(app.string(R.string.stopwatch_start))

    fun awaitStartShown(): Boolean =
        app.pumpUntil { isStartShown() }

    fun isPauseShown(): Boolean =
        textPresent(app.string(R.string.stopwatch_pause))

    fun awaitPauseShown(): Boolean =
        app.pumpUntil { isPauseShown() }

    fun isResumeShown(): Boolean =
        textPresent(app.string(R.string.stopwatch_resume))

    fun isLapShown(): Boolean =
        textPresent(app.string(R.string.stopwatch_lap))

    fun hasLap(lapNumber: Int): Boolean =
        textPresent("Lap $lapNumber · ", substring = true)

    fun awaitLap(lapNumber: Int): Boolean =
        app.pumpUntil { hasLap(lapNumber) }

    fun awaitNoLap(lapNumber: Int): Boolean =
        app.pumpUntil { !hasLap(lapNumber) }

    fun readout(): String? =
        app.composeRule.onAllNodesWithTag("stopwatch-elapsed")
            .fetchSemanticsNodes()
            .firstOrNull()
            ?.config
            ?.getOrNull(SemanticsProperties.Text)
            ?.joinToString(separator = "") { it.text }

    fun assertLapRenderedAbove(newerLap: Int, olderLap: Int) {
        val newerTop = app.composeRule.onNodeWithText("Lap $newerLap · ", substring = true)
            .getUnclippedBoundsInRoot().top
        val olderTop = app.composeRule.onNodeWithText("Lap $olderLap · ", substring = true)
            .getUnclippedBoundsInRoot().top
        assertTrue("newest lap (Lap $newerLap) renders above Lap $olderLap", newerTop < olderTop)
    }

    private fun textPresent(text: String, substring: Boolean = false): Boolean =
        app.composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
}
