package com.crowleysimon.clock.ui.screens.alarm

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.testing.testSettingsStore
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
import org.robolectric.annotation.GraphicsMode

/**
 * The alarm editor rendered on its own: the 07:00 default for a new alarm, the
 * stored time for an existing one, the digit face, the repeat label, the
 * keypad focus and the save/erase hints.
 */
@RunWith(RobolectricTestRunner::class)
class AlarmEditScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val clock = MutableClock(nowMillis = 1_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dao = FakeAlarmDao()
    private val machine = ClockStateMachine(
        scope = scope,
        clock = clock,
        ringer = FakeRinger(),
        tickIntervalMs = 10,
        alarmRepository = AlarmRepository(dao, clock),
        settings = testSettingsStore(context(), scope),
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

    private fun alarm(id: String, hour: Int, minute: Int, repeat: Repeat, enabled: Boolean) = AlarmEntity(
        id = id,
        hour = hour,
        minute = minute,
        repeat = repeat.name,
        enabled = enabled,
        createdAt = 0L,
        updatedAt = 0L,
    )

    /** Renders the editor alone; `alarmId = null` is the new-alarm case. */
    private fun setEditScreen(alarmId: String?) {
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    AlarmEditScreen(
                        connection = connection,
                        navigator = navigator,
                        alarmId = alarmId,
                    )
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
    fun `a new alarm opens on the 07 00 default with the Once label and the save hints`() {
        setEditScreen(alarmId = null)

        composeRule.onNodeWithText(str(R.string.alarm_new_title)).assertIsDisplayed()
        // The digit-entry face the user reads before typing: 07:00 with hh/mm.
        composeRule.onNodeWithText("07:00").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.alarm_unit_hours)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.alarm_unit_minutes)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.repeat_once)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.hint_save)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.hint_repeat)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.hint_erase)).assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun unitLabelsAreCentredUnderTheirDigitGroups() {
        setEditScreen(alarmId = null)

        assertLabelsCentredUnder(
            display = "07:00",
            groups = listOf(
                0..1 to str(R.string.alarm_unit_hours),
                3..4 to str(R.string.alarm_unit_minutes),
            ),
        )
    }

    @Test
    fun `clearing the alarm digits hides the Back Erase hint`() {
        setEditScreen(alarmId = null)
        composeRule.onNodeWithText(str(R.string.hint_erase)).assertIsDisplayed()

        press(Key.Back)

        composeRule.onNodeWithText(str(R.string.hint_erase)).assertDoesNotExist()
        composeRule.onNodeWithText("Back").assertDoesNotExist()
        // The empty face has nothing to save: no Save hint, and OK is a no-op
        // that leaves the editor open rather than popping with a silent save.
        composeRule.onNodeWithText(str(R.string.hint_save)).assertDoesNotExist()
        composeRule.onNodeWithText(str(R.string.hint_repeat)).assertIsDisplayed()
        press(Key.DirectionCenter)
        composeRule.onNodeWithText(str(R.string.alarm_new_title)).assertIsDisplayed()
        assertTrue("OK on the empty face must not save", dao.rows.value.isEmpty())

        // A typed 0 makes 00:00 a real entry, so Save returns and stores it.
        press(Key.Zero)
        composeRule.onNodeWithText(str(R.string.hint_save)).assertIsDisplayed()
        press(Key.DirectionCenter)
        val saved = dao.rows.value.single()
        assertEquals(0, saved.hour)
        assertEquals(0, saved.minute)
    }

    @Test
    fun `the first digit pressed on a new alarm replaces the seeded 07 00 instead of being rejected`() {
        setEditScreen(alarmId = null)

        // The 07:00 is a displayed seed, not typed input: it sits on the face
        // until a key is pressed, and then the first digit starts a fresh entry
        // instead of being swallowed by the four-digit cap.
        composeRule.onNodeWithText("07:00").assertIsDisplayed()

        press(Key.Five)
        composeRule.onNodeWithText("0:05").assertIsDisplayed()
        composeRule.onNodeWithText("07:00").assertDoesNotExist()

        press(Key.DirectionCenter) // OK saves the typed entry, not the default
        val saved = dao.rows.value.single()
        assertEquals(0, saved.hour)
        assertEquals(5, saved.minute)
    }

    @Test
    fun `Back on the seeded 07 00 clears it in one press instead of jumping to 1 10`() {
        setEditScreen(alarmId = null)

        // The 07:00 is a displayed seed, not typed input: one Back clears the
        // whole face to the empty entry (0:00). Dropping a single digit would
        // leave 070, whose 70 minutes carry to the surprising 1:10.
        press(Key.Back)
        composeRule.onNodeWithText("1:10").assertDoesNotExist()
        composeRule.onNodeWithText("0:00").assertIsDisplayed()

        // From the cleared face the typed entry is ordinary: Five reads 0:05
        // and OK saves it as 00:05.
        press(Key.Five)
        composeRule.onNodeWithText("0:05").assertIsDisplayed()

        press(Key.DirectionCenter) // OK saves
        val saved = dao.rows.value.single()
        assertEquals(0, saved.hour)
        assertEquals(5, saved.minute)
    }

    @Test
    fun `the editor holds keypad focus so the digits below reach it`() {
        setEditScreen(alarmId = null)

        // The screen owns the keypad: its column must be the focused node, or
        // every digit would fall through to the launcher behind it.
        composeRule.onNode(isFocusable() and androidx.compose.ui.test.isFocused())
            .assertIsFocused()
    }

    @Test
    fun `an existing alarm opens with the stored time and repeat`() {
        dao.rows.value = listOf(alarm("night", 22, 15, Repeat.WEEKDAYS, enabled = true))
        setEditScreen(alarmId = "night")

        composeRule.waitUntilAtLeastOneExists(hasText("22:15"), timeoutMillis = 5_000)
        composeRule.onNodeWithText(str(R.string.alarm_edit_title)).assertIsDisplayed()
        composeRule.onNodeWithText("22:15").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.repeat_weekdays)).assertIsDisplayed()
        // The new-alarm defaults must not survive an edit of a stored alarm.
        composeRule.onNodeWithText(str(R.string.repeat_once)).assertDoesNotExist()
        composeRule.onNodeWithText("07:00").assertDoesNotExist()
    }

    @Test
    fun `typing over the erased default and OK saves the alarm`() {
        setEditScreen(alarmId = null)

        // Back clears the seeded 07:00 in one press; the empty entry is where
        // fresh digits start.
        press(Key.Back)
        composeRule.onNodeWithText("0:00").assertIsDisplayed()
        press(listOf(Key.One, Key.Two, Key.Three, Key.Zero))
        composeRule.onNodeWithText("12:30").assertIsDisplayed()

        press(Key.DirectionCenter) // OK saves

        val saved = dao.rows.value.single()
        assertEquals(12, saved.hour)
        assertEquals(30, saved.minute)
        assertEquals(Repeat.ONCE.name, saved.repeat)
        assertTrue("a new alarm is stored enabled", saved.enabled)
    }

    @Test
    fun `Left and Right cycle the repeat label in both directions`() {
        setEditScreen(alarmId = null)

        press(Key.DirectionLeft) // Once → Weekends (wrap)
        composeRule.onNodeWithText(str(R.string.repeat_weekends)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.repeat_once)).assertDoesNotExist()

        press(Key.DirectionRight) // Weekends → Once (wrap)
        composeRule.onNodeWithText(str(R.string.repeat_once)).assertIsDisplayed()

        press(Key.DirectionRight) // Once → Daily
        composeRule.onNodeWithText(str(R.string.repeat_daily)).assertIsDisplayed()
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

    @Test
    fun `digits past the four-digit cap are rejected so the face stays a valid time`() {
        setEditScreen(alarmId = null)

        press(Key.Back) // clear the 07:00 default in one press
        // 1,2,3,4 fills the four-digit cap; the fifth is refused, so the face
        // stays 12:34 instead of drifting to a five-digit time.
        press(listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five))
        composeRule.onNodeWithText("12:34").assertIsDisplayed()

        press(Key.DirectionCenter) // OK saves exactly those four digits
        val saved = dao.rows.value.single()
        assertEquals(12, saved.hour)
        assertEquals(34, saved.minute)
    }
}
