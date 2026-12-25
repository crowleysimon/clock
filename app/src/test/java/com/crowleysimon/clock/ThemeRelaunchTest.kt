package com.crowleysimon.clock

import android.app.UiModeManager
import android.view.KeyEvent
import com.crowleysimon.clock.testing.RecordingUiModeManagerShadow
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.theming.ThemeRelaunchRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A changed application night mode is a configuration change on a device,
 * which relaunches the activity. A persisted Light/Dark theme must not be
 * preceded or followed by the `SYSTEM` placeholder on that relaunch, or every
 * creation bounces `No -> Auto -> No` and the app relaunch-loops until it is
 * force-stopped.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(
    application = HiltTestApplication::class,
    sdk = [34],
    shadows = [RecordingUiModeManagerShadow::class],
)
class ThemeRelaunchTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val app = ClockAppRobot()

    private val theme = ThemeRelaunchRobot(app)

    @Before
    fun setUp() {
        hiltRule.inject()
        RecordingUiModeManagerShadow.clear()
    }

    @Test
    fun `a persisted light theme never reapplies the system default on relaunch`() {
        theme.installRelaunchModel()

        theme.press(KeyEvent.KEYCODE_STAR) // open Settings; the theme row is focused
        assertTrue("Settings is up", theme.pumpUntil { theme.present("Theme:", substring = true) })

        // Theme System -> Light through the real screen.
        theme.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        theme.awaitNightMode(UiModeManager.MODE_NIGHT_NO)
        theme.waitForIdle()
        theme.pump()

        // Everything from the first NO onwards is the persisted-LIGHT regime.
        // If AUTO appears there, every creation bounces No -> Auto -> No and
        // the app relaunch-loops until force-stopped.
        val afterLight = RecordingUiModeManagerShadow.applied
            .dropWhile { it != UiModeManager.MODE_NIGHT_NO }
        assertFalse(
            "MODE_NIGHT_AUTO must never be applied once LIGHT is persisted, or every " +
                "creation relaunches the app: applied=${RecordingUiModeManagerShadow.applied}, " +
                "relaunches=${theme.relaunches}",
            afterLight.contains(UiModeManager.MODE_NIGHT_AUTO),
        )
        assertEquals(
            "the persisted LIGHT theme must be the mode left behind",
            UiModeManager.MODE_NIGHT_NO,
            theme.appliedNightMode(),
        )
        assertTrue(
            "the app must settle; the theme change relaunched it ${theme.relaunches} times",
            theme.relaunches <= 1,
        )
    }
}
