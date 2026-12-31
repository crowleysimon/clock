package com.crowleysimon.clock.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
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
    fun `three hints map onto one single 3-zone row`() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(270.dp)) {
                    HintBar(
                        hints = listOf(
                            Hint("Call", "Set alarm"),
                            Hint("*", "More"),
                            Hint("#", "Search"),
                        ),
                    )
                }
            }
        }

        val first = composeRule.onNodeWithText("Set alarm").getUnclippedBoundsInRoot()
        val second = composeRule.onNodeWithText("More").getUnclippedBoundsInRoot()
        val third = composeRule.onNodeWithText("Search").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected single row, second.top=${second.top} vs first.top=${first.top}",
            kotlin.math.abs((second.top - first.top).value) < 2f,
        )
        assertTrue(
            "Expected single row, third.top=${third.top} vs first.top=${first.top}",
            kotlin.math.abs((third.top - first.top).value) < 2f,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `two hints stay side by side on one row even at narrow 200dp width`() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(200.dp)) {
                    HintBar(hints = listOf(Hint("OK", "Open"), Hint("Back", "Close")))
                }
            }
        }

        val open = composeRule.onNodeWithText("Open").getUnclippedBoundsInRoot()
        val close = composeRule.onNodeWithText("Close").getUnclippedBoundsInRoot()
        assertTrue("close.top ${close.top} vs open.top ${open.top}", kotlin.math.abs((close.top - open.top).value) < 2f)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a pathologically long hint label stays single-line inside the compact bar`() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(200.dp)) {
                    HintBar(hints = listOf(Hint("1", "Turn notifications on or off and then back on again to be sure")))
                }
            }
        }

        val label = composeRule
            .onNodeWithText(
                "Turn notifications on or off and then back on again to be sure",
                useUnmergedTree = true,
            )
            .getUnclippedBoundsInRoot()
        assertTrue("label grew to ${label.height}", label.height < 24.dp)
    }
}
