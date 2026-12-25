package com.crowleysimon.clock.testing.robots.alarmscreens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.HardwareKey
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.clock.ui.screens.alarm.AlarmTabScreen
import com.crowleysimon.clock.ui.theme.ClockTheme
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/** D-pad, hardware-key, seed, and geometry operations for the isolated Alarms tab. */
class AlarmTabScreenRobot(
    driver: ScreenTestHarness,
) : AlarmRobot(driver) {
    override val navigator = Navigator()
    private val controller = AppController(navigator)

    fun show() {
        driver.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    AlarmTabScreen(
                        connection = connection,
                        navigator = navigator,
                        controller = controller,
                    )
                }
            }
        }
        waitForIdle()
    }

    fun showWithFollowingBar() {
        driver.setContent {
            ClockTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    AlarmTabScreen(
                        connection = connection,
                        navigator = navigator,
                        controller = controller,
                        modifier = Modifier.weight(1f),
                    )
                    Text("bar", modifier = Modifier.testTag("bar"))
                }
            }
        }
        awaitAnyText(string(R.string.alarm_new_row))
    }

    fun seed() {
        dao.rows.value = listOf(
            alarm("morning", 7, 30, Repeat.DAILY, enabled = true),
            alarm("night", 22, 15, Repeat.ONCE, enabled = false),
        )
    }

    fun seedOneShotDays() {
        clock.nowMillis = ZonedDateTime.of(2026, 10, 17, 8, 40, 0, 0, ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        dao.rows.value = listOf(
            alarm("daily", 7, 0, Repeat.DAILY, enabled = true),
            alarm("missed", 7, 0, Repeat.ONCE, enabled = true),
            alarm("soon", 8, 45, Repeat.ONCE, enabled = true),
        )
    }

    fun toggleFocusedAlarm() = nativeKey(Key.DirectionCenter)

    fun activateFocusedRow() = nativeKey(Key.DirectionCenter)

    fun focusNewAlarmRow() = nativeKey(Key.DirectionUp)

    fun focusSecondAlarm() = nativeKey(Key.DirectionDown)

    fun selectAlarm(number: Int) = nativeDigit(number)

    fun openNewAlarmWithCall() {
        runOnIdle { assertTrue(controller.handleKey(HardwareKey.Call)) }
    }

    fun openMoreForFocusedAlarm() {
        runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }
    }

    fun openSettings() {
        runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }
    }

    fun assertNotNewAlarmEditor(message: String) {
        runOnIdle {
            assertFalse(
                message,
                navigator.current == Screen.AlarmEdit(alarmId = null),
            )
        }
    }

    fun assertHint(key: String, label: String) {
        val keyBounds = displayedClippedTextBounds(key)
        val labelBounds = displayedClippedTextBounds(label)
        assertTrue(
            "'$key' and '$label' must share a hint row",
            labelBounds.top < keyBounds.bottom && keyBounds.top < labelBounds.bottom,
        )
        assertTrue("'$label' must sit next to '$key'", labelBounds.left > keyBounds.left)
    }

    fun assertFollowingBarPinnedToBottom() {
        assertTagDisplayed("bar")
        val gap = clippedRootBounds().bottom - clippedTagBounds("bar").bottom
        assertTrue("the bar must pin to the root bottom (gap=$gap)", gap < 8.dp)
    }
}
