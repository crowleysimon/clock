package com.crowleysimon.clock.testing.robots.timerscreens

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/** Stopwatch controls, lap ordering, and narrow-screen rendering contracts. */
class StopwatchScreenRobot : ScreenTestHarness() {
    private var targetWidthBox: DpRect? = null

    fun press(keys: List<Key>) {
        keys.forEach { key ->
            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
    }

    fun press(key: Key) = press(listOf(key))

    fun awaitElapsedReadout() {
        composeRule.waitUntilAtLeastOneExists(hasTestTag("stopwatch-elapsed"), timeoutMillis = 5_000)
    }

    fun assertElapsed(expected: String) {
        composeRule.onNodeWithTag("stopwatch-elapsed").assert(hasText(expected))
    }

    fun assertNewestLapAbove(newestLap: String, oldestLap: String) {
        val newest = composeRule.onNodeWithText(newestLap)
        val oldest = composeRule.onNodeWithText(oldestLap)
        newest.assertIsDisplayed()
        val newestTop = newest.getBoundsInRoot().top
        val oldestTop = oldest.getBoundsInRoot().top
        assertTrue(
            "the newest lap must render above the older one (newest=$newestTop, oldest=$oldestTop)",
            newestTop < oldestTop,
        )
    }

    fun assertFollowingBarPinnedToBottom() {
        composeRule.onNodeWithTag("bar").assertIsDisplayed()
        val gap = composeRule.onRoot().getBoundsInRoot().bottom -
            composeRule.onNodeWithTag("bar").getBoundsInRoot().bottom
        assertTrue("the bar must pin to the root bottom (gap=$gap)", gap < 8.dp)
    }

    fun assertReadoutFitsInside200DpTargetWidth() {
        val box = composeRule.onNodeWithTag("stopwatch-200dp").getUnclippedBoundsInRoot()
        targetWidthBox = box
        assertEquals("the tab must be rendered in a 200 dp box", 200.dp, box.width)
        assertTextFitsTheBox(
            box,
            composeRule.onNodeWithTag("stopwatch-elapsed", useUnmergedTree = true),
        )
    }

    fun assertLapRowFitsInside200DpTargetWidth(lapText: String) {
        val box = checkNotNull(targetWidthBox) { "Assert the readout's target width first" }
        assertTextFitsTheBox(box, composeRule.onNodeWithText(lapText, useUnmergedTree = true))
    }

    private fun assertTextFitsTheBox(box: DpRect, node: SemanticsNodeInteraction) {
        val layout = node.textLayoutResult()
        val what = layout.layoutInput.text.text

        assertEquals("$what wrapped to ${layout.lineCount} lines", 1, layout.lineCount)
        assertFalse("$what was ellipsized", layout.isLineEllipsized(0))
        assertFalse("$what was clipped after the first line", layout.didOverflowHeight)
        val lineRight = layout.getLineRight(0)
        assertTrue(
            "$what draws to x=$lineRight beyond its ${layout.size.width}px layout",
            lineRight <= layout.size.width + 1f,
        )

        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue("$what starts left of the box: $bounds vs $box", bounds.left >= box.left - 0.5.dp)
        assertTrue("$what ends right of the box: $bounds vs $box", bounds.right <= box.right + 0.5.dp)
    }

    private fun SemanticsNodeInteraction.textLayoutResult(): TextLayoutResult {
        val action = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        checkNotNull(action) { "the node has no text layout semantics" }
        val results = mutableListOf<TextLayoutResult>()
        action.invoke(results)
        return results.single()
    }
}
