package com.crowleysimon.clock.ui.screens.settings

import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.testing.robots.settings.SettingsPermissionsRowsRobot
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The permission rows (Review I4): notifications and alarm full-screen show
 * their live grant state; OK jumps to the system page (the launch itself is
 * device-checklist territory — Robolectric cannot render the grant flow).
 */
@RunWith(RobolectricTestRunner::class)
class SettingsPermissionsRowsTest {
    @get:Rule
    val harness = ScreenTestHarness()
    private val robot = SettingsPermissionsRowsRobot(harness)

    @After
    fun tearDown() {
        robot.close()
    }

    @Test
    fun `the notification and full-screen rows show their grant state`() {
        robot.showRoot()
        robot.openSettingsWithHardwareStar()

        // Robolectric's shadow grants notifications by default but denies the
        // exact-alarm and full-screen grants — the rows must show the live
        // connection state either way (the grant flow itself is device-checklist).
        robot.assertLiveGrantStates()
    }
}
