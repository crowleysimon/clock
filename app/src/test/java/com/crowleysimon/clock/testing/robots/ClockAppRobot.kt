package com.crowleysimon.clock.testing.robots

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.crowleysimon.clock.MainActivity
import com.crowleysimon.clock.service.ClockService
import com.crowleysimon.clock.testing.dispatchHeldKey
import com.crowleysimon.clock.testing.dispatchKey
import com.crowleysimon.clock.ui.nav.HomeTab
import com.crowleysimon.clock.ui.nav.Screen
import java.util.concurrent.TimeUnit
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/**
 * Single Layer-4 driver for the real [MainActivity] graph.
 *
 * Owns the Compose rule, looper/clock pumping, hardware key dispatch, and
 * activity/navigator lifecycle. Screen-specific interactions and queries live
 * on the per-screen robots backed by this driver.
 */
class ClockAppRobot(
    private val defaultSettleFrames: Int = 8,
    private val defaultTimeoutMillis: Long = 10_000,
) : TestRule {
    val composeRule: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity> =
        createAndroidComposeRule<MainActivity>()

    val activity: MainActivity get() = composeRule.activity
    val isFinishing: Boolean get() = activity.isFinishing
    val activeTab: HomeTab get() = activity.navigator.activeTab
    val currentScreen: Screen get() = activity.navigator.current

    override fun apply(base: Statement, description: Description): Statement =
        composeRule.apply(base, description)

    fun string(id: Int): String =
        ApplicationProvider.getApplicationContext<Context>().getString(id)

    fun waitForIdle() = composeRule.waitForIdle()

    fun pump(millis: Long = 50) {
        shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS)
        composeRule.mainClock.advanceTimeBy(millis)
        composeRule.waitForIdle()
    }

    fun settle(frames: Int = defaultSettleFrames) {
        repeat(frames) { pump() }
    }

    /** Polls real Room/DataStore/scheduler state while letting background executors run. */
    fun pumpUntil(timeoutMillis: Long = defaultTimeoutMillis, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < deadline) {
            pump()
            ShadowLooper.idleMainLooper()
            Thread.sleep(5)
        }
        return condition()
    }

    fun press(keyCode: Int, settleFrames: Int = defaultSettleFrames) {
        runOnUiThread { activity.dispatchKey(keyCode, 0) }
        settle(settleFrames)
    }

    /** Dispatches a single key press and returns whether the activity consumed its DOWN event. */
    fun keyConsumed(keyCode: Int, repeatCount: Int = 0): Boolean {
        val consumed = runOnUiThread { activity.dispatchKey(keyCode, repeatCount) }
        waitForIdle()
        return consumed
    }

    /** Sends DOWN(0), DOWN(1..repeats), then one UP(repeats) with a pumped frame after each event. */
    fun hold(keyCode: Int, repeats: Int = 3) {
        activity.dispatchHeldKey(keyCode, repeats) { pump() }
    }

    fun digitKey(digit: Int): Int = KeyEvent.KEYCODE_0 + digit

    fun pressBack() {
        composeRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    fun recreate() {
        composeRule.activityRule.scenario.recreate()
        settle()
    }

    fun popNavigator() {
        runOnUiThread { activity.navigator.pop() }
        settle()
    }

    fun <T> runOnUiThread(action: () -> T): T = composeRule.runOnUiThread(action)

    fun <T> runOnIdle(action: () -> T): T = composeRule.runOnIdle(action)

    fun startClockService(context: Context = ApplicationProvider.getApplicationContext()): ClockService {
        val intent = Intent(context, ClockService::class.java)
        return Robolectric.buildService(ClockService::class.java, intent).create().get()
    }
}
