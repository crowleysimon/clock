package com.crowleysimon.clock

import android.view.KeyEvent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.pressKey
import com.crowleysimon.clock.testing.dispatchKey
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
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject lateinit var clock: Clock

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    /** The saved 07:00 ONCE row, including the day it will next fire. */
    private fun onceRow(): String {
        val now = clock.instant().atZone(clock.zone)
        val day = if (now.toLocalTime().isBefore(LocalTime.of(7, 0))) "Today" else "Tomorrow"
        return "1 07:00 $day · ${composeRule.activity.getString(R.string.repeat_once)} ✓"
    }

    @Test
    fun savingANewAlarmThroughTheKeypadListsTheRow() {
        val activity = composeRule.activity
        composeRule.waitForIdle()

        // Home → Alarms tab (the compose focus system cycles Left/Right).
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()

        // Call on the Alarms tab opens the new-alarm editor — the REAL activity
        // dispatch path (dispatchKeyEvent → AppController → override).
        composeRule.runOnUiThread { activity.dispatchKey(KeyEvent.KEYCODE_CALL) }
        composeRule.waitUntilExactlyOneExists(
            hasText(activity.getString(R.string.alarm_new_title)),
            timeoutMillis = 5_000,
        )

        // The editor prefills 07:00 (the new-alarm default); OK saves and pops.
        composeRule.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        composeRule.waitUntilExactlyOneExists(
            hasText(onceRow()),
            timeoutMillis = 5_000,
        )
    }
}
