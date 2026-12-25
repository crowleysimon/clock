package com.crowleysimon.clock.ui.screens.ringing

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.R
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.testing.robots.ringingscreens.RingingActivityRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The ringing face is a full-screen activity of its own (it never goes through
 * ClockRoot), so it has to repeat the root's edge-to-edge contract: the HintBar
 * owns the bottom of the screen and spans the full width, and its options are a
 * passive legend — tappable, but never D-pad focus targets.
 *
 * Falsified by putting the bar back inside the padded column (the option sits
 * 24dp in from the left and 24dp above the bottom) or by dropping
 * `focusProperties` from HintBar (the focus request then lands).
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class RingingHintBarTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val harness = ScreenTestHarness()
    private val ringing = RingingActivityRobot(harness)

    @Inject
    lateinit var machine: ClockStateMachine

    @Inject
    lateinit var dao: AlarmDao

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    private fun str(id: Int): String =
        ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun bringUpRingingFace() {
        runBlocking {
            dao.upsert(AlarmEntity("morning", 7, 30, "DAILY", true, 0, 0))
        }
        machine.ring("morning")
        ringing.awaitAlarmRinging(machine, "morning", timeoutMillis = 5_000)
        ringing.launch()
        ringing.awaitSnoozeHint(str(R.string.ringing_action_snooze))
    }

    @Test
    fun theHintBarFillsTheWidthAndReachesTheBottom() {
        bringUpRingingFace()

        ringing.assertHintBarFillsTheWidthAndReachesTheBottom(str(R.string.ringing_action_snooze))
    }

    @Test
    fun theHintBarOptionsDoNotTakeFocus() {
        bringUpRingingFace()

        ringing.assertHintDoesNotTakeFocus(str(R.string.ringing_action_snooze))
    }
}
