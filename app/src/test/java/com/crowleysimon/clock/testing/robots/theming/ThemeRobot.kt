package com.crowleysimon.clock.testing.robots.theming

import android.app.UiModeManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.testing.RecordingUiModeManagerShadow
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.ScreenRobot
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf

/** Settings keypad navigation with the original bounded, frame-by-frame timing. */
class SettingsEffectsRobot(app: ClockAppRobot) : ScreenRobot<ClockAppRobot>(app) {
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
            Thread.sleep(5)
        }
        return condition()
    }

    fun present(text: String, substring: Boolean = false): Boolean = textExists(text, substring)

    fun press(keyCode: Int) {
        runOnUiThread { driver.dispatchHardware(keyCode, 0) }
        settle()
    }

    fun pressDigit(digit: Int) = press(KeyEvent.KEYCODE_0 + digit)

    fun pressBackDispatcher() {
        driver.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    fun openSettings() {
        waitForIdle()
        press(KeyEvent.KEYCODE_STAR)
        assertTrue("Settings opened", pumpUntil { present("Snooze length", substring = true) })
    }
}

/** Real activity UiModeManager observation for stored-theme application. */
class ThemeRobot(app: ClockAppRobot) : ScreenRobot<ClockAppRobot>(app) {
    fun appliedNightMode(): Int =
        shadowOf(driver.activity.getSystemService(UiModeManager::class.java)).applicationNightMode

    fun awaitAppliedNightMode(expected: Int) {
        waitUntil(timeoutMillis = 5_000) { appliedNightMode() == expected }
    }
}

/**
 * Models the device's configuration-change relaunch with real MainActivity.recreate
 * calls, real saved state, and real LocalConfiguration-driven composition updates.
 */
class ThemeRelaunchRobot(app: ClockAppRobot) : ScreenRobot<ClockAppRobot>(app) {
    private val mainHandler = Handler(Looper.getMainLooper())

    var relaunches = 0
        private set

    fun pump() {
        shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)
        advanceTimeBy(50)
        waitForIdle()
    }

    fun press(keyCode: Int) {
        runOnUiThread { driver.dispatchHardware(keyCode) }
        repeat(8) { pump() }
    }

    fun present(text: String, substring: Boolean = false): Boolean = textExists(text, substring)

    fun appliedNightMode(): Int =
        shadowOf(
            ApplicationProvider.getApplicationContext<android.app.Application>()
                .getSystemService(UiModeManager::class.java),
        ).applicationNightMode

    /** Bounded settle; the final assertion is the actual night-mode claim. */
    fun awaitNightMode(expected: Int) {
        val deadline = System.nanoTime() + STORE_TIMEOUT_NANOS
        while (System.nanoTime() < deadline && appliedNightMode() != expected) {
            pump()
            Thread.sleep(5)
        }
        assertEquals(
            "the theme must be applied as the app's night mode",
            expected,
            appliedNightMode(),
        )
    }

    fun installRelaunchModel() {
        relaunches = 0
        RecordingUiModeManagerShadow.onApplicationNightModeChanged = {
            mainHandler.post { relaunchOnce() }
        }
    }

    private fun relaunchOnce() {
        if (relaunches >= RELAUNCH_MODEL_CAP) return
        driver.onActivity { activity ->
            if (!activity.isDestroyed) {
                relaunches++
                activity.recreate()
            }
        }
    }

    fun pumpUntil(timeoutMillis: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < deadline) {
            pump()
            Thread.sleep(5)
        }
        return condition()
    }

    private companion object {
        const val STORE_TIMEOUT_NANOS = 10_000_000_000L
        const val RELAUNCH_MODEL_CAP = 8
    }
}
