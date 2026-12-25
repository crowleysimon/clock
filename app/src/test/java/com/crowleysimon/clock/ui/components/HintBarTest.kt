package com.crowleysimon.clock.ui.components

import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.testing.robots.commonscreens.HintBarRobot
import com.crowleysimon.family.ui.components.Hint
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class HintBarTest {
    @get:Rule
    val harness = ScreenTestHarness()
    private val hintBar = HintBarRobot(harness)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a lone hint claims the full row width at the binding width`() {
        hintBar.render(
            widthDp = 200,
            hints = listOf(Hint("Back", "Clear the search", onClick = {})),
        )

        hintBar.assertLoneHintClaimsTheFullRow("Clear the search")
    }

    @Test
    fun `two hints stack one per row below the 240dp content width`() {
        hintBar.render(
            widthDp = 200,
            hints = listOf(Hint("OK", "Open"), Hint("Back", "Close")),
        )

        hintBar.assertHintsStack("Open", "Close")
    }

    @Test
    fun `two hints stay side by side at and above the threshold`() {
        // 256 - 2x8 padding = exactly 240 content dp.
        hintBar.render(
            widthDp = 256,
            hints = listOf(Hint("OK", "Open"), Hint("Back", "Close")),
        )

        hintBar.assertHintsStaySideBySide("Open", "Close")
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `an odd trailing hint claims the full width of its own row`() {
        hintBar.render(
            widthDp = 300,
            hints = listOf(
                Hint("OK", "Open"),
                Hint("Call", "Notes"),
                Hint("1", "Turn notifications on or off"),
            ),
        )

        hintBar.assertHintDoesNotWrap("Turn notifications on or off")
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a pathologically long hint label is capped at two lines`() {
        val label = "Turn notifications on or off and then back on again to be sure"
        hintBar.render(
            widthDp = 200,
            hints = listOf(Hint("1", label)),
        )

        hintBar.assertLongHintIsCappedAtTwoLines(label)
    }
}
