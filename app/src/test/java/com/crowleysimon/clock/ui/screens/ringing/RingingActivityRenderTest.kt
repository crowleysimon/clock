package com.crowleysimon.clock.ui.screens.ringing

import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.R
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.SettingsStore
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.testing.robots.ringingscreens.RingingActivityRobot
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The ringing activity actually launched, so the face a user sees over the
 * lock screen is rendered: the "Time's up" headline, the alarm-vs-timer label,
 * and which hints each one offers. The activity has to be built *after* the
 * machine is ringing — it finishes itself the moment the ring clears — so the
 * test sets the state first and then brings the activity up.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class RingingActivityRenderTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val harness = ScreenTestHarness()
    private val ringing = RingingActivityRobot(harness)

    @Inject
    lateinit var machine: ClockStateMachine

    @Inject
    lateinit var settings: SettingsStore

    @Inject
    lateinit var dao: AlarmDao

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    private fun str(id: Int): String =
        ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

    /**
     * A short timer ends on the machine's next tick, as in the app. The tick
     * waits on the main looper, so the Robolectric clock has to advance for it
     * to fire.
     */
    private fun startExpiringTimer(durationMs: Long = 50) {
        machine.startTimer(durationMs = durationMs)
        ringing.awaitTimerRinging(machine)
    }

    /**
     * A direct request still names a real row, just as the AlarmManager intent
     * does. Waiting for authority past the durable write avoids exposing an
     * activity before asynchronous startup recovery has completed.
     */
    private fun ringAlarm() {
        runBlocking {
            if (dao.findById("morning") == null) {
                dao.upsert(AlarmEntity("morning", 7, 30, Repeat.DAILY.name, true, 0, 0))
            }
        }
        machine.ring("morning")
        ringing.awaitAlarmRinging(machine, "morning", timeoutMillis = 10_000)
    }

    @Test
    fun `a ringing alarm shows the headline, the Alarm label and snooze and dismiss hints`() {
        ringAlarm()
        ringing.launch()

        ringing.assertAlarmFaceIsDisplayed(
            headline = str(R.string.ringing_timer_title),
            alarmLabel = str(R.string.ringing_alarm_text),
            snoozeHint = str(R.string.ringing_action_snooze),
            dismissHint = str(R.string.ringing_action_dismiss),
            anyKeyHint = str(R.string.ringing_any_key_dismiss),
        )
    }

    @Test
    fun ringingFaceShowsTheAlarmTime() {
        runBlocking {
            dao.upsert(
                AlarmEntity(
                    id = "morning",
                    hour = 7,
                    minute = 30,
                    repeat = Repeat.DAILY.name,
                    enabled = true,
                    createdAt = 0,
                    updatedAt = 0,
                ),
            )
        }
        ringAlarm()
        ringing.launch()

        ringing.assertHeadlineExists(str(R.string.ringing_timer_title))
        ringing.awaitAlarmTime("07:30")
    }

    @Test
    fun ringingFaceShowsTheTimerDuration() {
        startExpiringTimer(durationMs = 1_000)
        ringing.launch()

        ringing.assertTimerDurationIsDisplayed(
            headline = str(R.string.ringing_timer_title),
            duration = "0:01",
        )
    }

    @Test
    fun `a ringing timer shows the Timer label and the any-key hint only`() {
        startExpiringTimer()
        ringing.launch()

        ringing.assertTimerFaceIsDisplayed(
            headline = str(R.string.ringing_timer_title),
            timerLabel = str(R.string.timer_row_label),
            anyKeyHint = str(R.string.ringing_any_key_dismiss),
            snoozeHint = str(R.string.ringing_action_snooze),
        )
    }

    /**
     * A high-importance "Time's up" heads-up covers the top of the face, so
     * the headline must not sit there. At 640x960 its centre has to fall in the
     * middle half of the face; a top-aligned column leaves it around a tenth of
     * the way down, behind the notification.
     */
    @Test
    @Config(qualifiers = "w640dp-h960dp")
    fun theRingingTitleSitsInTheMiddleHalfOfATallFace() {
        ringAlarm()
        ringing.launch()

        ringing.assertTitleSitsInTheMiddleHalf(str(R.string.ringing_timer_title))
    }

    @Test
    fun `Call on a ringing alarm snoozes it and clears the ring`() {
        ringAlarm()
        val activity = ringing.launch()

        ringing.dispatchCall()

        // The ring is over the moment the user snoozes: the activity's own
        // collector finishes it, which is the visible end of the snooze.
        ringing.awaitRingingCleared(machine)
        assertTrue(activity.isFinishing)
    }

    @Test
    fun `OK on a ringing alarm dismisses it and leaves the alarm disabled-free`() {
        ringAlarm()
        val activity = ringing.launch()

        ringing.dismissAlarmWithOk()

        ringing.awaitRingingCleared(machine)
        assertTrue(activity.isFinishing)
    }

    @Test
    fun `the activity finishes itself once nothing is ringing`() {
        val activity = ringing.launch()

        ringing.awaitActivityFinishing(activity)
        // A ringing activity that outlives its ring would sit over the lock
        // screen with nothing to dismiss.
        assertTrue(activity.isFinishing)
    }

    @Test
    fun `tapping the any-key hint dismisses a ringing timer like a key does`() {
        startExpiringTimer()
        val activity = ringing.launch()

        ringing.clickAnyKeyHint(str(R.string.ringing_any_key_dismiss))

        ringing.awaitRingingCleared(machine)
        assertTrue(activity.isFinishing)
    }

    @Test
    fun `the ringing face follows the hint bar style setting`() {
        runBlocking { settings.setHintBarStyle(HintBarStyle.OFF) }
        ringAlarm()
        ringing.launch()

        ringing.assertHintBarStyleIsOff(
            headline = str(R.string.ringing_timer_title),
            snoozeHint = str(R.string.ringing_action_snooze),
            dismissHint = str(R.string.ringing_action_dismiss),
        )
    }
}
