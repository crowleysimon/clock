package com.crowleysimon.clock.ui.screens.stopwatch

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.ui.ClockRoot
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.Navigator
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

/**
 * Wave 2 UI contract: the Stopwatch tab shows the big derived readout
 * (100 ms ticker), contextual control rows (Start/Pause/Resume · Lap ·
 * Reset) and the lap list; OK activates the focused row.
 */
@RunWith(RobolectricTestRunner::class)
class StopwatchScreenTest {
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

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun applicationContext() =
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()

    /** Composes the real root and cycles to the Stopwatch tab with Right×2. */
    private fun setStopwatchTab() {
        val navigator = Navigator()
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
        composeRule.waitUntilAtLeastOneExists(hasTestTag("timers-tab"), timeoutMillis = 5_000)
        press(listOf(Key.DirectionRight, Key.DirectionRight))
        composeRule.waitUntilAtLeastOneExists(hasTestTag("stopwatch-elapsed"), timeoutMillis = 5_000)
    }

    private fun press(keys: List<Key>) {
        keys.forEach { key ->
            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun `starting runs the readout from the ticker and switches the control to Pause`() {
        setStopwatchTab()

        composeRule.onNodeWithTag("stopwatch-elapsed").assert(hasText("00:00.00"))
        composeRule.onNodeWithText("Start").assertIsDisplayed()

        press(listOf(Key.DirectionCenter)) // OK on Start
        composeRule.runOnIdle { clock.nowMillis = 2_500 } // 1_500 after startedAt = 1_000

        composeRule.waitUntilAtLeastOneExists(hasText("00:01.50"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("00:01.50").assertIsDisplayed()
        composeRule.onNodeWithText("Pause").assertIsDisplayed()
        composeRule.onNodeWithText("Start").assertDoesNotExist()
        assertTrue(machine.stopwatch.value.running)
    }

    @Test
    fun `pausing freezes the readout and switches the control to Resume`() {
        setStopwatchTab()

        press(listOf(Key.DirectionCenter)) // Start
        composeRule.runOnIdle { clock.nowMillis = 3_000 } // elapsed 2_000
        composeRule.waitUntilAtLeastOneExists(hasText("00:02.00"), timeoutMillis = 5_000)

        press(listOf(Key.DirectionCenter)) // OK on Pause
        composeRule.runOnIdle { clock.nowMillis = 60_000 }

        composeRule.onNodeWithTag("stopwatch-elapsed").assert(hasText("00:02.00"))
        composeRule.onNodeWithText("Resume").assertIsDisplayed()
        composeRule.onNodeWithText("Pause").assertDoesNotExist()
        composeRule.onNodeWithText("Lap").assertDoesNotExist()
    }

    @Test
    fun `resuming accumulates onto the frozen base`() {
        setStopwatchTab()

        press(listOf(Key.DirectionCenter)) // Start
        composeRule.runOnIdle { clock.nowMillis = 3_000 } // elapsed 2_000
        composeRule.waitUntilAtLeastOneExists(hasText("00:02.00"), timeoutMillis = 5_000)
        press(listOf(Key.DirectionCenter)) // Pause
        composeRule.runOnIdle { clock.nowMillis = 10_000 }

        press(listOf(Key.DirectionCenter)) // OK on Resume
        composeRule.runOnIdle { clock.nowMillis = 11_500 }

        composeRule.waitUntilAtLeastOneExists(hasText("00:03.50"), timeoutMillis = 5_000)
        assertEquals(10_000L, machine.stopwatch.value.startedAt)
    }

    @Test
    fun `lapping records a split the run keeps going`() {
        setStopwatchTab()

        press(listOf(Key.DirectionCenter)) // Start → rows Pause · Lap · Reset
        composeRule.runOnIdle { clock.nowMillis = 2_000 } // elapsed 1_000
        press(listOf(Key.DirectionDown)) // focus the Lap row
        press(listOf(Key.DirectionCenter)) // Lap

        composeRule.onNodeWithText("Lap 1 · 00:01.00 · +00:01.00").assertIsDisplayed()
        composeRule.onNodeWithText("Pause").assertIsDisplayed()
        assertEquals(listOf(1_000L), machine.stopwatch.value.laps)
    }

    @Test
    fun `reset clears the readout and the laps`() {
        setStopwatchTab()

        press(listOf(Key.DirectionCenter)) // Start
        composeRule.runOnIdle { clock.nowMillis = 2_000 } // elapsed 1_000
        press(listOf(Key.DirectionDown, Key.DirectionCenter)) // Lap
        composeRule.waitUntilAtLeastOneExists(hasText("Lap 1 · 00:01.00 · +00:01.00"), timeoutMillis = 5_000)
        press(listOf(Key.DirectionDown)) // focus Reset (row 2)
        press(listOf(Key.DirectionCenter)) // Reset

        composeRule.onNodeWithTag("stopwatch-elapsed").assert(hasText("00:00.00"))
        composeRule.onNodeWithText("Lap 1 · 00:01.00 · +00:01.00").assertDoesNotExist()
        composeRule.onNodeWithText("Start").assertIsDisplayed()
        assertTrue(machine.stopwatch.value.laps.isEmpty())
    }

    /**
     * Lap rows are D-pad targets too: Down must walk out of the controls into
     * the recorded laps (OK is a no-op on them — `activate` handles only
     * Controls), scrolling each into view. While the selection was pinned to
     * the controls, the oldest lap could not be focused and laps below the
     * fold were never composed at all.
     */
    @Test
    fun downWalksIntoLapRowsSoTheOverflowedListIsReachable() {
        setStopwatchTab()

        press(listOf(Key.DirectionCenter)) // Start → Pause · Lap · Reset
        press(listOf(Key.DirectionDown)) // focus the Lap control
        repeat(12) { lap ->
            composeRule.runOnIdle { clock.nowMillis = 2_000L + lap * 1_000L }
            press(listOf(Key.DirectionCenter)) // record lap lap+1
        }

        // From the top, three Downs land on the newest lap (row 3) rather than
        // wrapping through the three controls back to Pause.
        press(listOf(Key.DirectionUp)) // back to the top (Pause)
        press(List(3) { Key.DirectionDown }) // Pause → Lap → Reset → Lap 12
        composeRule.onNodeWithText("Lap 12 · 00:12.00 · +00:01.00").assertIsDisplayed()

        // OK on a lap row does nothing, so the untouched run proves the focus
        // really sits on a lap: without lap targets these three Downs wrap to
        // Pause and OK would pause the stopwatch.
        press(listOf(Key.DirectionCenter))
        assertTrue(machine.stopwatch.value.running)
        assertEquals(12, machine.stopwatch.value.laps.size)

        // Keep walking to the oldest lap: the list scrolls the overflowed row
        // into view instead of staying pinned to the controls.
        press(List(11) { Key.DirectionDown }) // Lap 12 → … → Lap 1
        composeRule.onNodeWithText("Lap 1 · 00:01.00 · +00:01.00").assertIsDisplayed()
        press(listOf(Key.DirectionCenter)) // still a no-op on a lap row
        assertTrue(machine.stopwatch.value.running)
        assertEquals(12, machine.stopwatch.value.laps.size)
    }

    @Test
    fun `the hint bar advertises Settings only`() {
        setStopwatchTab()

        composeRule.onNodeWithText("Settings").assertIsDisplayed()
        composeRule.onNodeWithText("1-3").assertDoesNotExist()
        composeRule.onNodeWithText("OK").assertDoesNotExist()
    }
}
