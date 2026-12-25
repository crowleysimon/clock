package com.crowleysimon.clock.testing.robots

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.graphics.toPixelMap
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.toFamily
import com.crowleysimon.clock.ui.ClockRoot
import com.crowleysimon.clock.ui.LocalAppController
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.HardwareKey
import com.crowleysimon.clock.ui.theme.ClockTheme
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.family.ui.components.LocalFamilyHintBarStyle
import java.time.Clock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue

/** Injects the original Robolectric window insets without changing the real root content. */
@Composable
fun RobotWindowInsetsOverride(insets: WindowInsetsCompat, content: @Composable () -> Unit) {
    DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
        content()
    }
}

class ClockRootRobot(harness: ScreenTestHarness) : ScreenRobot<ScreenTestHarness>(harness) {
    private lateinit var activity: ComponentActivity

    fun showRoot(
        clock: Clock,
        connection: ClockConnection,
        controller: AppController,
        navigator: Navigator,
    ) {
        driver.setContent {
            activity = LocalActivity.current as ComponentActivity
            CompositionLocalProvider(
                LocalClock provides clock,
                LocalFamilyHintBarStyle provides HintBarStyle.DEFAULT.toFamily(),
                LocalAppController provides controller,
            ) {
                ClockTheme {
                    ClockRoot(
                        navigator = navigator,
                        controller = controller,
                        connection = connection,
                    )
                }
            }
        }
    }

    fun awaitTimerHome() = awaitAnyText(driverText(R.string.timer_new_row))

    fun openSettings(controller: AppController) {
        runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }
        awaitAnyText("Theme: Auto", substring = true)
    }

    fun pressDownWithIdle() {
        pressKey(androidx.compose.ui.input.key.Key.DirectionDown)
        waitForIdle()
    }

    fun systemBack() {
        runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
    }

    fun assertAdjustHintAbsent() = assertTextAbsent(driverText(R.string.hint_adjust))

    fun assertAdjustHintDisplayed() = assertTextDisplayed(driverText(R.string.hint_adjust))

    private fun driverText(id: Int): String =
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)
}

class ClockHintBarPixelRobot(harness: ScreenTestHarness) : ScreenRobot<ScreenTestHarness>(harness) {
    fun showRoot(clock: Clock, connection: ClockConnection, controller: AppController, navigator: Navigator, navBarPx: Int) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(
                WindowInsetsCompat.Type.navigationBars(),
                Insets.of(0, 0, 0, navBarPx),
            )
            .build()
        driver.setContent {
            RobotWindowInsetsOverride(insets) {
                ClockTheme {
                    CompositionLocalProvider(LocalClock provides clock) {
                        ClockRoot(
                            navigator = navigator,
                            controller = controller,
                            connection = connection,
                        )
                    }
                }
            }
        }
    }

    fun assertHintBackgroundExtendsIntoSystemBar(navBarPx: Int) {
        val pixels = driver.captureRootImage().toPixelMap()
        val centre = pixels.width / 2
        val bottom = pixels[centre, pixels.height - 2]
        val insideTheHintBar = pixels[centre, pixels.height - navBarPx - 2]
        val screenBackground = pixels[pixels.width - 2, 2]

        assertNotEquals(
            "the screen background must be visible somewhere other than the bar",
            screenBackground,
            insideTheHintBar,
        )
        assertEquals(
            "the hint bar's colour must extend down to the bottom of the screen",
            insideTheHintBar,
            bottom,
        )
    }
}
