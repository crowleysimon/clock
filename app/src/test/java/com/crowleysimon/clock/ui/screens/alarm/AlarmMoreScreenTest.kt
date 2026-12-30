package com.crowleysimon.clock.ui.screens.alarm

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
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

/**
 * The alarm `*` menu rendered on its own: the header carries the alarm's time,
 * the two numbered actions start on Edit, Down reaches Delete, OK opens the
 * confirm dialog and confirming removes the alarm from the store.
 */
@RunWith(RobolectricTestRunner::class)
class AlarmMoreScreenTest {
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

    private fun setMoreScreen(alarmId: String = "morning") {
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    AlarmMoreScreen(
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

    private fun seedMorning() {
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
    }

    @Test
    fun `the menu header names the alarm and both actions are numbered`() {
        seedMorning()
        setMoreScreen()

        composeRule.onNodeWithText(str(R.string.alarm_options_title)).assertIsDisplayed()
        // The subtitle is the alarm's own time — the only clue which alarm the
        // menu is acting on.
        composeRule.onNodeWithText("07:30", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("1 ${str(R.string.alarm_more_edit)}").assertIsDisplayed()
        composeRule.onNodeWithText("2 ${str(R.string.alarm_more_delete)}").assertIsDisplayed()
        composeRule.onNodeWithTag("hint-bar").assertDoesNotExist()
    }

    @Test
    fun `OK on the focused Edit pushes the editor for this alarm`() {
        seedMorning()
        setMoreScreen()

        press(Key.DirectionCenter) // Edit is row 1

        composeRule.runOnIdle {
            assertEquals(Screen.AlarmEdit(alarmId = "morning"), navigator.current)
        }
        assertTrue("Edit must not delete the alarm", dao.rows.value.isNotEmpty())
    }

    @Test
    fun `Down then OK opens the delete confirmation`() {
        seedMorning()
        setMoreScreen()

        press(Key.DirectionDown) // focus Delete
        press(Key.DirectionCenter)

        composeRule.onNodeWithText(str(R.string.alarm_delete_title)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.alarm_delete_message)).assertIsDisplayed()
        // Still here: confirming is a separate step.
        assertTrue(dao.rows.value.any { it.id == "morning" })
    }

    @Test
    fun `confirming the delete removes the alarm and leaves the menu`() {
        seedMorning()
        setMoreScreen()

        press(listOf(Key.DirectionDown, Key.DirectionCenter))
        composeRule.onNodeWithText(str(R.string.alarm_delete_confirm)).performClick()
        composeRule.waitForIdle()

        assertTrue(dao.rows.value.none { it.id == "morning" })
        composeRule.runOnIdle { assertEquals(Screen.Home, navigator.current) }
    }

    @Test
    fun `a menu for an unknown alarm still renders without a time subtitle`() {
        setMoreScreen(alarmId = "missing")

        composeRule.onNodeWithText(str(R.string.alarm_options_title)).assertIsDisplayed()
        composeRule.onNodeWithText("1 ${str(R.string.alarm_more_edit)}").assertIsDisplayed()
        composeRule.onNodeWithText("07:30", substring = true).assertDoesNotExist()
    }
}
