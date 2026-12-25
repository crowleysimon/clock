package com.crowleysimon.clock.testing.robots.alarmscreens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.ui.ClockRoot
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.HardwareKey
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.theme.ClockTheme
import org.junit.Assert.assertTrue

/** End-to-end navigation through the real root, retaining the original native-key boundaries. */
class AlarmRootScreenRobot(
    driver: ScreenTestHarness,
) : AlarmRobot(driver) {
    override lateinit var navigator: Navigator
    private lateinit var controller: AppController

    fun showTimers() {
        navigator = Navigator()
        controller = AppController(navigator)
        setRootContent()
        awaitAnyText("New timer")
    }

    /** Composes the real root; the Alarms tab arrives with one Right. */
    fun showAlarms() {
        navigator = Navigator()
        controller = AppController(navigator)
        setRootContent()
        awaitAnyText("New timer")
        nativeKey(Key.DirectionRight)
        awaitTag("alarms-tab")
    }

    fun seedAlarms() {
        dao.rows.value = listOf(
            alarm("morning", 7, 30, Repeat.DAILY, enabled = true),
            alarm("night", 22, 15, Repeat.ONCE, enabled = false),
        )
    }

    fun toggleFocusedAlarm() = nativeKey(Key.DirectionCenter)

    fun openNewAlarmEditor() {
        runOnIdle { assertTrue(controller.handleKey(HardwareKey.Call)) }
    }

    fun clearTime() = nativeKey(Key.Back)

    fun leaveEmptyEditor() = nativeKey(Key.Back)

    fun toggleRepeat() = nativeKey(Key.DirectionRight)

    fun save() = nativeKey(Key.DirectionCenter)

    fun openMoreMenu() {
        runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }
    }

    fun focusDelete() = nativeKey(Key.DirectionDown)

    fun chooseFocusedAction() = nativeKey(Key.DirectionCenter)

    fun confirmDelete() {
        clickText("Delete alarm")
        waitForIdle()
    }

    fun openTimerSettings() {
        runOnIdle { assertTrue(controller.handleKey(HardwareKey.Star)) }
    }

    fun focusNextRows(count: Int) = nativeKeys(List(count) { Key.DirectionDown })

    fun adjustSelectedSetting() = nativeKey(Key.DirectionRight)

    fun assertTabSelected(title: String) = assertSelectedTabExists(title)

    private fun setRootContent() {
        driver.setContent {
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
    }
}
