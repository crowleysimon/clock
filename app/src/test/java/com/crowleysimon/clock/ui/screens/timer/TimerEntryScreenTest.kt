package com.crowleysimon.clock.ui.screens.timer

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.StateRestorationTester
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
import org.robolectric.annotation.GraphicsMode

/**
 * The microwave timer entry rendered on its own: the 0:00 opening face, digits
 * grouping from the right, Back erasing before it pops, and OK starting a timer
 * of the typed length.
 */
@RunWith(RobolectricTestRunner::class)
class TimerEntryScreenTest {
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

    private fun press(keys: List<Key>) {
        keys.forEach { key ->
            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
    }

    private fun press(key: Key) = press(listOf(key))

    @Test
    fun `an empty entry shows 0 00 with the minute and second units and hides the hint bar`() {
        setEntryScreen()

        composeRule.onNodeWithText(str(R.string.timer_new_row)).assertIsDisplayed()
        composeRule.onNodeWithText("0:00").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.timer_unit_minutes)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.timer_unit_seconds)).assertIsDisplayed()
        // Hours only appear once the entry reaches an hour.
        composeRule.onNodeWithText(str(R.string.timer_unit_hours)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.hint_start)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.hint_erase)).assertDoesNotExist()
        composeRule.onNodeWithTag("hint-bar").assertDoesNotExist()
    }

    @Test
    fun emptyEntryHidesHintBarAndTypedDigitShowsStartAndErase() {
        setEntryScreen()

        composeRule.onNodeWithTag("hint-bar").assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.hint_start)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.hint_erase)).assertDoesNotExist()

        press(Key.One)

        composeRule.onNodeWithText(str(R.string.hint_start)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.hint_erase)).assertIsDisplayed()
    }

    @Test
    fun `the entry holds keypad focus so digits reach it`() {
        setEntryScreen()

        composeRule.onNode(isFocusable() and androidx.compose.ui.test.isFocused())
            .assertIsFocused()
    }

    @Test
    fun `digits group from the right into minutes and seconds`() {
        setEntryScreen()

        press(listOf(Key.One, Key.Two, Key.Three))

        composeRule.onNodeWithText("1:23").assertIsDisplayed()
    }

    @Test
    fun typedDigitsSurviveInstanceStateRestore() {
        navigator.push(Screen.TimerEntry)
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    TimerEntryScreen(connection = connection, navigator = navigator)
                }
            }
        }
        composeRule.waitForIdle()

        press(listOf(Key.One, Key.Two, Key.Three))
        composeRule.onNodeWithText("1:23").assertIsDisplayed()

        // A configuration change saves and restores the composition's saveable
        // state, just as the root's SaveableStateHolder does for the real screen.
        restoration.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("1:23").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.hint_start)).assertIsDisplayed()
    }

    @Test
    fun `a five-digit entry adds the hours unit and a three-group face`() {
        setEntryScreen()

        press(listOf(Key.One, Key.Zero, Key.Zero, Key.Zero, Key.Zero))

        composeRule.onNodeWithText("1:00:00").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.timer_unit_hours)).assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun unitLabelsAreCentredUnderTheirDigitGroups() {
        setEntryScreen()

        press(listOf(Key.One, Key.Two, Key.Three))

        assertLabelsCentredUnder(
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
        composeRule.onNodeWithText("0:12").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(Screen.TimerEntry, navigator.current) }

        press(Key.Back) // → 0:01
        composeRule.onNodeWithText("0:01").assertIsDisplayed()
        press(Key.Back) // → 0:00
        composeRule.onNodeWithText("0:00").assertIsDisplayed()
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
        composeRule.onNodeWithText("0:00").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.hint_start)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.hint_erase)).assertIsDisplayed()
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

        val box = composeRule.onNodeWithTag("timer-entry-200dp").getUnclippedBoundsInRoot()
        assertEquals("the entry must be rendered in a 200 dp box", 200.dp, box.width)
        assertTextFitsTheBox(box, composeRule.onNodeWithText("99:59:59", useUnmergedTree = true))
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
        // End alignment pins lineRight to the layout width, so check the left
        // edge too: an overflowing face starts at a negative x.
        val lineLeft = layout.getLineLeft(0)
        assertTrue(
            "$what draws from x=$lineLeft left of its layout",
            lineLeft >= -1f,
        )
        val lineRight = layout.getLineRight(0)
        assertTrue(
            "$what draws to x=$lineRight beyond its ${layout.size.width}px layout",
            lineRight <= layout.size.width + 1f,
        )

        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue("$what starts left of the box: $bounds vs $box", bounds.left >= box.left - 0.5.dp)
        assertTrue("$what ends right of the box: $bounds vs $box", bounds.right <= box.right + 0.5.dp)
    }

    /**
     * Each unit label's centre must sit under the centre of its own digit
     * group, not clustered under the right-hand digits.
     */
    private fun assertLabelsCentredUnder(display: String, groups: List<Pair<IntRange, String>>) {
        val digits = composeRule.onNodeWithText(display)
        val layout = digits.textLayoutResult()
        val bounds = digits.getUnclippedBoundsInRoot()
        val density = composeRule.density
        groups.forEach { (digitRange, unit) ->
            val left = layout.getHorizontalPosition(digitRange.first, usePrimaryDirection = true)
            val right = layout.getHorizontalPosition(digitRange.last + 1, usePrimaryDirection = true)
            val expected = bounds.left + with(density) { ((left + right) / 2f).toDp() }
            val label = composeRule.onNodeWithText(unit).getUnclippedBoundsInRoot()
            val actual = (label.left + label.right) / 2f
            assertEquals(
                "'$unit' must sit centred under its own digits",
                expected.value,
                actual.value,
                1f,
            )
        }
    }

    private fun SemanticsNodeInteraction.textLayoutResult(): TextLayoutResult {
        val action = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        checkNotNull(action) { "the node has no text layout semantics" }
        val results = mutableListOf<TextLayoutResult>()
        action.invoke(results)
        return results.single()
    }
}
