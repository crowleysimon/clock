package com.crowleysimon.clock.ui.screens.timer

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.ui.ClockRoot
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.HardwareKey
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.clock.ui.theme.ClockTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Wave 1 UI contract: three home tabs (Left/Right cycle), the Timers tab
 (new-timer row + running rows), the microwave entry (digits, Back-erase,
 OK-start) and the global Call branch on the app controller.
 */
@RunWith(RobolectricTestRunner::class)
class TimerScreenTest {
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
        context = applicationContext(),
        machine = machine,
        launchService = { /* no service in UI tests */ },
    )
    private lateinit var navigator: Navigator

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun applicationContext() =
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    /** Composes the real root so pushes/pops behave like the app. */
    private fun setRoot() {
        navigator = Navigator()
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    ClockRoot(
                        navigator = navigator,
                        controller = AppController(navigator),
                        connection = connection,
                    )
                }
            }
        }
    }

    private fun press(keys: List<Key>) {
        keys.forEach { key ->
            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
    }

    private fun press(key: Key) = press(listOf(key))

    /** The tab-bar node: ScreenHeader titles share the tab's text, so select on state. */
    private fun assertTabSelected(title: String) {
        composeRule.onNode(hasText(title) and isSelected()).assertExists()
    }

    @Test
    fun `the three home tabs cycle with left and right and wrap`() {
        setRoot()

        assertTabSelected("Timers")
        press(Key.DirectionRight)
        assertTabSelected("Alarms")
        composeRule.onNodeWithText("Timers").assertIsNotSelected()
        press(Key.DirectionRight)
        assertTabSelected("Stopwatch")
        press(Key.DirectionRight)
        assertTabSelected("Timers")
        press(Key.DirectionLeft)
        assertTabSelected("Stopwatch")
    }

    @Test
    fun `the timers tab shows running rows with no redundant New timer row`() {
        machine.startTimer(60_000)
        setRoot()

        composeRule.onNodeWithText("New timer").assertDoesNotExist()
        composeRule.onNodeWithText("1 Timer · 1:00").assertIsDisplayed()
    }

    @Test
    fun `Call on the timers tab opens the entry`() {
        val nav = Navigator()
        val controller = AppController(nav)
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    ClockRoot(navigator = nav, controller = controller, connection = connection)
                }
            }
        }

        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Call)) }

        composeRule.onNodeWithText("0:00").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(Screen.TimerEntry, nav.current) }
    }

    @Test
    fun `digits append with microwave grouping and Back erases`() {
        val nav = Navigator()
        val controller = AppController(nav)
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    ClockRoot(navigator = nav, controller = controller, connection = connection)
                }
            }
        }
        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Call)) }
        composeRule.waitForIdle()

        press(listOf(Key.One, Key.Two, Key.Three))
        composeRule.onNodeWithText("1:23").assertIsDisplayed()

        press(Key.Back)
        composeRule.onNodeWithText("0:12").assertIsDisplayed()
        press(Key.Back)
        composeRule.onNodeWithText("0:01").assertIsDisplayed()
        press(Key.Back)
        composeRule.onNodeWithText("0:00").assertIsDisplayed()
        press(Key.Back)
        composeRule.runOnIdle { assertEquals(Screen.Home, nav.current) }
    }

    @Test
    fun `Back on an empty entry pops home`() {
        val nav = Navigator()
        val controller = AppController(nav)
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    ClockRoot(navigator = nav, controller = controller, connection = connection)
                }
            }
        }
        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Call)) }
        composeRule.waitForIdle()

        press(Key.Back)

        composeRule.runOnIdle { assertEquals(Screen.Home, nav.current) }
    }

    @Test
    fun `OK starts the timer and pops home with the row present`() {
        val nav = Navigator()
        val controller = AppController(nav)
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    ClockRoot(navigator = nav, controller = controller, connection = connection)
                }
            }
        }
        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Call)) }
        composeRule.waitForIdle()

        press(listOf(Key.One, Key.Two, Key.Three))
        press(Key.DirectionCenter)

        composeRule.runOnIdle { assertEquals(Screen.Home, nav.current) }
        val timer = machine.timers.value.single()
        assertEquals(83_000L, timer.durationMs)
        assertEquals(84_000L, timer.endsAt)
        composeRule.onNodeWithText("1 Timer · 1:23").assertIsDisplayed()
    }

    @Test
    fun `OK on a running row asks to cancel and confirming removes it`() {
        machine.startTimer(60_000)
        setRoot()

        press(Key.DirectionCenter) // row 0 is the running timer
        composeRule.onNodeWithText("Cancel timer?").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel timer").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("1 Timer · 1:00").assertDoesNotExist()
        assertTrue(machine.timers.value.isEmpty())
    }

    @Test
    fun runningTimerRowsAreNumberedAndDigitShortcutCancelsFirstTimer() {
        val firstId = machine.startTimer(60_000)
        val secondId = machine.startTimer(120_000)
        setRoot()

        composeRule.onNodeWithText("1 Timer · 1:00").assertIsDisplayed()
        composeRule.onNodeWithText("2 Timer · 2:00").assertIsDisplayed()

        press(Key.One)

        composeRule.onNodeWithText("Cancel timer?").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel timer").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(secondId), machine.timers.value.map { it.id })
        assertFalse(machine.timers.value.any { it.id == firstId })
        composeRule.onNodeWithText("1 Timer · 2:00").assertIsDisplayed()
    }

    @Test
    fun hintBarOmitsObviousOkWhileOkStillCancelsRunningTimer() {
        machine.startTimer(60_000)
        setRoot()

        composeRule.onNodeWithText("OK").assertDoesNotExist()
        press(Key.DirectionDown)
        composeRule.onNodeWithText("OK").assertDoesNotExist()
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()

        press(Key.DirectionCenter)
        composeRule.onNodeWithText("Cancel timer?").assertIsDisplayed()
    }

    @Test
    fun `Call from home pushes the timer entry and Star pushes settings`() {
        val navigator = Navigator()
        val controller = AppController(navigator)

        assertTrue(controller.handleKey(HardwareKey.Star))
        assertEquals(Screen.Settings, navigator.current)

        val freshNavigator = Navigator()
        val freshController = AppController(freshNavigator)

        assertTrue(freshController.handleKey(HardwareKey.Call))
        assertEquals(Screen.TimerEntry, freshNavigator.current)
    }
}
