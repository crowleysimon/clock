package com.crowleysimon.clock

import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.ringing.ForegroundRingingRobot
import com.crowleysimon.clock.ui.screens.ringing.RingingActivity
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * When the app is open and a timer runs out, the ringing face must pop over
 * the app — the system only auto-launches the notification's full-screen
 * intent with the screen off/locked (and the FSI grant), so the app has to
 * present the face itself while foreground (Review follow-up: timers never
 * popped).
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class ForegroundRingingTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val app = ClockAppRobot()

    private val ringing = ForegroundRingingRobot(app)

    @Inject
    lateinit var machine: ClockStateMachine

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun aTimerEndingWhileTheAppIsOpenStartsTheRingingFace() {
        ringing.waitForIdle()

        // A 50 ms timer ends within the machine's first ticks (1 Hz).
        ringing.startTimerOnUiThread { machine.startTimer(durationMs = 50) }
        ringing.awaitRinging { machine.ringing.value != null }

        val started = ringing.nextStartedActivity()
        org.junit.Assert.assertEquals(
            RingingActivity::class.java.name,
            started!!.component?.className,
        )
    }
}
