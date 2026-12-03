package com.crowleysimon.clock.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.toFamily
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.HardwareKey
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.theme.ClockTheme
import com.crowleysimon.family.ui.components.LocalFamilyHintBarStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A pushed screen owns a `rememberSaveable` selection; popping it must drop
 * that saved state so the next visit starts fresh, not on the row the previous
 * visit left behind.
 */
@RunWith(RobolectricTestRunner::class)
class ClockRootPopStateTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val clock = MutableClock(nowMillis = 1_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val machine = ClockStateMachine(
        scope = scope,
        clock = clock,
        ringer = FakeRinger(),
        tickIntervalMs = 10,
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
    fun settingsSelectionIsDroppedWhenPopped() {
        lateinit var activity: ComponentActivity
        composeRule.setContent {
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
        composeRule.waitUntilAtLeastOneExists(
            hasText(str(R.string.timer_new_row)),
            timeoutMillis = 5_000,
        )

        // `*` at Home pushes Settings, which opens on the adjusting Theme row.
        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }
        composeRule.waitUntilAtLeastOneExists(hasText("Theme: Auto", substring = true), timeoutMillis = 5_000)

        // Move off Theme onto the action-only Exact alarms row: the adjust
        // hint disappears, so it is a visible signal of the selection.
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        composeRule.onNodeWithText(str(R.string.hint_adjust)).assertDoesNotExist()

        // System Back: ClockRoot's BackHandler pops Settings.
        composeRule.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitUntilAtLeastOneExists(
            hasText(str(R.string.timer_new_row)),
            timeoutMillis = 5_000,
        )

        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }
        composeRule.waitUntilAtLeastOneExists(hasText("Theme: Auto", substring = true), timeoutMillis = 5_000)

        // A fresh visit starts on row 1 and its adjust hint is visible. If the
        // popped visit's saved selection survived, row 3 (action-only) would be
        // restored and the hint would stay hidden.
        composeRule.onNodeWithText(str(R.string.hint_adjust)).assertIsDisplayed()
    }

    private fun press(key: Key) {
        composeRule.onRoot().performKeyInput { pressKey(key) }
        composeRule.waitForIdle()
    }
}
