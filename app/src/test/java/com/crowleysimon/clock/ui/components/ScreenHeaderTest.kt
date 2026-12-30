package com.crowleysimon.clock.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.crowleysimon.family.ui.components.ScreenHeader
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenHeaderTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aLongTitleAndSubtitleEachStayOnOneLineAtTheBindingWidth() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(200.dp)) {
                    ScreenHeader(
                        title = "Hacker News: Front Page",
                        subtitle = "https://example.com/feeds/a-very-long-feed-url-that-would-wrap-onto-multiple-lines",
                    )
                }
            }
        }

        val title = composeRule.onNode(hasText("Hacker News: Front Page")).getUnclippedBoundsInRoot()
        assertTrue("title wrapped to ${title.height}", title.height < 40.dp)
        val subtitle = composeRule
            .onNode(hasText("https://example.com/feeds/a-very-long-feed-url-that-would-wrap-onto-multiple-lines", substring = true))
            .getUnclippedBoundsInRoot()
        assertTrue("subtitle wrapped to ${subtitle.height}", subtitle.height < 24.dp)
    }

    @Test
    fun aTitleOnlyHeaderStaysOnOneLineAtTheBindingWidth() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(200.dp)) { ScreenHeader(title = "Hacker News: Front Page") }
            }
        }

        val title = composeRule.onNode(hasText("Hacker News: Front Page")).getUnclippedBoundsInRoot()
        assertTrue("title wrapped to ${title.height}", title.height < 40.dp)
    }

    @Test
    fun aShortTitleLetsTheSubtitleUseTheRestOfTheRow() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    ScreenHeader(
                        title = "Actions",
                        subtitle = "https://example.com/feeds/a-very-long-feed-url-that-would-wrap-onto-multiple-lines",
                    )
                }
            }
        }

        val subtitle = composeRule
            .onNode(hasText("https://example.com/feeds/a-very-long-feed-url-that-would-wrap-onto-multiple-lines", substring = true))
            .getUnclippedBoundsInRoot()
        // 360 dp row, 12 dp side padding = 336 dp content; half of it is 168 dp.
        assertTrue("subtitle stayed capped at ${subtitle.width}", subtitle.width > 200.dp)
    }
}
