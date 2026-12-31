package com.crowleysimon.clock.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.crowleysimon.clock.R
import org.junit.Assert.assertTrue

/** Layer-4 robot for Home tabs, the Timers list, and cancel-timer dialogs. */
class HomeRobot(
    private val app: ClockAppRobot,
) {
    fun isOnTimersTab(): Boolean =
        textPresent(app.string(R.string.home_empty)) || hasTimerRow()

    fun awaitTimersTab(): Boolean =
        app.pumpUntil { isOnTimersTab() }

    fun isOnAlarmsTab(): Boolean =
        textPresent(app.string(R.string.alarms_empty)) ||
            textPresent(":", substring = true)

    fun awaitAlarmsTab(): Boolean =
        app.pumpUntil { isOnAlarmsTab() }

    fun isOnStopwatchTab(): Boolean =
        textPresent(app.string(R.string.stopwatch_start))

    fun awaitStopwatchTab(): Boolean =
        app.pumpUntil { isOnStopwatchTab() }

    fun isAlarmsTabHeaderShown(): Boolean =
        textPresent(app.string(R.string.tab_alarms))

    fun awaitAlarmsTabHeader(): Boolean =
        app.pumpUntil { isAlarmsTabHeaderShown() }

    fun isSettingsHintShown(): Boolean =
        textPresent(app.string(R.string.hint_settings))

    fun awaitSettingsHint(): Boolean =
        app.pumpUntil { isSettingsHintShown() }

    fun isAppNameShown(): Boolean =
        textPresent(app.string(R.string.app_name))

    fun tapTimersTab() {
        app.composeRule.onNodeWithText(app.string(R.string.tab_timers)).performClick()
        app.settle()
    }

    fun tapAlarmsTab() {
        app.composeRule.onNodeWithText(app.string(R.string.tab_alarms)).performClick()
        app.settle()
    }

    fun tapStopwatchTab() {
        app.composeRule.onNodeWithText(app.string(R.string.tab_stopwatch)).performClick()
        app.settle()
    }

    fun openTimersFromAlarms() {
        app.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("on Timers tab", awaitTimersTab())
    }

    fun openAlarmsTab() {
        app.waitForIdle()
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("on Alarms tab", awaitAlarmsTab())
    }

    fun tapNewTimerRow() {
        app.composeRule.onNodeWithText(app.string(R.string.hint_new_timer)).performClick()
        app.settle()
    }

    fun hasTimerRow(): Boolean =
        textPresent("Timer · ", substring = true)

    fun awaitTimerRow(): Boolean =
        app.pumpUntil { hasTimerRow() }

    fun awaitNoTimerRow(): Boolean =
        app.pumpUntil { !hasTimerRow() }

    fun timerRowCount(): Int =
        app.composeRule.onAllNodesWithText("Timer · ", substring = true).fetchSemanticsNodes().size

    fun timerRowText(): String? =
        app.composeRule.onAllNodesWithText("Timer · ", substring = true)
            .fetchSemanticsNodes()
            .firstOrNull()
            ?.config
            ?.getOrNull(SemanticsProperties.Text)
            ?.joinToString(separator = "") { it.text }

    fun tapFirstTimerRow() {
        app.composeRule.onNodeWithText("Timer · ", substring = true).performClick()
        app.settle()
    }

    fun isCancelTimerDialogShown(): Boolean =
        textPresent(app.string(R.string.timer_cancel_title))

    fun awaitCancelTimerDialog(): Boolean =
        app.pumpUntil { isCancelTimerDialogShown() }

    fun awaitCancelTimerDialogClosed(): Boolean =
        app.pumpUntil { !isCancelTimerDialogShown() }

    fun confirmCancelTimer() {
        app.composeRule.onNodeWithText(app.string(R.string.timer_cancel_confirm)).performClick()
        app.settle()
    }

    fun dismissCancelTimer() {
        app.composeRule.onNode(
            hasText(app.string(R.string.common_cancel)) and hasAnyAncestor(isDialog()),
        ).performClick()
        app.settle()
    }

    fun assertSelectedTab(label: String) {
        val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        app.composeRule.onNode(isTab and hasText(label) and isSelected()).assertExists()
    }

    fun assertExactlyOneSelectedTab() {
        val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        app.composeRule.onAllNodes(isTab and isSelected()).assertCountEquals(1)
    }

    private fun textPresent(text: String, substring: Boolean = false): Boolean =
        app.composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
}
