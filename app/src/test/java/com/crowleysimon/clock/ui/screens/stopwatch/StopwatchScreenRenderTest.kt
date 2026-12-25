package com.crowleysimon.clock.ui.screens.stopwatch

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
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
import com.crowleysimon.clock.testing.robots.timerscreens.StopwatchScreenRobot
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
 * The Stopwatch screen composable rendered on its own (the tab-level
 * [StopwatchScreenTest] drives it through ClockRoot): the opening readout, the
 * contextual control rows, the lap list and the select/tabs hint bar.
 */
@RunWith(RobolectricTestRunner::class)
class StopwatchScreenRenderTest {
    @get:Rule
    val composeRule = StopwatchScreenRobot()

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

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context().getString(id)

    private fun setStopwatchScreen() {
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    StopwatchScreen(connection = connection)
                }
            }
        }
        composeRule.awaitAnyText(str(R.string.stopwatch_start))
    }

    private fun press(keys: List<Key>) = composeRule.press(keys)

    private fun press(key: Key) = press(listOf(key))

    @Test
    fun `a stopped stopwatch reads zero and offers Start and Reset`() {
        setStopwatchScreen()

        composeRule.assertTagExists("stopwatch-tab")
        composeRule.assertElapsed("00:00.00")
        composeRule.assertTextDisplayed(str(R.string.stopwatch_start))
        composeRule.assertTextDisplayed(str(R.string.stopwatch_reset))
        composeRule.assertTextAbsent(str(R.string.stopwatch_resume))
        composeRule.assertTextDisplayed(str(R.string.hint_settings))
        composeRule.assertTextAbsent("OK")
        composeRule.assertTextAbsent("1-3")
        composeRule.assertTextAbsent("◀▶")
    }

    @Test
    fun `the readout follows the injected clock once started`() {
        setStopwatchScreen()

        press(Key.DirectionCenter) // Start
        composeRule.runOnIdle { clock.nowMillis = 12_345 }

        composeRule.awaitAnyText("00:11.34")
        composeRule.assertElapsed("00:11.34")
    }

    @Test
    fun `a paused stopwatch drops Lap and keeps the frozen readout`() {
        setStopwatchScreen()

        press(Key.DirectionCenter) // Start
        composeRule.runOnIdle { clock.nowMillis = 6_000 } // elapsed 5s
        press(Key.DirectionCenter) // Pause
        composeRule.runOnIdle { clock.nowMillis = 60_000 } // time moves on

        composeRule.assertElapsed("00:05.00")
        composeRule.assertTextDisplayed(str(R.string.stopwatch_resume))
        composeRule.assertTextAbsent(str(R.string.stopwatch_lap))
        composeRule.assertTextAbsent(str(R.string.stopwatch_start))
    }

    @Test
    fun `a lap row is listed under the controls and the run keeps going`() {
        setStopwatchScreen()

        press(Key.DirectionCenter) // Start
        composeRule.runOnIdle { clock.nowMillis = 2_000 } // elapsed 1s
        press(listOf(Key.DirectionDown, Key.DirectionCenter)) // focus Lap, lap it

        composeRule.awaitAnyText("Lap 1 · 00:01.00 · +00:01.00")
        composeRule.assertTextDisplayed("Lap 1 · 00:01.00 · +00:01.00")
        // The controls stay contextual: still running, so Pause is there.
        composeRule.assertTextDisplayed(str(R.string.stopwatch_pause))
        assertEquals(listOf(1_000L), machine.stopwatch.value.laps)
    }

    /**
     * Laps render newest-first: the split just recorded sits directly below
     * the controls, and older laps follow further down. Comparing the rows'
     * vertical bounds fails while the list is still oldest-first.
     */
    @Test
    fun newestLapRendersAboveOlderLaps() {
        setStopwatchScreen()

        press(Key.DirectionCenter) // Start → Pause · Lap · Reset
        composeRule.runOnIdle { clock.nowMillis = 2_000 } // lap 1: 1 s
        press(listOf(Key.DirectionDown, Key.DirectionCenter)) // focus Lap, lap it
        composeRule.runOnIdle { clock.nowMillis = 3_000 } // lap 2: 2 s
        press(Key.DirectionCenter) // selection is still on the Lap control

        val newestLap = "Lap 2 · 00:02.00 · +00:01.00"
        val oldestLap = "Lap 1 · 00:01.00 · +00:01.00"
        composeRule.awaitAnyText(newestLap)

        composeRule.assertNewestLapAbove(newestLap, oldestLap)
    }

    @Test
    fun `reset from a laps run returns to Start and an empty lap list`() {
        setStopwatchScreen()

        press(Key.DirectionCenter) // Start
        composeRule.runOnIdle { clock.nowMillis = 2_000 }
        press(listOf(Key.DirectionDown, Key.DirectionCenter)) // Lap
        composeRule.awaitAnyText("Lap 1 · 00:01.00 · +00:01.00")
        press(listOf(Key.DirectionDown, Key.DirectionCenter)) // Reset

        composeRule.assertElapsed("00:00.00")
        composeRule.assertTextAbsent("Lap 1 · 00:01.00 · +00:01.00")
        composeRule.assertTextDisplayed(str(R.string.stopwatch_start))
        assertTrue(machine.stopwatch.value.laps.isEmpty())
    }

    /**
     * Home hands this tab `Modifier.weight(1f)`, so the tab must pass it to
     * its root: that is what fills the slot above its own HintBar. Swallowing
     * the modifier leaves the parent Column without a weighted child,
     * squeezing the following composable to zero height and floating the bar
     * above dead space (the Settings 20eae2d defect class, Qin F22Pro
     * 2026-10-04). `assertIsDisplayed` catches the swallowed-weight mutation,
     * because a zero-height marker still reports `gap == 0`.
     */
    @Test
    fun theContentFillsItsWeightedSlotSoAFollowingBarPinsToTheBottom() {
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    Column(modifier = Modifier.fillMaxSize()) {
                        StopwatchScreen(
                            connection = connection,
                            modifier = Modifier.weight(1f),
                        )
                        Text("bar", modifier = Modifier.testTag("bar"))
                    }
                }
            }
        }
        composeRule.awaitAnyText(str(R.string.stopwatch_start))

        composeRule.assertFollowingBarPinnedToBottom()
    }

    /**
     * The reference-class screen is 200 dp wide. At the old styles the elapsed
     * face (displayLarge, 57 sp) is ~221 dp wide and clips, and a lap row
     * (bodyLarge, 16 sp) is ~211 dp against the 168 dp of text width the row
     * leaves after its 6 dp + 10 dp horizontal paddings, so the split and the
     * +delta wrap or fall off the edge. The readout now renders at displaySmall
     * and lap rows autosize down from bodyMedium: both must lay out on one
     * line, entirely inside the 200 dp box, with no ellipsis.
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theReadoutAndTheLapRowFitInsideThe200dpTargetWidth() {
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    Box(modifier = Modifier.width(200.dp).testTag("stopwatch-200dp")) {
                        StopwatchScreen(connection = connection)
                    }
                }
            }
        }
        composeRule.awaitAnyText(str(R.string.stopwatch_start))

        composeRule.assertReadoutFitsInside200DpTargetWidth()

        // Record the lap the reference screen shows: the split and the delta
        // make the widest text the tab puts in a row.
        press(Key.DirectionCenter) // Start
        composeRule.runOnIdle { clock.nowMillis = 2_000 } // elapsed 1 s
        press(listOf(Key.DirectionDown, Key.DirectionCenter)) // focus Lap, lap it
        val lapText = "Lap 1 · 00:01.00 · +00:01.00"
        composeRule.awaitAnyText(lapText)

        composeRule.assertLapRowFitsInside200DpTargetWidth(lapText)
    }
}
