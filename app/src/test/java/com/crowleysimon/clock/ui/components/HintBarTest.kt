package com.crowleysimon.clock.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.crowleysimon.family.ui.components.Hint
import com.crowleysimon.family.ui.components.HintBar
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class HintBarTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a lone hint claims the full row width at the binding width`() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(200.dp)) {
                    HintBar(hints = listOf(Hint("Back", "Clear the search", onClick = {})))
                }
            }
        }

        val label = composeRule.onNodeWithText("Clear the search").getUnclippedBoundsInRoot()
        assertTrue("label wrapped to ${label.height}", label.height < 24.dp)
        val cell = composeRule.onNode(hasClickAction()).getUnclippedBoundsInRoot()
        assertTrue("cell was ${cell.width}", cell.width > 150.dp)
    }

    @Test
    fun `two hints stack one per row below the 240dp content width`() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(200.dp)) {
                    HintBar(hints = listOf(Hint("OK", "Open"), Hint("Back", "Close")))
                }
            }
        }

        val open = composeRule.onNodeWithText("Open").getUnclippedBoundsInRoot()
        val close = composeRule.onNodeWithText("Close").getUnclippedBoundsInRoot()
        assertTrue("close.top ${close.top} vs open.top ${open.top}", close.top - open.top > 2.dp)
    }

    @Test
    fun `two hints stay side by side at and above the threshold`() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(256.dp)) { // 256 - 2x8 padding = exactly 240 content dp
                    HintBar(hints = listOf(Hint("OK", "Open"), Hint("Back", "Close")))
                }
            }
        }

        val open = composeRule.onNodeWithText("Open").getUnclippedBoundsInRoot()
        val close = composeRule.onNodeWithText("Close").getUnclippedBoundsInRoot()
        assertTrue("close.top ${close.top} vs open.top ${open.top}", close.top - open.top < 2.dp)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `an odd trailing hint claims the full width of its own row`() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(300.dp)) {
                    HintBar(
                        hints = listOf(
                            Hint("OK", "Open"),
                            Hint("Call", "Notes"),
                            Hint("1", "Turn notifications on or off"),
                        ),
                    )
                }
            }
        }

        val label = composeRule.onNodeWithText("Turn notifications on or off").getUnclippedBoundsInRoot()
        assertTrue("label wrapped to ${label.height}", label.height < 24.dp)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a pathologically long hint label is capped at two lines`() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(200.dp)) {
                    HintBar(hints = listOf(Hint("1", "Turn notifications on or off and then back on again to be sure")))
                }
            }
        }

        val label = composeRule
            .onNodeWithText("Turn notifications on or off and then back on again to be sure")
            .getUnclippedBoundsInRoot()
        // Two label lines are ~32 dp; three or more is 48 dp and up.
        assertTrue("label grew to ${label.height}", label.height < 40.dp)
    }
}
