package com.crowleysimon.clock.ui.screens.timer

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.testing.robots.timerscreens.TimerEntryScreenRobot
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.clock.ui.theme.ClockTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The microwave timer entry rendered on its own: the 0:00 opening face, digits
 * grouping from the right, Back erasing before it pops, and OK starting a timer
 * of the typed length.
 */
@RunWith(RobolectricTestRunner::class)
class TimerEntryScreenTest {
    @get:Rule
    val composeRule = TimerEntryScreenRobot()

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

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context().getString(id)

    private fun setEntryScreen() {
        navigator.push(Screen.TimerEntry)
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    TimerEntryScreen(connection = connection, navigator = navigator)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun press(keys: List<Key>) = composeRule.press(keys)

    private fun press(key: Key) = press(listOf(key))

    @Test
    fun `an empty entry shows 0 00 with the minute and second units and hides the hint bar`() {
        setEntryScreen()

        composeRule.assertTextDisplayed(str(R.string.timer_new_row))
        composeRule.assertTextDisplayed("0:00")
        composeRule.assertTextDisplayed(str(R.string.timer_unit_minutes))
        composeRule.assertTextDisplayed(str(R.string.timer_unit_seconds))
        // Hours only appear once the entry reaches an hour.
        composeRule.assertTextAbsent(str(R.string.timer_unit_hours))
        composeRule.assertTextAbsent(str(R.string.hint_start))
        composeRule.assertTextAbsent(str(R.string.hint_erase))
        composeRule.assertTagAbsent("hint-bar")
    }

    @Test
    fun emptyEntryHidesHintBarAndTypedDigitShowsStartAndErase() {
        setEntryScreen()

        composeRule.assertTagAbsent("hint-bar")
        composeRule.assertTextAbsent(str(R.string.hint_start))
        composeRule.assertTextAbsent(str(R.string.hint_erase))

        press(Key.One)

        composeRule.assertTextDisplayed(str(R.string.hint_start))
        composeRule.assertTextDisplayed(str(R.string.hint_erase))
    }

    @Test
    fun `the entry holds keypad focus so digits reach it`() {
        setEntryScreen()

        composeRule.assertEntryHasKeypadFocus()
    }

    @Test
    fun `digits group from the right into minutes and seconds`() {
        setEntryScreen()

        press(listOf(Key.One, Key.Two, Key.Three))

        composeRule.assertTextDisplayed("1:23")
    }

    @Test
    fun typedDigitsSurviveInstanceStateRestore() {
        navigator.push(Screen.TimerEntry)
        composeRule.setRestorableContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    TimerEntryScreen(connection = connection, navigator = navigator)
                }
            }
        }

        press(listOf(Key.One, Key.Two, Key.Three))
        composeRule.assertTextDisplayed("1:23")

        // A configuration change saves and restores the composition's saveable
        // state, just as the root's SaveableStateHolder does for the real screen.
        composeRule.restoreInstanceState()

        composeRule.assertTextDisplayed("1:23")
        composeRule.assertTextDisplayed(str(R.string.hint_start))
    }

    @Test
    fun `a five-digit entry adds the hours unit and a three-group face`() {
        setEntryScreen()

        press(listOf(Key.One, Key.Zero, Key.Zero, Key.Zero, Key.Zero))

        composeRule.assertTextDisplayed("1:00:00")
        composeRule.assertTextDisplayed(str(R.string.timer_unit_hours))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun unitLabelsAreCentredUnderTheirDigitGroups() {
        setEntryScreen()

        press(listOf(Key.One, Key.Two, Key.Three))

        composeRule.assertLabelsCentredUnder(
            display = "1:23",
            groups = listOf(
                0..0 to str(R.string.timer_unit_minutes),
                2..3 to str(R.string.timer_unit_seconds),
            ),
        )
    }

    @Test
    fun `Back erases one digit at a time and only an empty entry pops`() {
        setEntryScreen()

        press(listOf(Key.One, Key.Two, Key.Three))
        press(Key.Back) // 1:23 → 0:12
        composeRule.assertTextDisplayed("0:12")
        composeRule.runOnIdle { assertEquals(Screen.TimerEntry, navigator.current) }

        press(Key.Back) // → 0:01
        composeRule.assertTextDisplayed("0:01")
        press(Key.Back) // → 0:00
        composeRule.assertTextDisplayed("0:00")
        composeRule.runOnIdle { assertEquals(Screen.TimerEntry, navigator.current) }

        press(Key.Back) // empty → pop home
        composeRule.runOnIdle { assertEquals(Screen.Home, navigator.current) }
    }

    @Test
    fun `OK starts a timer of the typed length and leaves the entry`() {
        setEntryScreen()

        press(listOf(Key.One, Key.Two, Key.Three))
        press(Key.DirectionCenter)

        composeRule.runOnIdle { assertEquals(Screen.Home, navigator.current) }
        val timer = machine.timers.value.single()
        assertEquals(83_000L, timer.durationMs)
        assertEquals(84_000L, timer.endsAt)
    }

    @Test
    fun `OK on an empty entry starts nothing and stays put`() {
        setEntryScreen()

        press(Key.DirectionCenter)

        // toMillis(empty) is null: no timer, no navigation.
        assertTrue(machine.timers.value.isEmpty())
        composeRule.runOnIdle { assertEquals(Screen.TimerEntry, navigator.current) }
    }

    @Test
    fun `OK on a typed zero starts nothing and stays put`() {
        setEntryScreen()

        // A typed 0 reads as 0:00 — indistinguishable from empty — but it is
        // still a duration of zero, and OK must not ring it instantly.
        press(Key.Zero)
        composeRule.assertTextDisplayed("0:00")
        composeRule.assertTextAbsent(str(R.string.hint_start))
        composeRule.assertTextDisplayed(str(R.string.hint_erase))
        press(Key.DirectionCenter)

        assertTrue(machine.timers.value.isEmpty())
        composeRule.runOnIdle { assertEquals(Screen.TimerEntry, navigator.current) }
    }

    /**
     * The reference-class screen is 200 dp wide. The six-digit face at
     * displayLarge (57 sp) is about 174 dp wide, but the entry's 24 dp side
     * padding leaves only 152 dp, so the widest legal face, 99:59:59, clips
     * instead of fitting. It must render on one line inside the box, with no
     * ellipsis or height clip.
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theSixDigitFaceFitsInsideThe200dpEntryWidth() {
        navigator.push(Screen.TimerEntry)
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    Box(modifier = Modifier.width(200.dp).testTag("timer-entry-200dp")) {
                        TimerEntryScreen(connection = connection, navigator = navigator)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        press(listOf(Key.Nine, Key.Nine, Key.Nine, Key.Nine, Key.Nine, Key.Nine))

        composeRule.assertSixDigitFaceFitsInside200DpEntry()
    }
}
