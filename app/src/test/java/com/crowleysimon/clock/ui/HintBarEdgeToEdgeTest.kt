package com.crowleysimon.clock.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets as OverriddenWindowInsets
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.testing.testSettingsStore
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.theme.ClockTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Edge-to-edge defect (run-roam-001/clock6): the hint bar's rounded box sat
 * above the navigation-bar inset and the screen background showed through the
 * strip below it. The root now leaves the bottom inset to the hint bar, whose
 * background owns it, so its colour reaches the bottom of the screen.
 *
 * Falsified by padding the root's bottom again (or dropping the bar's inset
 * padding): the bottom row then renders the screen background and the colour
 * comparison fails.
 *
 * The insets are injected with `DeviceConfigurationOverride.WindowInsets`
 * because Robolectric windows have no system bars; the assertion samples the
 * real rendering, so it needs native graphics.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HintBarEdgeToEdgeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val clock = MutableClock(nowMillis = 1_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val machine = ClockStateMachine(
        scope = scope,
        clock = clock,
        ringer = FakeRinger(),
        tickIntervalMs = 10,
        alarmRepository = AlarmRepository(FakeAlarmDao(), clock),
        settings = testSettingsStore(context(), scope),
    )
    private val connection = ClockConnection(
        context = context(),
        machine = machine,
        launchService = { /* no service in UI tests */ },
    )
    private val navigator = Navigator()
    private val controller = AppController(navigator)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context().getString(id)

    @Test
    fun theHintBarBackgroundReachesTheBottomOfTheScreen() {
        val navBarPx = 96
        composeRule.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.OverriddenWindowInsets(
                    WindowInsetsCompat.Builder()
                        .setInsets(
                            WindowInsetsCompat.Type.navigationBars(),
                            Insets.of(0, 0, 0, navBarPx),
                        )
                        .build(),
                ),
            ) {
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
        composeRule.waitUntilAtLeastOneExists(
            androidx.compose.ui.test.hasTestTag("hint-bar"),
            timeoutMillis = 5_000,
        )
        composeRule.onNodeWithTag("hint-bar").assertIsDisplayed()

        val pixels = composeRule.onRoot().captureToImage().toPixelMap()
        val centre = pixels.width / 2
        val bottom = pixels[centre, pixels.height - 2]
        // In v2, SoftkeyBar is flush on the root background with a 1.dp top divider,
        // owning the bottom nav-bar inset so its background reaches the screen edge.
        val insideTheHintBar = pixels[centre, pixels.height - navBarPx - 2]
        val screenBackground = pixels[pixels.width - 2, 2]

        assertEquals(
            "the SoftkeyBar's background matches the v2 screen canvas",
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
