package com.crowleysimon.clock.testing.robots.ringingscreens

import android.os.Looper
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.dispatchKey
import com.crowleysimon.clock.testing.robots.ScreenRobot
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.ui.screens.ringing.RingingActivity
import java.time.Duration
import org.junit.Assert.assertTrue
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowLooper

/** Owns the real ringing activity, its rendered face, hardware keys and edge-to-edge hints. */
class RingingActivityRobot(
    driver: ScreenTestHarness,
) : ScreenRobot<ScreenTestHarness>(driver) {
    private var activityController: ActivityController<RingingActivity>? = null

    fun launch(): RingingActivity {
        val controller = Robolectric.buildActivity(RingingActivity::class.java).setup()
        activityController = controller
        return controller.get()
    }

    fun awaitAlarmRinging(machine: ClockStateMachine, alarmId: String, timeoutMillis: Long) {
        waitUntil(timeoutMillis = timeoutMillis) {
            ShadowLooper.idleMainLooper()
            machine.ringing.value?.id == alarmId
        }
    }

    fun awaitTimerRinging(machine: ClockStateMachine) {
        waitUntil(timeoutMillis = 10_000) {
            ShadowLooper.idleMainLooper()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
            machine.ringing.value != null
        }
    }

    fun awaitSnoozeHint(snoozeHint: String) {
        awaitAnyText(snoozeHint)
    }

    fun awaitAlarmTime(time: String) {
        waitUntil(timeoutMillis = 10_000) {
            ShadowLooper.idleMainLooper()
            textExists(time)
        }
    }

    fun assertAlarmFaceIsDisplayed(
        headline: String,
        alarmLabel: String,
        snoozeHint: String,
        dismissHint: String,
        anyKeyHint: String,
    ) {
        assertTextExists(headline)
        assertTextExists(alarmLabel)
        // An alarm is the one case with a choice to make, so both hints show.
        assertTextExists(snoozeHint)
        assertTextExists(dismissHint)
        assertTextAbsent(anyKeyHint)
    }

    fun assertHeadlineExists(headline: String) {
        assertTextExists(headline)
    }

    fun assertTimerDurationIsDisplayed(headline: String, duration: String) {
        assertTextExists(headline)
        assertTextExists(duration)
    }

    fun assertTimerFaceIsDisplayed(
        headline: String,
        timerLabel: String,
        anyKeyHint: String,
        snoozeHint: String,
    ) {
        assertTextExists(headline)
        assertTextExists(timerLabel)
        assertTextExists(anyKeyHint)
        // No snooze: a finished timer has nothing left to postpone.
        assertTextAbsent(snoozeHint)
    }

    fun assertTitleSitsInTheMiddleHalf(headline: String) {
        val face = rootBounds()
        val title = driver.withCompose { onNodeWithText(headline).getUnclippedBoundsInRoot() }
        val titleCenter = title.top + title.height * 0.5f
        val middleTop = face.top + face.height * 0.25f
        val middleBottom = face.bottom - face.height * 0.25f

        assertTrue(
            "the title must clear the notification region " +
                "(title centre=$titleCenter, face=$face)",
            titleCenter >= middleTop && titleCenter <= middleBottom,
        )
    }

    fun assertHintBarFillsTheWidthAndReachesTheBottom(snoozeHint: String) {
        val root = rootBounds()
        val option = driver.withCompose { onNodeWithText(snoozeHint).getUnclippedBoundsInRoot() }

        // The bar's own padding is 8dp horizontal and 4dp vertical, so the
        // option sits at the bar's edges; 24dp of column padding around the
        // whole face would push it to 32dp / 28dp.
        assertTrue(
            "the hint bar must span the full width (option left=${option.left})",
            option.left < 16.dp,
        )
        assertTrue(
            "the hint bar must reach the bottom of the screen " +
                "(gap=${root.bottom - option.bottom})",
            root.bottom - option.bottom < 8.dp,
        )
    }

    fun assertHintDoesNotTakeFocus(snoozeHint: String) = driver.withCompose {
        val snooze = onNodeWithText(snoozeHint)
        snooze.requestFocus()
        snooze.assertIsNotFocused()
    }

    fun dispatchCall() {
        activity().dispatchKey(KeyEvent.KEYCODE_CALL)
    }

    fun dismissAlarmWithOk() {
        activity().dispatchKey(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun clickAnyKeyHint(anyKeyHint: String) {
        clickText(anyKeyHint)
    }

    fun awaitRingingCleared(machine: ClockStateMachine) {
        waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            machine.ringing.value == null
        }
    }

    fun awaitActivityFinishing(activity: RingingActivity) {
        waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            activity.isFinishing
        }
    }

    fun assertHintBarStyleIsOff(headline: String, snoozeHint: String, dismissHint: String) {
        assertTextExists(headline)
        waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            !textExists(snoozeHint) && !textExists(dismissHint)
        }
    }

    private fun activity(): RingingActivity =
        checkNotNull(activityController) { "Launch the ringing activity before dispatching keys" }.get()
}
