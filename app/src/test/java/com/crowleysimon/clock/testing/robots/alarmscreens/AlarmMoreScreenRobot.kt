package com.crowleysimon.clock.testing.robots.alarmscreens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.screens.alarm.AlarmMoreScreen
import com.crowleysimon.clock.ui.theme.ClockTheme

/** Navigation and confirmation operations for one alarm's `*` menu. */
class AlarmMoreScreenRobot(
    driver: ScreenTestHarness,
) : AlarmRobot(driver) {
    override val navigator = Navigator()

    fun show(alarmId: String = "morning") {
        driver.setContent {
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
        waitForIdle()
    }

    fun seedMorning() {
        dao.rows.value = listOf(
            alarm("morning", 7, 30, Repeat.DAILY, enabled = true),
        )
    }

    fun focusDelete() = nativeKey(Key.DirectionDown)

    fun chooseFocusedAction() = nativeKey(Key.DirectionCenter)

    fun confirmDelete() {
        clickText(string(R.string.alarm_delete_confirm))
        waitForIdle()
    }
}
