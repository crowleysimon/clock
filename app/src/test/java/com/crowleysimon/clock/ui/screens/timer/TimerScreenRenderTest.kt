package com.crowleysimon.clock.ui.screens.timer

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.testing.robots.timerscreens.TimerScreenRobot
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
 * The Timers tab composable rendered on its own (the tab-level
 * [TimerScreenTest] drives it through ClockRoot): the "New timer" row, the
 * running rows with their countdown derived from the injected clock, the
 * cancel confirmation and the open/set-timer hint bar.
 */
@RunWith(RobolectricTestRunner::class)
class TimerScreenRenderTest {
    @get:Rule
    val composeRule = TimerScreenRobot()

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

    private fun setTimersScreen() {
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    TimerScreen(connection = connection, navigator = navigator)
                }
            }
        }
        composeRule.awaitAnyText(str(R.string.timer_new_row))
    }

    private fun press(keys: List<Key>) = composeRule.press(keys)

    private fun press(key: Key) = press(listOf(key))

    @Test
    fun `an empty tab shows only the new-timer row and its hints`() {
        setTimersScreen()

        composeRule.assertTagExists("timers-tab")
        composeRule.assertTextDisplayed(str(R.string.timer_new_row))
        composeRule.assertTextDisplayed(str(R.string.hint_new_timer))
        composeRule.assertTextDisplayed(str(R.string.hint_settings))
        composeRule.assertTextAbsent("OK")
        composeRule.assertTextAbsent("◀▶")
        assertTrue(machine.timers.value.isEmpty())
    }

    @Test
    fun `a running row counts down from the injected clock`() {
        machine.startTimer(90_000) // 1:30 from now (1_000)
        setTimersScreen()

        composeRule.assertTextDisplayed("1 Timer · 1:30")
        composeRule.runOnIdle { clock.nowMillis = 31_000 } // 30s elapsed

        composeRule.awaitAnyText("1 Timer · 1:00")
        composeRule.assertTextDisplayed("1 Timer · 1:00")
        composeRule.assertTextAbsent("1 Timer · 1:30")
    }

    @Test
    fun `several timers each get a row below the new-timer row`() {
        machine.startTimer(60_000)
        machine.startTimer(30_000)
        setTimersScreen()

        composeRule.assertTextDisplayed("1 Timer · 1:00")
        composeRule.assertTextDisplayed("2 Timer · 0:30")
        assertEquals(2, machine.timers.value.size)
    }

    @Test
    fun `OK on the new-timer row pushes the entry`() {
        setTimersScreen()

        press(Key.DirectionCenter)

        composeRule.runOnIdle { assertEquals(Screen.TimerEntry, navigator.current) }
    }

    @Test
    fun `OK on a running row asks to cancel and confirming removes it`() {
        machine.startTimer(60_000)
        setTimersScreen()

        press(listOf(Key.DirectionDown, Key.DirectionCenter))

        composeRule.assertTextDisplayed(str(R.string.timer_cancel_title))
        composeRule.assertTextDisplayed(str(R.string.timer_cancel_message))
        composeRule.clickText(str(R.string.timer_cancel_confirm))
        composeRule.waitForIdle()

        composeRule.assertTextAbsent("1 Timer · 1:00")
        assertTrue(machine.timers.value.isEmpty())
    }

    @Test
    fun `dismissing the cancel dialog leaves the timer running`() {
        machine.startTimer(60_000)
        setTimersScreen()

        press(listOf(Key.DirectionDown, Key.DirectionCenter))
        composeRule.dismissCancelDialog(str(R.string.common_cancel))
        composeRule.waitForIdle()

        composeRule.assertTextDisplayed("1 Timer · 1:00")
        assertEquals(1, machine.timers.value.size)
    }

    /**
     * Home hands this tab `Modifier.weight(1f)`, so the tab must pass it to
     * its root: that is what fills the slot above its own HintBar. A content
     * composable that swallows the modifier leaves its parent Column with no
     * weighted child, squeezing the following composable to zero height and
     * floating the bar above dead space (the Settings 20eae2d defect class,
     * Qin F22Pro 2026-10-04). The marker must stay visible *and* land on the
     * root bottom; `assertIsDisplayed` is what catches the swallowed-weight
     * mutation, because a zero-height marker still reports `gap == 0`.
     */
    @Test
    fun theContentFillsItsWeightedSlotSoAFollowingBarPinsToTheBottom() {
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    Column(modifier = Modifier.fillMaxSize()) {
                        TimerScreen(
                            connection = connection,
                            navigator = navigator,
                            modifier = Modifier.weight(1f),
                        )
                        Text("bar", modifier = Modifier.testTag("bar"))
                    }
                }
            }
        }
        composeRule.awaitAnyText(str(R.string.timer_new_row))

        composeRule.assertFollowingBarPinnedToBottom()
    }
}
