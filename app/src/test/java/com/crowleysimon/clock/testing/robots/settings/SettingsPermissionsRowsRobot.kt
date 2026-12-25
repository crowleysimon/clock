package com.crowleysimon.clock.testing.robots.settings

import androidx.compose.runtime.CompositionLocalProvider
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.toFamily
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.ui.ClockRoot
import com.crowleysimon.clock.ui.LocalAppController
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.HardwareKey
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.theme.ClockTheme
import com.crowleysimon.family.ui.components.LocalFamilyHintBarStyle

/** The real-root hardware shortcut into settings and its live permission rows. */
class SettingsPermissionsRowsRobot(
    driver: ScreenTestHarness,
) : SettingsRobot(driver) {
    override val navigator = Navigator()
    private val controller = AppController(navigator)

    fun showRoot() {
        driver.setContent {
            ClockTheme {
                CompositionLocalProvider(
                    LocalClock provides clock,
                    LocalFamilyHintBarStyle provides HintBarStyle.DEFAULT.toFamily(),
                    LocalAppController provides controller,
                ) {
                    ClockRoot(
                        navigator = navigator,
                        controller = controller,
                        connection = connection,
                    )
                }
            }
        }
        awaitAnyText("Timers", timeoutMillis = 5_000)
    }

    fun openSettingsWithHardwareStar() {
        runOnIdle { controller.handleKey(HardwareKey.Star) }
        awaitAnyText("Exact alarms:", substring = true, timeoutMillis = 5_000)
    }

    fun assertLiveGrantStates() {
        assertTextDisplayed("Notifications: Granted", substring = true)
        assertTextDisplayed("Alarm full-screen: Denied", substring = true)
    }
}
