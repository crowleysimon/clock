package com.crowleysimon.clock.ui.screens.settings

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.ThemeMode
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.testing.testSettingsStore
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.clock.ui.theme.ClockTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Settings screen rendered on its own: the seven numbered rows with their
 * live values, the theme/snooze/hint-bar rows adjusting with Right and wrapping,
 * and the Licences row pushing the read-only list.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val clock = MutableClock(nowMillis = 1_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val machine = ClockStateMachine(
        scope = scope,
        clock = clock,
        ringer = FakeRinger(),
        tickIntervalMs = 10,
        alarmRepository = FakeAlarmDao().let { dao -> AlarmRepository(dao, clock) },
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

    private fun setSettingsScreen() {
        navigator.push(Screen.Settings)
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    SettingsScreen(connection = connection, navigator = navigator)
                }
            }
        }
        composeRule.waitUntilAtLeastOneExists(hasText(str(R.string.settings_title)), timeoutMillis = 5_000)
    }

    private fun press(keys: List<Key>) {
        keys.forEach { key ->
            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
    }

    private fun press(key: Key) = press(listOf(key))

    @Test
    fun `every row is numbered and shows its live value`() {
        setSettingsScreen()

        composeRule.onNodeWithText(str(R.string.settings_title)).assertIsDisplayed()
        // Numbered 1..7 in display order — the digit shortcuts a user sees.
        composeRule.onNodeWithText("1 Theme: Auto", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("2 Snooze length: 5 minutes", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("3 Exact alarms: ", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("4 Notifications: ", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("5 Alarm full-screen: ", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("6 Hint bar: Default", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("7 ${str(R.string.settings_licences)}").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.hint_adjust)).assertIsDisplayed()
    }

    @Test
    fun theAdjustHintFollowsTheFocusedRowAndHidesDockOnActionRows() {
        setSettingsScreen()

        // Row 1 (theme) adjusts with Left/Right.
        composeRule.onNodeWithText(str(R.string.hint_adjust)).assertIsDisplayed()
        composeRule.onNodeWithText("OK").assertDoesNotExist()
        composeRule.onNodeWithText("Back").assertDoesNotExist()

        press(List(6) { Key.DirectionDown }) // row 7: Licences, an action row
        composeRule.onNodeWithText(str(R.string.hint_adjust)).assertDoesNotExist()
        composeRule.onNodeWithTag("hint-bar").assertDoesNotExist()

        press(Key.DirectionUp) // row 6: Hint bar adjusts
        composeRule.onNodeWithText(str(R.string.hint_adjust)).assertIsDisplayed()

        press(Key.DirectionUp) // row 5: Alarm full-screen, action-only
        composeRule.onNodeWithText(str(R.string.hint_adjust)).assertDoesNotExist()
        composeRule.onNodeWithTag("hint-bar").assertDoesNotExist()

        press(List(4) { Key.DirectionUp }) // back to row 1
        composeRule.onNodeWithText(str(R.string.hint_adjust)).assertIsDisplayed()
    }

    @Test
    fun `Right on the snooze row steps the length up and wraps after the top`() {
        setSettingsScreen()

        press(Key.DirectionDown) // row 2: snooze length
        press(Key.DirectionRight) // 5 → 10
        composeRule.waitUntilAtLeastOneExists(hasText("2 Snooze length: 10 minutes", substring = true), timeoutMillis = 5_000)
        assertEquals(10L, machine.snoozeMinutes.value)

        press(listOf(Key.DirectionRight, Key.DirectionRight)) // 10 → 15 → wrap 5
        composeRule.waitUntilAtLeastOneExists(hasText("2 Snooze length: 5 minutes", substring = true), timeoutMillis = 5_000)
        assertEquals(5L, machine.snoozeMinutes.value)
    }

    @Test
    fun `Left on the snooze row steps the length down and wraps at the shortest`() {
        setSettingsScreen()

        press(Key.DirectionDown) // row 2: snooze length
        press(Key.DirectionLeft) // 5 → 15 (wrap backwards through the cycle)

        composeRule.waitUntilAtLeastOneExists(hasText("2 Snooze length: 15 minutes", substring = true), timeoutMillis = 5_000)
        assertEquals(15L, machine.snoozeMinutes.value)

        press(Key.DirectionLeft) // 15 → 10
        composeRule.waitUntilAtLeastOneExists(hasText("2 Snooze length: 10 minutes", substring = true), timeoutMillis = 5_000)
        assertEquals(10L, machine.snoozeMinutes.value)
    }

    @Test
    fun `Right on the hint-bar row cycles its style through all three`() {
        setSettingsScreen()

        press(List(5) { Key.DirectionDown }) // focus the hint-bar row
        press(Key.DirectionRight)

        composeRule.waitUntilAtLeastOneExists(hasText("6 Hint bar: Compact", substring = true), timeoutMillis = 5_000)
        assertEquals(HintBarStyle.COMPACT, machine.hintBarStyle.value)

        press(Key.DirectionRight)
        composeRule.waitUntilAtLeastOneExists(hasText("6 Hint bar: Off", substring = true), timeoutMillis = 5_000)
        assertEquals(HintBarStyle.OFF, machine.hintBarStyle.value)

        press(Key.DirectionRight) // wraps back to the default
        composeRule.waitUntilAtLeastOneExists(hasText("6 Hint bar: Default", substring = true), timeoutMillis = 5_000)
        assertEquals(HintBarStyle.DEFAULT, machine.hintBarStyle.value)
    }

    @Test
    fun `Right on the theme row cycles auto light dark and wraps`() {
        setSettingsScreen()

        composeRule.onNodeWithText("1 Theme: Auto", substring = true).assertIsDisplayed()
        assertEquals(ThemeMode.SYSTEM, machine.themeMode.value)

        press(Key.DirectionRight)
        composeRule.waitUntilAtLeastOneExists(hasText("1 Theme: Light", substring = true), timeoutMillis = 5_000)
        assertEquals(ThemeMode.LIGHT, machine.themeMode.value)

        press(Key.DirectionRight)
        composeRule.waitUntilAtLeastOneExists(hasText("1 Theme: Dark", substring = true), timeoutMillis = 5_000)
        assertEquals(ThemeMode.DARK, machine.themeMode.value)

        press(Key.DirectionRight) // wraps back to auto
        composeRule.waitUntilAtLeastOneExists(hasText("1 Theme: Auto", substring = true), timeoutMillis = 5_000)
        assertEquals(ThemeMode.SYSTEM, machine.themeMode.value)
    }

    @Test
    fun `Right on a row with no adjust does nothing`() {
        setSettingsScreen()

        press(Key.DirectionDown) // row 2: snooze, adjustable
        press(listOf(Key.DirectionRight)) // snooze: 5 → 10
        press(Key.DirectionDown) // → exact alarms, action-only
        press(listOf(Key.DirectionRight, Key.DirectionRight, Key.DirectionRight))

        // The exact-alarm row has no adjust, so its value must not move…
        composeRule.onNodeWithText("3 Exact alarms: ", substring = true).assertIsDisplayed()
        // …and Right must not have leaked onto the next rows either.
        assertEquals(10L, machine.snoozeMinutes.value)
        assertEquals(ThemeMode.SYSTEM, machine.themeMode.value)
        assertEquals(HintBarStyle.DEFAULT, machine.hintBarStyle.value)
    }

    @Test
    fun `OK on the licences row pushes the licences screen`() {
        setSettingsScreen()

        press(List(6) { Key.DirectionDown }) // focus the licences row
        press(Key.DirectionCenter)

        composeRule.runOnIdle { assertEquals(Screen.Licences, navigator.current) }
    }

    @Test
    fun `overriding appearance shows Follow family row and activating it clears overrides`() {
        setSettingsScreen()

        composeRule.onNodeWithText(str(R.string.settings_follow_family), substring = true)
            .assertDoesNotExist()

        // Override theme (Auto -> Light)
        press(Key.DirectionRight)
        composeRule.waitUntil(timeoutMillis = 5_000) { machine.hasAppearanceOverride.value }

        // Move to row 8 (Follow family), confirm it appears, and press OK
        press(List(7) { Key.DirectionDown })
        composeRule.waitUntilAtLeastOneExists(
            hasText("8 ${str(R.string.settings_follow_family)}"),
            timeoutMillis = 5_000,
        )
        press(Key.DirectionCenter)

        composeRule.waitUntil(timeoutMillis = 5_000) { !machine.hasAppearanceOverride.value }
        composeRule.onNodeWithText(str(R.string.settings_follow_family), substring = true)
            .assertDoesNotExist()
        assertEquals(ThemeMode.SYSTEM, machine.themeMode.value)
    }

    @Test
    fun `OK on the theme row cycles auto light dark and wraps`() {
        setSettingsScreen()

        composeRule.onNodeWithText("1 Theme: Auto", substring = true).assertIsDisplayed()
        assertEquals(ThemeMode.SYSTEM, machine.themeMode.value)

        press(Key.DirectionCenter)
        composeRule.waitUntilAtLeastOneExists(hasText("1 Theme: Light", substring = true), timeoutMillis = 5_000)
        assertEquals(ThemeMode.LIGHT, machine.themeMode.value)

        press(Key.DirectionCenter)
        composeRule.waitUntilAtLeastOneExists(hasText("1 Theme: Dark", substring = true), timeoutMillis = 5_000)
        assertEquals(ThemeMode.DARK, machine.themeMode.value)

        press(Key.DirectionCenter)
        composeRule.waitUntilAtLeastOneExists(hasText("1 Theme: Auto", substring = true), timeoutMillis = 5_000)
        assertEquals(ThemeMode.SYSTEM, machine.themeMode.value)
    }

    @Test
    fun `digit shortcuts select adjustable rows without adjusting them`() {
        setSettingsScreen()

        // A digit only moves selection; a following Right adjusts exactly once.
        press(Key.One)
        composeRule.waitUntilAtLeastOneExists(hasText("1 Theme: Auto", substring = true), timeoutMillis = 5_000)
        assertEquals(ThemeMode.SYSTEM, machine.themeMode.value)
        press(Key.DirectionRight)
        composeRule.waitUntilAtLeastOneExists(hasText("1 Theme: Light", substring = true), timeoutMillis = 5_000)
        assertEquals(ThemeMode.LIGHT, machine.themeMode.value)

        press(Key.Two)
        composeRule.waitUntilAtLeastOneExists(hasText("2 Snooze length: 5 minutes", substring = true), timeoutMillis = 5_000)
        assertEquals(5L, machine.snoozeMinutes.value)
        press(Key.DirectionRight)
        composeRule.waitUntilAtLeastOneExists(hasText("2 Snooze length: 10 minutes", substring = true), timeoutMillis = 5_000)
        assertEquals(10L, machine.snoozeMinutes.value)

        press(Key.Six)
        composeRule.waitUntilAtLeastOneExists(hasText("6 Hint bar: Default", substring = true), timeoutMillis = 5_000)
        assertEquals(HintBarStyle.DEFAULT, machine.hintBarStyle.value)
        press(Key.DirectionRight)
        composeRule.waitUntilAtLeastOneExists(hasText("6 Hint bar: Compact", substring = true), timeoutMillis = 5_000)
        assertEquals(HintBarStyle.COMPACT, machine.hintBarStyle.value)
    }

    @Test
    fun `tapping adjustable rows cycles their values`() {
        setSettingsScreen()

        composeRule.onNodeWithText("1 Theme: Auto", substring = true).performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("1 Theme: Light", substring = true), timeoutMillis = 5_000)
        assertEquals(ThemeMode.LIGHT, machine.themeMode.value)

        composeRule.onNodeWithText("2 Snooze length: 5 minutes", substring = true).performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("2 Snooze length: 10 minutes", substring = true), timeoutMillis = 5_000)
        assertEquals(10L, machine.snoozeMinutes.value)

        composeRule.onNodeWithText("6 Hint bar: Default", substring = true).performClick()
        composeRule.waitUntilAtLeastOneExists(hasText("6 Hint bar: Compact", substring = true), timeoutMillis = 5_000)
        assertEquals(HintBarStyle.COMPACT, machine.hintBarStyle.value)
    }
}
