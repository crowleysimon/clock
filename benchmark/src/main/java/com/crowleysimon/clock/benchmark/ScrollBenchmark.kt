package com.crowleysimon.clock.benchmark

import android.view.KeyEvent
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScrollBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun listScroll() = rule.measureRepeated(
        packageName = "com.crowleysimon.clock",
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        startupMode = StartupMode.WARM,
        setupBlock = { startActivityAndWait() },
    ) {
        repeat(10) {
            device.pressKeyCode(KeyEvent.KEYCODE_DPAD_DOWN)
        }
        repeat(10) {
            device.pressKeyCode(KeyEvent.KEYCODE_DPAD_UP)
        }
    }
}
