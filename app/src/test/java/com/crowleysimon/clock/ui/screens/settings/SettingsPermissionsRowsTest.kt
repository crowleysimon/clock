package com.crowleysimon.clock.ui.screens.settings

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.testing.testSettingsStore
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.toFamily
import com.crowleysimon.clock.ui.theme.ClockTheme
import com.crowleysimon.clock.ui.ClockRoot
import com.crowleysimon.clock.ui.LocalAppController
import com.crowleysimon.family.ui.components.LocalFamilyHintBarStyle
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.HardwareKey
import com.crowleysimon.clock.ui.nav.Navigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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

    @Test
    fun `the notification and full-screen rows show their grant state`() {
        composeRule.setContent {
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
        composeRule.waitUntilAtLeastOneExists(hasText("Timers"), timeoutMillis = 5_000)

        composeRule.runOnIdle { controller.handleKey(HardwareKey.Star) } // → Settings
        composeRule.waitUntilAtLeastOneExists(hasText("Exact alarms:", substring = true), timeoutMillis = 5_000)

        // Robolectric's shadow grants notifications by default but denies the
        // exact-alarm and full-screen grants — the rows must show the live
        // connection state either way (the grant flow itself is device-checklist).
        composeRule.onNodeWithText("Notifications: Granted", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Alarm full-screen: Denied", substring = true).assertIsDisplayed()
    }
}
