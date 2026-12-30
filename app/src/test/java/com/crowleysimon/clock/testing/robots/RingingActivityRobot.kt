package com.crowleysimon.clock.testing.robots

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.crowleysimon.clock.R
import com.crowleysimon.clock.testing.dispatchHeldKey
import com.crowleysimon.clock.testing.dispatchKey
import com.crowleysimon.clock.ui.screens.ringing.RingingActivity
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController

/**
 * Single Layer-4 robot owning the real [RingingActivity] controller.
 *
 * Keys are dispatched straight to [RingingActivity]; when constructed with a
 * [ClockAppRobot], ringing-face text checks and hint taps reuse that rule.
 */
class RingingActivityRobot private constructor(
    private val controller: ActivityController<RingingActivity>,
    private val app: ClockAppRobot?,
) {
    val activity: RingingActivity get() = controller.get()
    val isFinishing: Boolean get() = activity.isFinishing

    /** Direct key press with independent UP event timestamps. */
    fun press(keyCode: Int) {
        dispatchDown(keyCode, repeatCount = 0)
        activity.dispatchKeyEvent(
            KeyEvent(
                SystemClock.uptimeMillis(),
                SystemClock.uptimeMillis(),
                KeyEvent.ACTION_UP,
                keyCode,
                0,
            ),
        )
    }

    /** A single DOWN, including auto-repeat delivery without an intervening UP. */
    fun dispatchDown(keyCode: Int, repeatCount: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        return activity.dispatchKeyEvent(
            KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, repeatCount),
        )
    }

    fun dispatchKey(keyCode: Int): Boolean = activity.dispatchKey(keyCode)

    fun dispatchHeldKey(keyCode: Int, repeats: Int = 3, betweenEvents: () -> Unit = {}) {
        activity.dispatchHeldKey(keyCode, repeats, betweenEvents)
    }

    fun showsTimerTitle(): Boolean =
        textPresent(host().string(R.string.ringing_timer_title))

    fun showsTimerLabel(): Boolean =
        textPresent(host().string(R.string.timer_row_label))

    fun showsAlarmLabel(): Boolean =
        textPresent(host().string(R.string.ringing_alarm_text))

    fun showsSnoozeHint(): Boolean =
        textPresent(host().string(R.string.ringing_action_snooze))

    fun awaitSnoozeHint(): Boolean =
        host().pumpUntil { showsSnoozeHint() }

    fun showsDismissHint(): Boolean =
        textPresent(host().string(R.string.ringing_action_dismiss))

    fun awaitDismissHint(): Boolean =
        host().pumpUntil { showsDismissHint() }

    fun showsAnyKeyHint(): Boolean =
        textPresent(host().string(R.string.ringing_any_key_dismiss))

    fun awaitAnyKeyHint(): Boolean =
        host().pumpUntil { showsAnyKeyHint() }

    fun awaitAlarmTime(time: String): Boolean =
        host().pumpUntil { textPresent(time) }

    fun tapSnooze() {
        val h = host()
        h.composeRule.onNodeWithText(h.string(R.string.ringing_action_snooze)).performClick()
        h.settle()
    }

    fun tapDismiss() {
        val h = host()
        h.composeRule.onNodeWithText(h.string(R.string.ringing_action_dismiss)).performClick()
        h.settle()
    }

    fun tapAnyKeyHint() {
        val h = host()
        h.composeRule.onNodeWithText(h.string(R.string.ringing_any_key_dismiss)).performClick()
        h.settle()
    }

    fun destroy() {
        controller.pause().stop().destroy()
    }

    private fun host(): ClockAppRobot =
        checkNotNull(app) { "Pass ClockAppRobot to RingingActivityRobot.launch(app) for UI assertions" }

    private fun textPresent(text: String, substring: Boolean = false): Boolean =
        host().composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    companion object {
        fun launch(app: ClockAppRobot? = null): RingingActivityRobot = RingingActivityRobot(
            Robolectric.buildActivity(RingingActivity::class.java).setup(),
            app,
        )
    }
}
