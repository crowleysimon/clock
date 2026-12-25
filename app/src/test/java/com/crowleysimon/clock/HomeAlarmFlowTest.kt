package com.crowleysimon.clock

import android.view.KeyEvent
import androidx.compose.ui.input.key.Key
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Clock
import java.time.LocalTime
import javax.inject.Inject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer-4 Hilt flow test (guidelines §6): the REAL MainActivity over the REAL
 * graph — in-memory Room and a throwaway DataStore via TestInstallIn — driven
 * by dispatched keypad events end to end. This is the test that would have
 * caught the review's C1 (the production graph omitting the alarm wiring):
 * a saved alarm only lists if the machine actually holds the repository.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class HomeAlarmFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val app = ClockAppRobot()

    @Inject lateinit var clock: Clock

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    /** The saved 07:00 ONCE row, including the day it will next fire. */
    private fun onceRow(): String {
        val now = clock.instant().atZone(clock.zone)
        val day = if (now.toLocalTime().isBefore(LocalTime.of(7, 0))) "Today" else "Tomorrow"
        return "1 07:00 $day · ${app.activity.getString(R.string.repeat_once)} ✓"
    }

    @Test
    fun savingANewAlarmThroughTheKeypadListsTheRow() {
        val activity = app.activity
        app.waitForIdle()

        // Home → Alarms tab (the compose focus system cycles Left/Right).
        app.pressKey(Key.DirectionRight)
        app.waitForIdle()

        // Call on the Alarms tab opens the new-alarm editor — the REAL activity
        // dispatch path (dispatchKeyEvent → AppController → override).
        app.runOnUiThread { app.dispatchHardware(KeyEvent.KEYCODE_CALL) }
        app.awaitExactText(
            activity.getString(R.string.alarm_new_title),
            timeoutMillis = 5_000,
        )

        // The editor prefills 07:00 (the new-alarm default); OK saves and pops.
        app.pressKey(Key.DirectionCenter)
        app.waitForIdle()

        app.awaitExactText(
            onceRow(),
            timeoutMillis = 5_000,
        )
    }
}
