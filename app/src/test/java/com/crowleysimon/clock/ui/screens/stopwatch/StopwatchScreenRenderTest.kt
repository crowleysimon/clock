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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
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
import org.robolectric.annotation.GraphicsMode

/**
 * The Stopwatch screen composable rendered on its own (the tab-level
 * [StopwatchScreenTest] drives it through ClockRoot): the opening readout, the
 * contextual control rows, the lap list and the select/tabs hint bar.
 */
@RunWith(RobolectricTestRunner::class)
class StopwatchScreenRenderTest {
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
        composeRule.waitUntilAtLeastOneExists(hasText(str(R.string.stopwatch_start)), timeoutMillis = 5_000)
    }

    private fun press(keys: List<Key>) {
        keys.forEach { key ->
            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
    }

    private fun press(key: Key) = press(listOf(key))

    @Test
    fun `a stopped stopwatch reads zero and offers Start and Reset`() {
        setStopwatchScreen()

        composeRule.onNodeWithTag("stopwatch-tab").assertExists()
        composeRule.onNodeWithTag("stopwatch-elapsed").assert(hasText("00:00.00"))
        composeRule.onNodeWithText(str(R.string.stopwatch_start)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.stopwatch_reset)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.stopwatch_resume)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.hint_settings)).assertIsDisplayed()
        composeRule.onNodeWithText("OK").assertDoesNotExist()
        composeRule.onNodeWithText("1-3").assertDoesNotExist()
        composeRule.onNodeWithText("◀▶").assertDoesNotExist()
    }

    @Test
    fun `the readout follows the injected clock once started`() {
        setStopwatchScreen()

        press(Key.DirectionCenter) // Start
        composeRule.runOnIdle { clock.nowMillis = 12_345 }

        composeRule.waitUntilAtLeastOneExists(hasText("00:11.34"), timeoutMillis = 5_000)
        composeRule.onNodeWithTag("stopwatch-elapsed").assert(hasText("00:11.34"))
    }

    @Test
    fun `a paused stopwatch drops Lap and keeps the frozen readout`() {
        setStopwatchScreen()

        press(Key.DirectionCenter) // Start
        composeRule.runOnIdle { clock.nowMillis = 6_000 } // elapsed 5s
        press(Key.DirectionCenter) // Pause
        composeRule.runOnIdle { clock.nowMillis = 60_000 } // time moves on

        composeRule.onNodeWithTag("stopwatch-elapsed").assert(hasText("00:05.00"))
        composeRule.onNodeWithText(str(R.string.stopwatch_resume)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.stopwatch_lap)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.stopwatch_start)).assertDoesNotExist()
    }

    @Test
    fun `a lap row is listed under the controls and the run keeps going`() {
        setStopwatchScreen()

        press(Key.DirectionCenter) // Start
        composeRule.runOnIdle { clock.nowMillis = 2_000 } // elapsed 1s
        press(listOf(Key.DirectionDown, Key.DirectionCenter)) // focus Lap, lap it

        composeRule.waitUntilAtLeastOneExists(
            hasText("Lap 1 · 00:01.00 · +00:01.00"),
            timeoutMillis = 5_000,
        )
        composeRule.onNodeWithText("Lap 1 · 00:01.00 · +00:01.00").assertIsDisplayed()
        // The controls stay contextual: still running, so Pause is there.
        composeRule.onNodeWithText(str(R.string.stopwatch_pause)).assertIsDisplayed()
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
        composeRule.waitUntilAtLeastOneExists(hasText(newestLap), timeoutMillis = 5_000)

        val newest = composeRule.onNodeWithText(newestLap)
        val oldest = composeRule.onNodeWithText(oldestLap)
        newest.assertIsDisplayed()
        val newestTop = newest.getBoundsInRoot().top
        val oldestTop = oldest.getBoundsInRoot().top
        assertTrue(
            "the newest lap must render above the older one (newest=$newestTop, oldest=$oldestTop)",
            newestTop < oldestTop,
        )
    }

    @Test
    fun `reset from a laps run returns to Start and an empty lap list`() {
        setStopwatchScreen()

        press(Key.DirectionCenter) // Start
        composeRule.runOnIdle { clock.nowMillis = 2_000 }
        press(listOf(Key.DirectionDown, Key.DirectionCenter)) // Lap
        composeRule.waitUntilAtLeastOneExists(hasText("Lap 1 · 00:01.00 · +00:01.00"), timeoutMillis = 5_000)
        press(listOf(Key.DirectionDown, Key.DirectionCenter)) // Reset

        composeRule.onNodeWithTag("stopwatch-elapsed").assert(hasText("00:00.00"))
        composeRule.onNodeWithText("Lap 1 · 00:01.00 · +00:01.00").assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.stopwatch_start)).assertIsDisplayed()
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
        composeRule.waitUntilAtLeastOneExists(hasText(str(R.string.stopwatch_start)), timeoutMillis = 5_000)

        composeRule.onNodeWithTag("bar").assertIsDisplayed()
        val gap = composeRule.onRoot().getBoundsInRoot().bottom -
            composeRule.onNodeWithTag("bar").getBoundsInRoot().bottom
        assertTrue("the bar must pin to the root bottom (gap=$gap)", gap < 8.dp)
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
        composeRule.waitUntilAtLeastOneExists(hasText(str(R.string.stopwatch_start)), timeoutMillis = 5_000)

        val box = composeRule.onNodeWithTag("stopwatch-200dp").getUnclippedBoundsInRoot()
        assertEquals("the tab must be rendered in a 200 dp box", 200.dp, box.width)
        assertTextFitsTheBox(box, composeRule.onNodeWithTag("stopwatch-elapsed", useUnmergedTree = true))

        // Record the lap the reference screen shows: the split and the delta
        // make the widest text the tab puts in a row.
        press(Key.DirectionCenter) // Start
        composeRule.runOnIdle { clock.nowMillis = 2_000 } // elapsed 1 s
        press(listOf(Key.DirectionDown, Key.DirectionCenter)) // focus Lap, lap it
        val lapText = "Lap 1 · 00:01.00 · +00:01.00"
        composeRule.waitUntilAtLeastOneExists(hasText(lapText), timeoutMillis = 5_000)

        assertTextFitsTheBox(box, composeRule.onNodeWithText(lapText, useUnmergedTree = true))
    }

    /**
     * The node's laid-out text must sit on one line, inside its own layout
     * bounds and inside the 200 dp box: nothing wrapped, clipped or ellipsized.
     * [TextLayoutResult] is fetched through the node's semantics rather than
     * merely reading the node's (always-constrained) bounds, so an overflowing
     * line is actually visible to the assertions.
     */
    private fun assertTextFitsTheBox(box: DpRect, node: SemanticsNodeInteraction) {
        val layout = node.textLayoutResult()
        val what = layout.layoutInput.text.text

        assertEquals("$what wrapped to ${layout.lineCount} lines", 1, layout.lineCount)
        assertFalse("$what was ellipsized", layout.isLineEllipsized(0))
        assertFalse("$what was clipped after the first line", layout.didOverflowHeight)
        val lineRight = layout.getLineRight(0)
        assertTrue(
            "$what draws to x=$lineRight beyond its ${layout.size.width}px layout",
            lineRight <= layout.size.width + 1f,
        )

        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue("$what starts left of the box: $bounds vs $box", bounds.left >= box.left - 0.5.dp)
        assertTrue("$what ends right of the box: $bounds vs $box", bounds.right <= box.right + 0.5.dp)
    }

    private fun SemanticsNodeInteraction.textLayoutResult(): TextLayoutResult {
        val action = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        checkNotNull(action) { "the node has no text layout semantics" }
        val results = mutableListOf<TextLayoutResult>()
        action.invoke(results)
        return results.single()
    }
}
