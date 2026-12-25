package com.crowleysimon.clock.testing.robots.commonscreens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.crowleysimon.clock.testing.robots.ScreenRobot
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.family.ui.components.HomeTabs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/** Verifies tab labels against both their text layout and their bounds in the tab strip. */
class HomeTabsRobot(
    driver: ScreenTestHarness,
) : ScreenRobot<ScreenTestHarness>(driver) {
    fun renderAtBindingWidth(labels: List<String>) {
        driver.setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier
                        .width(200.dp)
                        .testTag(BINDING_BOX_TAG),
                ) {
                    HomeTabs(
                        labels = labels,
                        selectedIndex = 0,
                        onSelect = {},
                    )
                }
            }
        }
    }

    fun assertLabelsFitTheBindingWidth(labels: List<String>) = driver.withCompose {
        val box = onNodeWithTag(BINDING_BOX_TAG).getUnclippedBoundsInRoot()
        assertEquals("the tabs must be rendered in a 200 dp box", 200.dp, box.width)
        labels.forEach { label ->
            assertTextFitsTheBox(
                box,
                onNodeWithText(label, useUnmergedTree = true),
            )
        }
    }

    /**
     * Text-layout semantics expose wrapping and overflow that the node's
     * always-constrained outer bounds cannot reveal on their own.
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

    private companion object {
        const val BINDING_BOX_TAG = "home-tabs-200dp"
    }
}
