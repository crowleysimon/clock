package com.crowleysimon.clock.testing.robots.commonscreens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.crowleysimon.clock.testing.robots.ScreenRobot
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.family.ui.components.Hint
import com.crowleysimon.family.ui.components.HintBar
import org.junit.Assert.assertTrue

/** Measures the hint bar's own responsive layout, including its clickable cells. */
class HintBarRobot(
    driver: ScreenTestHarness,
) : ScreenRobot<ScreenTestHarness>(driver) {
    fun render(widthDp: Int, hints: List<Hint>) {
        driver.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(widthDp.dp)) {
                    HintBar(hints = hints)
                }
            }
        }
    }

    fun assertLoneHintClaimsTheFullRow(labelText: String) {
        val label = driver.withCompose { onNodeWithText(labelText).getUnclippedBoundsInRoot() }
        assertTrue("label wrapped to ${label.height}", label.height < 24.dp)
        val cell = driver.withCompose { onNode(hasClickAction()).getUnclippedBoundsInRoot() }
        assertTrue("cell was ${cell.width}", cell.width > 150.dp)
    }

    fun assertHintsStack(first: String, second: String) = driver.withCompose {
        val open = onNodeWithText(first).getUnclippedBoundsInRoot()
        val close = onNodeWithText(second).getUnclippedBoundsInRoot()
        assertTrue("close.top ${close.top} vs open.top ${open.top}", close.top - open.top > 2.dp)
    }

    fun assertHintsStaySideBySide(first: String, second: String) = driver.withCompose {
        val open = onNodeWithText(first).getUnclippedBoundsInRoot()
        val close = onNodeWithText(second).getUnclippedBoundsInRoot()
        assertTrue("close.top ${close.top} vs open.top ${open.top}", close.top - open.top < 2.dp)
    }

    fun assertHintDoesNotWrap(labelText: String) {
        val label = driver.withCompose { onNodeWithText(labelText).getUnclippedBoundsInRoot() }
        assertTrue("label wrapped to ${label.height}", label.height < 24.dp)
    }

    fun assertLongHintIsCappedAtTwoLines(labelText: String) {
        val label = driver.withCompose { onNodeWithText(labelText).getUnclippedBoundsInRoot() }
        // Two label lines are ~32 dp; three or more is 48 dp and up.
        assertTrue("label grew to ${label.height}", label.height < 40.dp)
    }
}
