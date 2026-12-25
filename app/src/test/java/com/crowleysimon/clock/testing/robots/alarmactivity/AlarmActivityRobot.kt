package com.crowleysimon.clock.testing.robots.alarmactivity

import android.os.Looper
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isFocused
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.ScreenRobot
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf

/** Shared MainActivity mechanics; each flow keeps its own key timing below. */
abstract class AlarmActivityRobot(
    driver: ClockAppRobot,
) : ScreenRobot<ClockAppRobot>(driver) {
    fun pump(millis: Long = 50) {
        shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS)
        advanceTimeBy(millis)
        waitForIdle()
    }

    /** Polls real Room/scheduler state while allowing its background executor to run. */
    fun pumpUntil(timeoutMillis: Long = 10_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < deadline) {
            pump()
            Thread.sleep(5)
        }
        return condition()
    }

    fun settle(frames: Int = 10) {
        repeat(frames) { pump() }
    }

    fun shows(text: String, substring: Boolean = false): Boolean = textExists(text, substring)

    fun string(id: Int): String = driver.activity.getString(id)

    fun recreateActivity() = driver.recreateActivity()

    fun activityIsFinishing(): Boolean = driver.activity.isFinishing

    fun confirmDialog(confirmLabel: String) {
        clickText(confirmLabel)
        settle()
    }

    fun clickRepeatHint() = clickText("Repeat")

    fun assertHintBarAbsent() = assertTagAbsent("hint-bar")

    /** The same merged-tree, non-hidden zero-count assertion as the original flow. */
    fun assertNoTimeSubtitle() {
        driver.withCompose {
            onAllNodes(hasText(":", substring = true)).assertCountEquals(0)
        }
    }

    /**
     * The original selector requires exactly one focused AND focusable node.
     * Keep the original selector inside this screen robot rather than weakening the assertion
     * to a tag lookup or merely checking that some node is focused.
     */
    fun assertEditorOwnsKeypadFocus() {
        driver.withCompose {
            onNode(isFocusable() and isFocused()).assertIsFocused()
        }
    }
}

/** One real press per alarm-scheduling action, followed by the original single pump. */
class AlarmSchedulingRobot(
    driver: ClockAppRobot,
) : AlarmActivityRobot(driver) {
    fun press(keyCode: Int) {
        runOnUiThread { driver.dispatchHardware(keyCode, 0) }
        pump()
    }

    /** DOWN(0), DOWN(1)...DOWN(repeats), then one UP(repeats), with a pump after every event. */
    fun hold(keyCode: Int, repeats: Int = 3) {
        driver.dispatchHeld(keyCode, repeats) { pump() }
    }

    fun digitKey(digit: Int): Int = android.view.KeyEvent.KEYCODE_0 + digit

    /** Clears the untouched editor seed, then enters the requested hardware digits. */
    fun typeTime(vararg digits: Int) {
        press(android.view.KeyEvent.KEYCODE_BACK)
        assertTrue("the entry was cleared to 0:00", shows("0:00"))
        digits.forEach { press(digitKey(it)) }
    }

    fun openMoreFor(alarmId: String) {
        runOnUiThread {
            driver.activity.navigator.push(com.crowleysimon.clock.ui.nav.Screen.AlarmMore(alarmId = alarmId))
        }
    }
}
