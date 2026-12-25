package com.crowleysimon.clock.testing.robots

import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.DpRect
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.crowleysimon.clock.testing.dispatchKey
import com.crowleysimon.clock.testing.dispatchHeldKey
import com.crowleysimon.clock.MainActivity
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/** A small owner for Compose mechanics; screen/domain timing remains explicit in robots. */
open class ComposeRobot<R : ComposeTestRule>(
    protected val composeRule: R,
) : TestRule {
    final override fun apply(base: Statement, description: Description): Statement = composeRule.apply(base, description)

    fun setContent(content: @Composable () -> Unit) {
        check(composeRule is ComposeContentTestRule) { "Content requires a content-capable rule" }
        composeRule.setContent(content)
    }

    fun waitForIdle() = composeRule.waitForIdle()

    /** For exact semantics-tree operations in domain helpers, never in test classes. */
    fun <T> withCompose(action: R.() -> T): T = composeRule.action()
    fun <T> runOnIdle(action: () -> T): T = composeRule.runOnIdle(action)
    fun <T> runOnUiThread(action: () -> T): T = composeRule.runOnUiThread(action)
    fun waitUntil(timeoutMillis: Long = 5_000, condition: () -> Boolean) =
        composeRule.waitUntil(timeoutMillis, condition)
    fun awaitAnyText(text: String, substring: Boolean = false, timeoutMillis: Long = 5_000) =
        composeRule.waitUntilAtLeastOneExists(hasText(text, substring = substring), timeoutMillis)
    fun awaitExactText(text: String, substring: Boolean = false, timeoutMillis: Long = 5_000) =
        composeRule.waitUntilExactlyOneExists(hasText(text, substring = substring), timeoutMillis)
    fun textExists(text: String, substring: Boolean = false): Boolean =
        composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    fun textCount(text: String, substring: Boolean = false): Int =
        composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().size
    fun assertTextDisplayed(text: String, substring: Boolean = false) {
        composeRule.onNodeWithText(text, substring = substring).assertIsDisplayed()
    }
    fun assertTextExists(text: String, substring: Boolean = false) {
        composeRule.onNodeWithText(text, substring = substring).assertExists()
    }
    fun assertTextAbsent(text: String, substring: Boolean = false) {
        composeRule.onNodeWithText(text, substring = substring).assertDoesNotExist()
    }
    fun assertSelectedTextDisplayed(text: String) {
        composeRule.onNode(hasText(text) and isSelected()).assertIsDisplayed()
    }
    fun assertTextNotSelected(text: String) { composeRule.onNodeWithText(text).assertIsNotSelected() }
    fun assertTagDisplayed(tag: String) { composeRule.onNodeWithTag(tag).assertIsDisplayed() }
    fun assertTagExists(tag: String) { composeRule.onNodeWithTag(tag).assertExists() }
    fun assertTagAbsent(tag: String) { composeRule.onNodeWithTag(tag).assertDoesNotExist() }
    fun assertTagFocused(tag: String) { composeRule.onNodeWithTag(tag).assertIsFocused() }
    fun assertTagNotFocused(tag: String) { composeRule.onNodeWithTag(tag).assertIsNotFocused() }
    fun tagCount(tag: String): Int = composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().size
    fun clickText(text: String, substring: Boolean = false) {
        composeRule.onNodeWithText(text, substring = substring).performClick()
    }
    fun clickTag(tag: String) { composeRule.onNodeWithTag(tag).performClick() }
    fun focusTag(tag: String) { composeRule.onNodeWithTag(tag).requestFocus() }
    fun pressKey(key: Key, tag: String? = null) {
        val node = if (tag == null) composeRule.onRoot() else composeRule.onNodeWithTag(tag)
        node.performKeyInput { pressKey(key) }
    }
    fun boundsOfText(text: String): DpRect = composeRule.onNodeWithText(text).getUnclippedBoundsInRoot()
    fun boundsOfTag(tag: String): DpRect = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
    fun rootBounds(): DpRect = composeRule.onRoot().getUnclippedBoundsInRoot()
    fun selectedTextBounds(text: String): DpRect =
        composeRule.onNode(hasText(text) and isSelected()).getUnclippedBoundsInRoot()
    fun advanceTimeBy(milliseconds: Long) { composeRule.mainClock.advanceTimeBy(milliseconds) }
    fun advanceTimeByFrame() { composeRule.mainClock.advanceTimeByFrame() }

    fun captureRootImage() = composeRule.onRoot().captureToImage()
}

