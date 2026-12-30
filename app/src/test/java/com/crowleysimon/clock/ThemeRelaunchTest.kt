package com.crowleysimon.clock

import android.app.UiModeManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.testing.RecordingUiModeManagerShadow
import com.crowleysimon.clock.testing.dispatchKey
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A changed application night mode is a configuration change on a device,
 * which relaunches the activity. A persisted Light/Dark theme must not be
 * preceded or followed by the `SYSTEM` placeholder on that relaunch, or every
 * creation bounces `No -> Auto -> No` and the app relaunch-loops until it is
 * force-stopped.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(
    application = HiltTestApplication::class,
    sdk = [34],
    shadows = [RecordingUiModeManagerShadow::class],
)
class ThemeRelaunchTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val mainHandler = Handler(Looper.getMainLooper())

    /** How many times the modeled device relaunched the running activity. */
    private var relaunches = 0

    @Before
    fun setUp() {
        hiltRule.inject()
        RecordingUiModeManagerShadow.clear()
    }

    private fun activity() = composeRule.activity

    private fun pump() {
        shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)
        composeRule.mainClock.advanceTimeBy(50)
        composeRule.waitForIdle()
    }

    private fun press(keyCode: Int) {
        composeRule.runOnUiThread { activity().dispatchKey(keyCode) }
        repeat(8) { pump() }
    }

    private fun present(text: String, substring: Boolean = false): Boolean =
        composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun appliedNightMode(): Int =
        shadowOf(
            ApplicationProvider.getApplicationContext<android.app.Application>()
                .getSystemService(UiModeManager::class.java),
        ).applicationNightMode

    /**
     * A bounded settle, because the theme state reaches `UiModeManager` through
     * a `LaunchedEffect` after the DataStore emission; the final assert carries
     * the claim.
     */
    private fun awaitNightMode(expected: Int) {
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

    @Test
    fun `a persisted light theme never reapplies the system default on relaunch`() {
        installRelaunchModel()

        press(KeyEvent.KEYCODE_STAR) // open Settings; the theme row is focused
        assertTrue("Settings is up", pumpUntil { present("Theme:", substring = true) })

        // Theme System -> Light through the real screen.
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        awaitNightMode(UiModeManager.MODE_NIGHT_NO)
        composeRule.waitForIdle()
        pump()

        // Everything from the first NO onwards is the persisted-LIGHT regime.
        // If AUTO appears there, every creation bounces No -> Auto -> No and
        // the app relaunch-loops until force-stopped.
        val afterLight = RecordingUiModeManagerShadow.applied
            .dropWhile { it != UiModeManager.MODE_NIGHT_NO }
        assertFalse(
            "MODE_NIGHT_AUTO must never be applied once LIGHT is persisted, or every " +
                "creation relaunches the app: applied=${RecordingUiModeManagerShadow.applied}, " +
                "relaunches=$relaunches",
            afterLight.contains(UiModeManager.MODE_NIGHT_AUTO),
        )
        assertEquals(
            "the persisted LIGHT theme must be the mode left behind",
            UiModeManager.MODE_NIGHT_NO,
            appliedNightMode(),
        )
        assertTrue(
            "the app must settle; the theme change relaunched it $relaunches times",
            relaunches <= 1,
        )
    }

    /**
     * The model recreates the activity once per actual night-mode change and
     * stops at [RELAUNCH_MODEL_CAP], so a spinning app fails the recreation
     * count instead of hanging the test.
     */
    private fun installRelaunchModel() {
        relaunches = 0
        RecordingUiModeManagerShadow.onApplicationNightModeChanged = {
            mainHandler.post { relaunchOnce() }
        }
    }

    private fun relaunchOnce() {
        if (relaunches >= RELAUNCH_MODEL_CAP) return
        composeRule.activityRule.scenario.onActivity { activity ->
            if (!activity.isDestroyed) {
                relaunches++
                activity.recreate()
            }
        }
    }

    private fun pumpUntil(timeoutMillis: Long = 5_000, condition: () -> Boolean): Boolean {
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
