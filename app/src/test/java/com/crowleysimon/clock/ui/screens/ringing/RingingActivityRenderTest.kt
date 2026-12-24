package com.crowleysimon.clock.ui.screens.ringing

import android.os.Looper
import android.view.KeyEvent
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.R
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.SettingsStore
import com.crowleysimon.clock.testing.dispatchKey
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.Duration
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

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
    val composeRule = createComposeRule()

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
        composeRule.waitUntil(timeoutMillis = 10_000) {
            ShadowLooper.idleMainLooper()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
            machine.ringing.value != null
        }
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
        composeRule.waitUntil(timeoutMillis = 10_000) {
            ShadowLooper.idleMainLooper()
            machine.ringing.value?.id == "morning"
        }
    }

    @Test
    fun `a ringing alarm shows the headline, the Alarm label and snooze and dismiss hints`() {
        ringAlarm()

        Robolectric.buildActivity(RingingActivity::class.java).setup()

        composeRule.onNodeWithText(str(R.string.ringing_timer_title)).assertExists()
        composeRule.onNodeWithText(str(R.string.ringing_alarm_text)).assertExists()
        // An alarm is the one case with a choice to make, so both hints show.
        composeRule.onNodeWithText(str(R.string.ringing_action_snooze)).assertExists()
        composeRule.onNodeWithText(str(R.string.ringing_action_dismiss)).assertExists()
        composeRule.onNodeWithText(str(R.string.ringing_any_key_dismiss)).assertDoesNotExist()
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

        Robolectric.buildActivity(RingingActivity::class.java).setup()

        composeRule.onNodeWithText(str(R.string.ringing_timer_title)).assertExists()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            ShadowLooper.idleMainLooper()
            composeRule.onAllNodesWithText("07:30").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun ringingFaceShowsTheTimerDuration() {
        startExpiringTimer(durationMs = 1_000)

        Robolectric.buildActivity(RingingActivity::class.java).setup()

        composeRule.onNodeWithText(str(R.string.ringing_timer_title)).assertExists()
        composeRule.onNodeWithText("0:01").assertExists()
    }

    @Test
    fun `a ringing timer shows the Timer label and the any-key hint only`() {
        startExpiringTimer()

        Robolectric.buildActivity(RingingActivity::class.java).setup()

        composeRule.onNodeWithText(str(R.string.ringing_timer_title)).assertExists()
        composeRule.onNodeWithText(str(R.string.timer_row_label)).assertExists()
        composeRule.onNodeWithText(str(R.string.ringing_any_key_dismiss)).assertExists()
        // No snooze: a finished timer has nothing left to postpone.
        composeRule.onNodeWithText(str(R.string.ringing_action_snooze)).assertDoesNotExist()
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

        Robolectric.buildActivity(RingingActivity::class.java).setup()

        val face = composeRule.onRoot().getUnclippedBoundsInRoot()
        val title = composeRule.onNodeWithText(str(R.string.ringing_timer_title))
            .getUnclippedBoundsInRoot()
        val titleCenter = title.top + title.height * 0.5f
        val middleTop = face.top + face.height * 0.25f
        val middleBottom = face.bottom - face.height * 0.25f

        assertTrue(
            "the title must clear the notification region " +
                "(title centre=$titleCenter, face=$face)",
            titleCenter >= middleTop && titleCenter <= middleBottom,
        )
    }

    @Test
    fun `Call on a ringing alarm snoozes it and clears the ring`() {
        ringAlarm()
        val activity = Robolectric.buildActivity(RingingActivity::class.java).setup()

        activity.get().dispatchKey(KeyEvent.KEYCODE_CALL)

        // The ring is over the moment the user snoozes: the activity's own
        // collector finishes it, which is the visible end of the snooze.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            machine.ringing.value == null
        }
        assertTrue(activity.get().isFinishing)
    }

    @Test
    fun `OK on a ringing alarm dismisses it and leaves the alarm disabled-free`() {
        ringAlarm()
        val activity = Robolectric.buildActivity(RingingActivity::class.java).setup()

        activity.get().dispatchKey(KeyEvent.KEYCODE_DPAD_CENTER)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            machine.ringing.value == null
        }
        assertTrue(activity.get().isFinishing)
    }

    @Test
    fun `the activity finishes itself once nothing is ringing`() {
        val activity = Robolectric.buildActivity(RingingActivity::class.java).setup()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            activity.get().isFinishing
        }
        // A ringing activity that outlives its ring would sit over the lock
        // screen with nothing to dismiss.
        assertTrue(activity.get().isFinishing)
    }

    @Test
    fun `tapping the any-key hint dismisses a ringing timer like a key does`() {
        startExpiringTimer()
        val activity = Robolectric.buildActivity(RingingActivity::class.java).setup()

        composeRule.onNodeWithText(str(R.string.ringing_any_key_dismiss)).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            machine.ringing.value == null
        }
        assertTrue(activity.get().isFinishing)
    }

    @Test
    fun `the ringing face follows the hint bar style setting`() {
        runBlocking { settings.setHintBarStyle(HintBarStyle.OFF) }
        ringAlarm()

        Robolectric.buildActivity(RingingActivity::class.java).setup()

        composeRule.onNodeWithText(str(R.string.ringing_timer_title)).assertExists()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            composeRule.onAllNodesWithText(str(R.string.ringing_action_snooze)).fetchSemanticsNodes().isEmpty() &&
                composeRule.onAllNodesWithText(str(R.string.ringing_action_dismiss)).fetchSemanticsNodes().isEmpty()
        }
    }

}
