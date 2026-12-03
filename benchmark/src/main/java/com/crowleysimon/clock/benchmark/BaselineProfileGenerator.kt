package com.crowleysimon.clock.benchmark

import android.view.KeyEvent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    // Startup-profile rules: only the app's entry path, so R8/D8 can lay out the
    // primary dex around what actually runs at cold start on the F25.
    @Test
    fun startupProfile() {
        rule.collect(
            packageName = "com.crowleysimon.clock",
            includeInStartupProfile = true,
        ) {
            startActivityAndWait()
        }
    }

    // Baseline-profile rules: the home walk over the timers/alarms tabs.
    @Test
    fun baselineProfile() {
        rule.collect(packageName = "com.crowleysimon.clock") {
            startActivityAndWait()
            device.waitForIdle()
            repeat(8) { device.pressKeyCode(KeyEvent.KEYCODE_DPAD_DOWN) }
            repeat(8) { device.pressKeyCode(KeyEvent.KEYCODE_DPAD_UP) }
            device.pressKeyCode(KeyEvent.KEYCODE_BACK)
        }
    }
}
