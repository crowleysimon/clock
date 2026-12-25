package com.crowleysimon.clock.ui.screens.alarm

import com.crowleysimon.clock.testing.robots.alarmscreens.AlarmEditScreenRobot
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class AlarmEditScreen200dpProbeTest {
    @get:Rule
    val harness = ScreenTestHarness()
    private val robot = AlarmEditScreenRobot(harness)

    @After
    fun tearDown() {
        robot.close()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun probeDefault0700() {
        robot.showAtMinimumWidth()
        robot.assertDisplayFits200dp("07:00")
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun probeWidest2359() {
        robot.showAtMinimumWidth()
        robot.clearTime()
        robot.editTime(2, 3, 5, 9)
        robot.assertDisplayFits200dp("23:59")
    }
}