/** The original isolated v2 composition owner. */
open class ScreenTestHarness : ComposeRobot<ComposeContentTestRule>(createComposeRule())

/** Dialog tests keep the legacy host explicitly required by their native focus contract. */
@Suppress("DEPRECATION")
open class LegacyDialogHarness : ComposeRobot<ComposeContentTestRule>(
    androidx.compose.ui.test.junit4.createComposeRule(),
)

/** Binds the real MainActivity, without launching a second host for a screen robot. */
class ClockAppRobot : ComposeRobot<
    androidx.compose.ui.test.junit4.AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>
>(createAndroidComposeRule<MainActivity>()) {
    val activity: MainActivity get() = composeRule.activity

    fun recreateActivity() = composeRule.activityRule.scenario.recreate()

    fun onActivity(action: (MainActivity) -> Unit) {
        composeRule.activityRule.scenario.onActivity(action)
    }

    fun dispatchHardware(keyCode: Int, repeatCount: Int = 0): Boolean =
        activity.dispatchKey(keyCode, repeatCount)

    fun dispatchHeld(keyCode: Int, repeats: Int, betweenEvents: () -> Unit) {
        activity.dispatchHeldKey(keyCode, repeats, betweenEvents)
    }

    fun back() {
        runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
    }
}

/** Screen operations inherit the exact timing supplied by their own concrete owner. */
abstract class ScreenRobot<I : ComposeRobot<*>>(protected val driver: I) {
    fun waitForIdle() = driver.waitForIdle()
    fun <T> runOnIdle(action: () -> T): T = driver.runOnIdle(action)
    fun <T> runOnUiThread(action: () -> T): T = driver.runOnUiThread(action)
    fun waitUntil(timeoutMillis: Long = 5_000, condition: () -> Boolean) = driver.waitUntil(timeoutMillis, condition)
    fun awaitAnyText(text: String, substring: Boolean = false, timeoutMillis: Long = 5_000) =
        driver.awaitAnyText(text, substring, timeoutMillis)
    fun awaitExactText(text: String, substring: Boolean = false, timeoutMillis: Long = 5_000) =
        driver.awaitExactText(text, substring, timeoutMillis)
    fun textExists(text: String, substring: Boolean = false) = driver.textExists(text, substring)
    fun textCount(text: String, substring: Boolean = false) = driver.textCount(text, substring)
    fun assertTextDisplayed(text: String, substring: Boolean = false) = driver.assertTextDisplayed(text, substring)
    fun assertTextExists(text: String, substring: Boolean = false) = driver.assertTextExists(text, substring)
    fun assertTextAbsent(text: String, substring: Boolean = false) = driver.assertTextAbsent(text, substring)
    fun assertSelectedTextDisplayed(text: String) = driver.assertSelectedTextDisplayed(text)
    fun assertTextNotSelected(text: String) = driver.assertTextNotSelected(text)
    fun assertTagDisplayed(tag: String) = driver.assertTagDisplayed(tag)
    fun assertTagExists(tag: String) = driver.assertTagExists(tag)
    fun assertTagAbsent(tag: String) = driver.assertTagAbsent(tag)
    fun assertTagFocused(tag: String) = driver.assertTagFocused(tag)
    fun assertTagNotFocused(tag: String) = driver.assertTagNotFocused(tag)
    fun tagCount(tag: String) = driver.tagCount(tag)
    fun clickText(text: String, substring: Boolean = false) = driver.clickText(text, substring)
    fun clickTag(tag: String) = driver.clickTag(tag)
    fun focusTag(tag: String) = driver.focusTag(tag)
    fun pressKey(key: Key, tag: String? = null) = driver.pressKey(key, tag)
    fun boundsOfText(text: String) = driver.boundsOfText(text)
    fun boundsOfTag(tag: String) = driver.boundsOfTag(tag)
    fun rootBounds() = driver.rootBounds()
    fun selectedTextBounds(text: String) = driver.selectedTextBounds(text)
    fun advanceTimeBy(milliseconds: Long) = driver.advanceTimeBy(milliseconds)
    fun advanceTimeByFrame() = driver.advanceTimeByFrame()
}
