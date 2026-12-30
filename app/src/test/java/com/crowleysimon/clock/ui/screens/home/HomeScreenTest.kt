package com.crowleysimon.clock.ui.screens.home

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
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
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.theme.ClockTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Home shell rendered on its own: the app title, the three tab labels with
 * the selected one marked, Left/Right cycling with wrap, and each tab's own
 * content actually replacing the last.
 */
@RunWith(RobolectricTestRunner::class)
class HomeScreenTest {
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
    private val controller = AppController(navigator)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context().getString(id)

    private fun setHome() {
        dao.rows.value = listOf(
            AlarmEntity(
                id = "morning",
                hour = 7,
                minute = 30,
                repeat = Repeat.DAILY.name,
                enabled = true,
                createdAt = 0L,
                updatedAt = 0L,
            ),
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    HomeScreen(
                        navigator = navigator,
                        controller = controller,
                        connection = connection,
                    )
                }
            }
        }
        composeRule.waitUntilAtLeastOneExists(hasText(str(R.string.tab_timers)), timeoutMillis = 5_000)
    }

    private fun press(keys: List<Key>) {
        keys.forEach { key ->
            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
    }

    private fun press(key: Key) = press(listOf(key))

    private fun assertTabSelected(title: String) {
        composeRule.onNode(hasText(title) and isSelected()).assertExists()
    }

    @Test
    fun `home opens on the Timers tab with the app title above the tab bar`() {
        setHome()

        composeRule.onNodeWithText(str(R.string.app_name)).assertIsDisplayed()
        assertTabSelected(str(R.string.tab_timers))
        // The Timers tab is the one showing: open-canvas empty state is on screen.
        composeRule.onNodeWithText(str(R.string.home_empty)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.timers_empty_hint)).assertIsDisplayed()
    }

    @Test
    fun `the selected tab is the only one marked selected`() {
        setHome()

        // Exactly one tab carries the selected state; the other two do not.
        assertTabSelected(str(R.string.tab_timers))
        composeRule.onNodeWithText(str(R.string.tab_alarms)).assertIsNotSelected()
        composeRule.onNodeWithText(str(R.string.tab_stopwatch)).assertIsNotSelected()
    }

    @Test
    fun `Right cycles to Alarms then Stopwatch and wraps back to Timers`() {
        setHome()

        press(Key.DirectionRight)
        assertTabSelected(str(R.string.tab_alarms))
        composeRule.onNodeWithText(str(R.string.tab_timers)).assertIsNotSelected()

        press(Key.DirectionRight)
        assertTabSelected(str(R.string.tab_stopwatch))

        press(Key.DirectionRight)
        assertTabSelected(str(R.string.tab_timers))
    }

    @Test
    fun `Left from the first tab wraps to the last`() {
        setHome()

        press(Key.DirectionLeft)

        assertTabSelected(str(R.string.tab_stopwatch))
        composeRule.onNodeWithTag("stopwatch-elapsed").assertExists()
    }

    @Test
    fun `each tab renders its own content`() {
        setHome()

        composeRule.onNodeWithText(str(R.string.home_empty)).assertIsDisplayed()

        press(Key.DirectionRight)
        composeRule.waitUntilAtLeastOneExists(hasText("07:30 Daily", substring = true), timeoutMillis = 5_000)
        composeRule.onNodeWithText("07:30 Daily", substring = true).assertIsDisplayed()
        // The timers tab's empty state is gone now that the alarms tab is showing.
        composeRule.onNodeWithText(str(R.string.home_empty)).assertDoesNotExist()

        press(Key.DirectionRight)
        composeRule.waitUntilAtLeastOneExists(hasTestTag("stopwatch-elapsed"), timeoutMillis = 5_000)
        composeRule.onNodeWithText("07:30 Daily", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the home hint bars advertise only non-obvious shortcuts`() {
        setHome()

        // Timers: Call and `*` are non-obvious; OK and ◀▶ Tabs are omitted.
        composeRule.onNodeWithText(str(R.string.hint_new_timer)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.hint_settings)).assertIsDisplayed()
        composeRule.onNodeWithText("OK").assertDoesNotExist()
        composeRule.onNodeWithText("◀▶").assertDoesNotExist()

        // Stopwatch: `*` Settings stays; 1-3 are already printed as Keycaps on rows.
        press(listOf(Key.DirectionRight, Key.DirectionRight))
        composeRule.waitUntilAtLeastOneExists(hasTestTag("stopwatch-elapsed"), timeoutMillis = 5_000)
        composeRule.onNodeWithText(str(R.string.hint_settings)).assertIsDisplayed()
        composeRule.onNodeWithText("1-3").assertDoesNotExist()
        composeRule.onNodeWithText("OK").assertDoesNotExist()
        composeRule.onNodeWithText("◀▶").assertDoesNotExist()
    }
}
