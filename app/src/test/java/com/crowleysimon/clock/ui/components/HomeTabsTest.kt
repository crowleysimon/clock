package com.crowleysimon.clock.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.crowleysimon.family.ui.components.HomeTabs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class HomeTabsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun threeLabelsRenderFullyAtTheBindingWidth() {
        val labels = listOf("Timers", "Alarms", "Stopwatch")
        composeRule.setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier
                        .width(200.dp)
                        .testTag("home-tabs-200dp"),
                ) {
                    HomeTabs(
                        labels = labels,
                        selectedIndex = 0,
                        onSelect = {},
                    )
                }
            }
        }

        val box = composeRule.onNodeWithTag("home-tabs-200dp").getUnclippedBoundsInRoot()
        assertEquals("the tabs must be rendered in a 200 dp box", 200.dp, box.width)
        labels.forEach { label ->
            assertTextFitsTheBox(
                box,
                composeRule.onNodeWithText(label, useUnmergedTree = true),
            )
        }
    }

    /**
     * Each label must sit on one line entirely inside its own layout bounds and
     * inside the 200 dp box: nothing wrapped, clipped or ellipsized.
     * [TextLayoutResult] is fetched through the node's semantics rather than
     * merely reading the node's (always-constrained) bounds, so an overflowing
     * line is actually visible to the assertions.
     */
    private fun assertTextFitsTheBox(box: DpRect, node: SemanticsNodeInteraction) {
        val layout = node.textLayoutResult()
        val what = layout.layoutInput.text.text

        assertEquals("$what wrapped to ${layout.lineCount} lines", 1, layout.lineCount)
        assertFalse("$what was ellipsized", layout.isLineEllipsized(0))
        assertFalse("$what was clipped after the first line", layout.didOverflowHeight)
        assertFalse(
            "$what overflowed its ${layout.size.width}px layout",
            layout.didOverflowWidth,
        )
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
