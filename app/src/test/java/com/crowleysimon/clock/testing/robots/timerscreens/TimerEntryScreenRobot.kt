package com.crowleysimon.clock.testing.robots.timerscreens

import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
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

/** D-pad entry, state restoration, and geometry contracts for the microwave timer face. */
class TimerEntryScreenRobot : ScreenTestHarness() {
    private var restoration: StateRestorationTester? = null

    fun press(keys: List<Key>) {
        keys.forEach { key ->
            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
    }

    fun press(key: Key) = press(listOf(key))

    fun setRestorableContent(content: @Composable () -> Unit) {
        val tester = StateRestorationTester(composeRule)
        restoration = tester
        tester.setContent(content)
        composeRule.waitForIdle()
    }

    fun restoreInstanceState() {
        checkNotNull(restoration) { "Restorable content has not been set" }
            .emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
    }

    fun assertEntryHasKeypadFocus() {
        composeRule.onNode(isFocusable() and isFocused()).assertIsFocused()
    }

    /** Each unit label stays centred beneath its own group in the displayed face. */
    fun assertLabelsCentredUnder(display: String, groups: List<Pair<IntRange, String>>) {
        val digits = composeRule.onNodeWithText(display)
        val layout = digits.textLayoutResult()
        val bounds = digits.getUnclippedBoundsInRoot()
        val density = composeRule.density
        groups.forEach { (digitRange, unit) ->
            val left = layout.getHorizontalPosition(digitRange.first, usePrimaryDirection = true)
            val right = layout.getHorizontalPosition(digitRange.last + 1, usePrimaryDirection = true)
            val expected = bounds.left + with(density) { ((left + right) / 2f).toDp() }
            val label = composeRule.onNodeWithText(unit).getUnclippedBoundsInRoot()
            val actual = (label.left + label.right) / 2f
            assertEquals(
                "'$unit' must sit centred under its own digits",
                expected.value,
                actual.value,
                1f,
            )
        }
    }

    /** The widest legal face remains one unclipped line inside the 200 dp entry box. */
    fun assertSixDigitFaceFitsInside200DpEntry() {
        val box = composeRule.onNodeWithTag("timer-entry-200dp").getUnclippedBoundsInRoot()
        assertEquals("the entry must be rendered in a 200 dp box", 200.dp, box.width)
        assertTextFitsTheBox(
            box,
            composeRule.onNodeWithText("99:59:59", useUnmergedTree = true),
        )
    }

    private fun assertTextFitsTheBox(box: DpRect, node: SemanticsNodeInteraction) {
        val layout = node.textLayoutResult()
        val what = layout.layoutInput.text.text

        assertEquals("$what wrapped to ${layout.lineCount} lines", 1, layout.lineCount)
        assertFalse("$what was ellipsized", layout.isLineEllipsized(0))
        assertFalse("$what was clipped after the first line", layout.didOverflowHeight)
        // End alignment pins lineRight to the layout width, so check the left edge too.
        val lineLeft = layout.getLineLeft(0)
        assertTrue("$what draws from x=$lineLeft left of its layout", lineLeft >= -1f)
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
