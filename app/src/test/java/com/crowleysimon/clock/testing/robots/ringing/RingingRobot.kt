package com.crowleysimon.clock.testing.robots.ringing

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import com.crowleysimon.clock.service.ClockService
import com.crowleysimon.clock.testing.dispatchHeldKey
import com.crowleysimon.clock.testing.dispatchKey
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.ScreenRobot
import com.crowleysimon.clock.ui.screens.ringing.RingingActivity
import java.time.Duration
import java.util.concurrent.TimeUnit
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowLooper

/** Main-activity ringing mechanics, retaining the original scheduler and frame timing. */
open class RingingRobot(app: ClockAppRobot) : ScreenRobot<ClockAppRobot>(app) {
    fun pump(millis: Long = 50) {
        shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS)
        advanceTimeBy(millis)
        waitForIdle()
    }

    fun settle(frames: Int = 8) {
        repeat(frames) { pump() }
    }

    fun pumpUntil(timeoutMillis: Long = 10_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < deadline) {
            pump()
            ShadowLooper.idleMainLooper()
            Thread.sleep(5)
        }
        return condition()
    }

    fun present(text: String, substring: Boolean = false): Boolean = textExists(text, substring)

    fun clearNextStartedActivities() {
        shadowOf(driver.activity).clearNextStartedActivities()
    }

    fun nextStartedActivity(): Intent? = shadowOf(driver.activity).nextStartedActivity

    /** Brings the real service up; intent delivery remains explicit in each service test. */
    fun startClockService(context: Context): ClockService {
        val intent = Intent(context, ClockService::class.java)
        return Robolectric.buildService(ClockService::class.java, intent).create().get()
    }

    /** Brings the separate real ringing host up, as the full-screen intent does. */
    fun launchRingingFace(): RingingActivityRobot = RingingActivityRobot.launch()
}

/** The foreground launch's original Compose wait, including both scheduler operations. */
class ForegroundRingingRobot(app: ClockAppRobot) : RingingRobot(app) {
    fun startTimerOnUiThread(action: () -> Unit) {
        runOnUiThread(action)
    }

    fun awaitRinging(condition: () -> Boolean) {
        waitUntil(timeoutMillis = 10_000) {
            ShadowLooper.idleMainLooper()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
            condition()
        }
    }
}

/**
 * Owns the real external ringing activity controller. This is deliberately not a
 * second MainActivity or a fake Compose host: keys reach RingingActivity directly.
 */
class RingingActivityRobot private constructor(
    private val controller: ActivityController<RingingActivity>,
) {
    val activity: RingingActivity get() = controller.get()
    val isFinishing: Boolean get() = activity.isFinishing

    /** The original direct key press, including its independent UP event timestamps. */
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

    fun destroy() {
        controller.pause().stop().destroy()
    }

    companion object {
        fun launch(): RingingActivityRobot = RingingActivityRobot(
            Robolectric.buildActivity(RingingActivity::class.java).setup(),
        )
    }
}
