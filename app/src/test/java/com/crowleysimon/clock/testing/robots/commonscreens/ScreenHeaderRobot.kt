package com.crowleysimon.clock.testing.robots.commonscreens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.crowleysimon.clock.testing.robots.ScreenRobot
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.family.ui.components.ScreenHeader
import org.junit.Assert.assertTrue

/** Owns screen-header rendering and the binding-width text measurements. */
class ScreenHeaderRobot(
    driver: ScreenTestHarness,
) : ScreenRobot<ScreenTestHarness>(driver) {
    fun render(widthDp: Int, title: String, subtitle: String? = null) {
        driver.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(widthDp.dp)) {
                    if (subtitle == null) {
                        ScreenHeader(title = title)
                    } else {
                        ScreenHeader(title = title, subtitle = subtitle)
                    }
                }
            }
        }
    }

    fun assertTitleStaysOnOneLine(titleText: String) {
        val title = driver.withCompose { onNode(hasText(titleText)).getUnclippedBoundsInRoot() }
        assertTrue("title wrapped to ${title.height}", title.height < 40.dp)
    }

    fun assertSubtitleStaysOnOneLine(subtitleText: String) {
        val subtitle = driver.withCompose {
            onNode(hasText(subtitleText, substring = true)).getUnclippedBoundsInRoot()
        }
        assertTrue("subtitle wrapped to ${subtitle.height}", subtitle.height < 24.dp)
    }

    fun assertSubtitleUsesTheRestOfTheRow(subtitleText: String) {
        val subtitle = driver.withCompose {
            onNode(hasText(subtitleText, substring = true)).getUnclippedBoundsInRoot()
        }
        // 360 dp row, 12 dp side padding = 336 dp content; half of it is 168 dp.
        assertTrue("subtitle stayed capped at ${subtitle.width}", subtitle.width > 200.dp)
    }
}
