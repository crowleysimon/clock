package com.crowleysimon.clock.ui.components

import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.testing.robots.commonscreens.ScreenHeaderRobot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenHeaderTest {
    @get:Rule
    val harness = ScreenTestHarness()
    private val header = ScreenHeaderRobot(harness)

    @Test
    fun aLongTitleAndSubtitleEachStayOnOneLineAtTheBindingWidth() {
        val title = "Hacker News: Front Page"
        val subtitle = LONG_SUBTITLE
        header.render(widthDp = 200, title = title, subtitle = subtitle)

        header.assertTitleStaysOnOneLine(title)
        header.assertSubtitleStaysOnOneLine(subtitle)
    }

    @Test
    fun aTitleOnlyHeaderStaysOnOneLineAtTheBindingWidth() {
        val title = "Hacker News: Front Page"
        header.render(widthDp = 200, title = title)

        header.assertTitleStaysOnOneLine(title)
    }

    @Test
    fun aShortTitleLetsTheSubtitleUseTheRestOfTheRow() {
        header.render(widthDp = 360, title = "Actions", subtitle = LONG_SUBTITLE)

        header.assertSubtitleUsesTheRestOfTheRow(LONG_SUBTITLE)
    }

    private companion object {
        const val LONG_SUBTITLE =
            "https://example.com/feeds/a-very-long-feed-url-that-would-wrap-onto-multiple-lines"
    }
}
