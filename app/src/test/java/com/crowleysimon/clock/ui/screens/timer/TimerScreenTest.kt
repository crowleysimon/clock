package com.crowleysimon.clock.ui.screens.timer

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.testing.robots.timerscreens.TimerScreenRobot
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
    val composeRule = TimerScreenRobot()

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

    private fun press(keys: List<Key>) = composeRule.press(keys)

    private fun press(key: Key) = press(listOf(key))

    /** The tab-bar node: ScreenHeader titles share the tab's text, so select on state. */
    private fun assertTabSelected(title: String) = composeRule.assertTabSelected(title)

    @Test
    fun `the three home tabs cycle with left and right and wrap`() {
        setRoot()

        assertTabSelected("Timers")
        press(Key.DirectionRight)
        assertTabSelected("Alarms")
        composeRule.assertTextNotSelected("Timers")
        press(Key.DirectionRight)
        assertTabSelected("Stopwatch")
        press(Key.DirectionRight)
        assertTabSelected("Timers")
        press(Key.DirectionLeft)
        assertTabSelected("Stopwatch")
    }

    @Test
    fun `the timers tab shows the new timer row and running rows`() {
        machine.startTimer(60_000)
        setRoot()

        composeRule.assertTextDisplayed("New timer")
        composeRule.assertTextDisplayed("1 Timer · 1:00")
    }

    @Test
    fun `OK on the new timer row opens the entry`() {
        setRoot()

        press(Key.DirectionCenter)

        composeRule.assertTextDisplayed("0:00")
        composeRule.runOnIdle { assertEquals(Screen.TimerEntry, navigator.current) }
    }

    @Test
    fun `digits append with microwave grouping and Back erases`() {
        setRoot()
        press(Key.DirectionCenter) // entry

        press(listOf(Key.One, Key.Two, Key.Three))
        composeRule.assertTextDisplayed("1:23")

        press(Key.Back)
        composeRule.assertTextDisplayed("0:12")
        press(Key.Back)
        composeRule.assertTextDisplayed("0:01")
        press(Key.Back)
        composeRule.assertTextDisplayed("0:00")
        press(Key.Back)
        composeRule.runOnIdle { assertEquals(Screen.Home, navigator.current) }
    }

    @Test
    fun `Back on an empty entry pops home`() {
        setRoot()
        press(Key.DirectionCenter) // entry

        press(Key.Back)

        composeRule.runOnIdle { assertEquals(Screen.Home, navigator.current) }
    }

    @Test
    fun `OK starts the timer and pops home with the row present`() {
        setRoot()
        press(Key.DirectionCenter) // entry

        press(listOf(Key.One, Key.Two, Key.Three))
        press(Key.DirectionCenter)

        composeRule.runOnIdle { assertEquals(Screen.Home, navigator.current) }
        val timer = machine.timers.value.single()
        assertEquals(83_000L, timer.durationMs)
        assertEquals(84_000L, timer.endsAt)
        composeRule.assertTextDisplayed("1 Timer · 1:23")
    }

    @Test
    fun `OK on a running row asks to cancel and confirming removes it`() {
        machine.startTimer(60_000)
        setRoot()

        press(listOf(Key.DirectionDown, Key.DirectionCenter)) // focus the row, open dialog
        composeRule.assertTextDisplayed("Cancel timer?")
        composeRule.clickText("Cancel timer")
        composeRule.waitForIdle()

        composeRule.assertTextAbsent("1 Timer · 1:00")
        assertTrue(machine.timers.value.isEmpty())
    }

    @Test
    fun runningTimerRowsAreNumberedAndDigitShortcutCancelsFirstTimer() {
        val firstId = machine.startTimer(60_000)
        val secondId = machine.startTimer(120_000)
        setRoot()

        composeRule.assertTextDisplayed("1 Timer · 1:00")
        composeRule.assertTextDisplayed("2 Timer · 2:00")

        press(Key.One)

        composeRule.assertTextDisplayed("Cancel timer?")
        composeRule.clickText("Cancel timer")
        composeRule.waitForIdle()

        assertEquals(listOf(secondId), machine.timers.value.map { it.id })
        assertFalse(machine.timers.value.any { it.id == firstId })
        composeRule.assertTextDisplayed("1 Timer · 2:00")
    }

    @Test
    fun hintBarOmitsObviousOkWhileOkStillCancelsRunningTimer() {
        machine.startTimer(60_000)
        setRoot()

        composeRule.assertTextAbsent("OK")
        press(Key.DirectionDown)
        composeRule.assertTextAbsent("OK")
        composeRule.assertTextAbsent("Cancel")

        press(Key.DirectionCenter)
        composeRule.assertTextDisplayed("Cancel timer?")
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
