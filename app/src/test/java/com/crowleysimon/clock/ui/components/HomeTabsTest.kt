package com.crowleysimon.clock.ui.components

import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.testing.robots.commonscreens.HomeTabsRobot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class HomeTabsTest {
    @get:Rule
    val harness = ScreenTestHarness()
    private val homeTabs = HomeTabsRobot(harness)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun threeLabelsRenderFullyAtTheBindingWidth() {
        val labels = listOf("Timers", "Alarms", "Stopwatch")
        homeTabs.renderAtBindingWidth(labels)

        homeTabs.assertLabelsFitTheBindingWidth(labels)
    }
}
