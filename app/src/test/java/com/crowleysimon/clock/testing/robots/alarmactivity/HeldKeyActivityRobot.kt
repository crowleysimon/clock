package com.crowleysimon.clock.testing.robots.alarmactivity

import android.view.KeyEvent
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import org.junit.Assert.assertTrue

/** Real held-key input with the held-flow suite's original frame boundaries. */
class HeldKeyActivityRobot(
    driver: ClockAppRobot,
) : AlarmActivityRobot(driver) {
    /** The held-key suite intentionally settles for ten frames after every ordinary press. */
    fun press(keyCode: Int) {
        runOnUiThread { driver.dispatchHardware(keyCode, 0) }
        settle()
    }

    /** Returns the native dispatch result and performs only the original waitForIdle. */
    fun keyConsumed(keyCode: Int, repeatCount: Int = 0): Boolean {
        val consumed = runOnUiThread { driver.dispatchHardware(keyCode, repeatCount) }
        waitForIdle()
        return consumed
    }

    /** DOWN(0), DOWN(1)...DOWN(repeats), then one UP(repeats), with a pump after every event. */
    fun hold(keyCode: Int, repeats: Int = 3) {
        driver.dispatchHeld(keyCode, repeats) { pump() }
    }

    fun openSeededAlarmsTab() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(
            "the alarms tab is showing",
            pumpUntil { shows("Alarms") && shows("06:00", substring = true) },
        )
        settle()
    }

    /**
     * Reads the selected row through the visible More subtitle, then backs out once.
     * The two-space ScreenHeader prefix requires substring matching.
     */
    fun focusedAlarmTime(): String {
        press(KeyEvent.KEYCODE_STAR)
        val time = listOf("06:00", "08:00", "12:00", "20:00")
            .firstOrNull { shows(it, substring = true) }
        press(KeyEvent.KEYCODE_BACK)
        return time ?: error("no alarm time subtitle in the More menu")
    }
}
