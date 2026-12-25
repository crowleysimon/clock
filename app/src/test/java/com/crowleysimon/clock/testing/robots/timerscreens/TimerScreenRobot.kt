package com.crowleysimon.clock.testing.robots.timerscreens

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import org.junit.Assert.assertTrue

/** Timer-tab navigation, cancel-dialog, and weighted-slot interactions. */
class TimerScreenRobot : ScreenTestHarness() {
    fun press(keys: List<Key>) {
        keys.forEach { key ->
            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
    }

    fun press(key: Key) = press(listOf(key))

    /** ScreenHeader titles share the tab's text, so the tab is selected by state. */
    fun assertTabSelected(title: String) {
        composeRule.onNode(hasText(title) and isSelected()).assertExists()
    }

    fun dismissCancelDialog(cancelLabel: String) {
        composeRule.onNode(
            hasText(cancelLabel) and hasAnyAncestor(isDialog()),
        ).performClick()
    }

    fun assertFollowingBarPinnedToBottom() {
        composeRule.onNodeWithTag("bar").assertIsDisplayed()
        val gap = composeRule.onRoot().getBoundsInRoot().bottom -
            composeRule.onNodeWithTag("bar").getBoundsInRoot().bottom
        assertTrue("the bar must pin to the root bottom (gap=$gap)", gap < 8.dp)
    }
}
