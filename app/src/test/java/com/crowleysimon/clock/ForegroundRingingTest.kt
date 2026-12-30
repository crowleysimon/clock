package com.crowleysimon.clock

import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.ui.screens.ringing.RingingActivity
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Duration
import javax.inject.Inject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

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
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject
    lateinit var machine: ClockStateMachine

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun aTimerEndingWhileTheAppIsOpenStartsTheRingingFace() {
        composeRule.waitForIdle()

        // A 50 ms timer ends within the machine's first ticks (1 Hz).
        composeRule.runOnUiThread { machine.startTimer(durationMs = 50) }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            ShadowLooper.idleMainLooper()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
            machine.ringing.value != null
        }

        val started = shadowOf(composeRule.activity).nextStartedActivity
        org.junit.Assert.assertEquals(
            RingingActivity::class.java.name,
            started.component?.className,
        )
    }
}
