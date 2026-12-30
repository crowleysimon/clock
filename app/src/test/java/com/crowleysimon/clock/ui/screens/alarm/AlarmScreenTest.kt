package com.crowleysimon.clock.ui.screens.alarm

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/**
 * Wave 3 UI contract: the Alarms tab (rows, OK toggle, More menu, new-alarm
 * Call), the hhmm editor (digits, Back-erase, repeat cycle, save) and the
 * Settings screen (snooze length, exact-alarm grant, hint bar, licences).
 */
@RunWith(RobolectricTestRunner::class)
class AlarmScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val clock = MutableClock(nowMillis = 1_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dao = FakeAlarmDao()
    private val settings = testSettingsStore(applicationContext(), scope)
    private val machine = ClockStateMachine(
        scope = scope,
        clock = clock,
        ringer = FakeRinger(),
        tickIntervalMs = 10,
        alarmRepository = AlarmRepository(dao, clock),
        settings = settings,
    )
    private val connection = ClockConnection(
        context = applicationContext(),
        machine = machine,
        launchService = { /* no service in UI tests */ },
    )
    private lateinit var navigator: Navigator
    private lateinit var controller: AppController

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun applicationContext(): Context =
        androidx.test.core.app.ApplicationProvider.getApplicationContext()

    private fun alarm(
        id: String,
        hour: Int,
        minute: Int,
        repeat: Repeat,
        enabled: Boolean,
    ) = AlarmEntity(
        id = id,
        hour = hour,
        minute = minute,
        repeat = repeat.name,
        enabled = enabled,
        createdAt = 0L,
        updatedAt = 0L,
    )

    private fun seedAlarms() {
        dao.rows.value = listOf(
            alarm("morning", 7, 30, Repeat.DAILY, enabled = true),
            alarm("night", 22, 15, Repeat.ONCE, enabled = false),
        )
    }

    /** Composes the real root; the Alarms tab arrives with one Right. */
    private fun setAlarmsTab() {
        navigator = Navigator()
        controller = AppController(navigator)
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    ClockRoot(
                        navigator = navigator,
                        controller = controller,
                        connection = connection,
                    )
                }
            }
        }
        composeRule.waitUntilAtLeastOneExists(hasTestTag("timers-tab"), timeoutMillis = 5_000)
        press(listOf(Key.DirectionRight))
        composeRule.waitUntilAtLeastOneExists(hasTestTag("alarms-tab"), timeoutMillis = 5_000)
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
    fun `the alarms tab lists rows with their repeat and enabled mark`() {
        seedAlarms()
        setAlarmsTab()

        composeRule.onNodeWithText("1 07:30 Daily ✓").assertIsDisplayed()
        composeRule.onNodeWithText("2 22:15 Today · Once").assertIsDisplayed()
        assertTabSelected("Alarms")
    }

    @Test
    fun `an empty alarms tab shows empty state guidance`() {
        setAlarmsTab()

        composeRule.onNodeWithText(
            applicationContext().getString(R.string.alarms_empty),
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            applicationContext().getString(R.string.alarms_empty_hint),
        ).assertIsDisplayed()
    }

    @Test
    fun `OK toggles an alarm enabled in the store`() {
        seedAlarms()
        setAlarmsTab()

        press(listOf(Key.DirectionCenter)) // the first row (07:30, enabled) → off

        assertTrue(
            pumpUntil { dao.rows.value.firstOrNull { it.id == "morning" }?.enabled == false },
        )
        composeRule.waitForIdle()
        composeRule.waitUntilAtLeastOneExists(hasText("07:30 Daily", substring = true), timeoutMillis = 5_000)
    }

    @Test
    fun `Call on the alarms tab opens a new-alarm editor showing the 07h00 default`() {
        setAlarmsTab()

        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Call)) }

        composeRule.waitUntilAtLeastOneExists(hasText("07:00"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("Once").assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals(Screen.AlarmEdit(alarmId = null), navigator.current)
        }
    }

    @Test
    fun `the editor clears the seeded 07 00 with one Back before popping`() {
        setAlarmsTab()
        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Call)) }
        composeRule.waitUntilAtLeastOneExists(hasText("07:00"), timeoutMillis = 5_000)

        // The seeded 07:00 was never typed: one Back clears the whole face to
        // the empty 0:00 instead of dropping a digit (070 would carry to the
        // surprising 1:10). Only an already-empty entry pops.
        press(listOf(Key.Back))
        composeRule.onNodeWithText("0:00").assertIsDisplayed()
        composeRule.onNodeWithText("1:10").assertDoesNotExist()
        press(listOf(Key.Back)) // empty → pops
        composeRule.runOnIdle { assertEquals(Screen.Home, navigator.current) }
    }

    @Test
    fun `the editor cycles the repeat and OK saves and pops`() {
        setAlarmsTab()
        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Call)) }
        composeRule.waitUntilAtLeastOneExists(hasText("07:00"), timeoutMillis = 5_000)

        press(listOf(Key.DirectionRight)) // Once → Daily
        composeRule.onNodeWithText("Daily").assertIsDisplayed()
        press(listOf(Key.DirectionCenter)) // save

        composeRule.runOnIdle { assertEquals(Screen.Home, navigator.current) }
        assertTrue(
            pumpUntil {
                dao.rows.value.any {
                    it.hour == 7 && it.minute == 0 && it.repeat == Repeat.DAILY.name && it.enabled
                }
            },
        )
    }

    @Test
    fun `Star opens the alarm's More menu and Edit pushes the editor with the stored time`() {
        seedAlarms()
        setAlarmsTab()

        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }

        composeRule.waitUntilAtLeastOneExists(hasText("Alarm options"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("1 Edit").assertIsDisplayed()
        press(listOf(Key.DirectionCenter)) // Edit

        composeRule.waitUntilAtLeastOneExists(hasText("07:30"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("Daily").assertIsDisplayed()
        composeRule.runOnIdle {
            assertEquals(Screen.AlarmEdit(alarmId = "morning"), navigator.current)
        }
    }

    @Test
    fun `delete from the More menu asks to confirm and removes the alarm`() {
        seedAlarms()
        setAlarmsTab()
        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }
        composeRule.waitUntilAtLeastOneExists(hasText("Alarm options"), timeoutMillis = 5_000)

        press(listOf(Key.DirectionDown)) // focus Delete
        press(listOf(Key.DirectionCenter)) // open the dialog
        composeRule.onNodeWithText("Delete alarm?").assertIsDisplayed()
        composeRule.onNodeWithText("Delete alarm").performClick()
        composeRule.waitForIdle()

        assertTrue(pumpUntil { dao.rows.value.none { it.id == "morning" } })
        composeRule.runOnIdle { assertEquals(Screen.Home, navigator.current) }
    }

    @Test
    fun `Star from the timers tab pushes settings with its rows`() {
        navigator = Navigator()
        controller = AppController(navigator)
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    ClockRoot(
                        navigator = navigator,
                        controller = controller,
                        connection = connection,
                    )
                }
            }
        }
        composeRule.waitUntilAtLeastOneExists(hasTestTag("timers-tab"), timeoutMillis = 5_000)

        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }

        // The Timers bar itself advertises `* Settings`, so wait on the
        // Settings screen's own first row rather than the word "Settings".
        composeRule.waitUntilAtLeastOneExists(hasText("Snooze length", substring = true), timeoutMillis = 5_000)
        composeRule.runOnIdle { assertEquals(Screen.Settings, navigator.current) }
        composeRule.onNodeWithText("Snooze length: 5 minutes", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Exact alarms: Denied", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Hint bar: Default", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Licences", substring = true).assertIsDisplayed()
    }

    @Test
    fun `the settings rows adjust with left and right and wrap`() {
        navigator = Navigator()
        controller = AppController(navigator)
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    ClockRoot(
                        navigator = navigator,
                        controller = controller,
                        connection = connection,
                    )
                }
            }
        }
        composeRule.waitUntilAtLeastOneExists(hasTestTag("timers-tab"), timeoutMillis = 5_000)
        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }
        composeRule.waitUntilAtLeastOneExists(hasText("Snooze length", substring = true), timeoutMillis = 5_000)

        press(listOf(Key.DirectionDown)) // row 2: snooze
        press(listOf(Key.DirectionRight)) // snooze 5 → 10
        composeRule.waitUntilAtLeastOneExists(hasText("10 minutes", substring = true), timeoutMillis = 5_000)
        press(listOf(Key.DirectionRight, Key.DirectionRight)) // 10 → 15 → wrap 5
        composeRule.waitUntilAtLeastOneExists(hasText("5 minutes", substring = true), timeoutMillis = 5_000)
    }

    @Test
    fun `the hint-bar settings row cycles its style`() {
        navigator = Navigator()
        controller = AppController(navigator)
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    ClockRoot(
                        navigator = navigator,
                        controller = controller,
                        connection = connection,
                    )
                }
            }
        }
        composeRule.waitUntilAtLeastOneExists(hasTestTag("timers-tab"), timeoutMillis = 5_000)
        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }
        composeRule.waitUntilAtLeastOneExists(hasText("Snooze length", substring = true), timeoutMillis = 5_000)

        press(listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionDown)) // focus the hint bar row
        press(listOf(Key.DirectionRight)) // Default → Compact

        composeRule.waitUntilAtLeastOneExists(hasText("Hint bar: Compact", substring = true), timeoutMillis = 5_000)
    }

    @Test
    fun `OK on the licences row pushes the licences screen`() {
        navigator = Navigator()
        controller = AppController(navigator)
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    ClockRoot(
                        navigator = navigator,
                        controller = controller,
                        connection = connection,
                    )
                }
            }
        }
        composeRule.waitUntilAtLeastOneExists(hasTestTag("timers-tab"), timeoutMillis = 5_000)
        composeRule.runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }
        composeRule.waitUntilAtLeastOneExists(hasText("Snooze length", substring = true), timeoutMillis = 5_000)

        press(
            listOf(
                Key.DirectionDown,
                Key.DirectionDown,
                Key.DirectionDown,
                Key.DirectionDown,
                Key.DirectionDown,
                Key.DirectionDown,
            ),
        ) // licences row (notifications + full-screen rows land before it)
        press(listOf(Key.DirectionCenter))

        composeRule.runOnIdle { assertEquals(Screen.Licences, navigator.current) }
        composeRule.onNodeWithText("Licences").assertIsDisplayed()
    }

    private fun pumpUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            composeRule.waitForIdle()
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        return condition()
    }
}
