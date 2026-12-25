package com.crowleysimon.clock.testing.robots.timeractivity

import android.os.Looper
import android.view.KeyEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.ScreenRobot
import java.util.concurrent.TimeUnit
import org.robolectric.Shadows.shadowOf

/**
 * Drives the real activity graph while keeping Compose mechanics out of the
 * integration tests. Every timing operation below is the original test
 * operation: moving these calls does not move the work onto a test scheduler.
 */
class TimerActivityRobot(
    internal val clockApp: ClockAppRobot,
    private val defaultTimeoutMillis: Long = 5_000,
) : ScreenRobot<ClockAppRobot>(clockApp) {

    fun string(id: Int): String =
        ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

    fun pump(millis: Long = 50) {
        shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS)
        advanceTimeBy(millis)
        waitForIdle()
    }

    fun settle(frames: Int = 8) {
        repeat(frames) { pump() }
    }

    /** Poll real state, yielding real CPU for DataStore and other IO work. */
    fun pumpUntil(timeoutMillis: Long = defaultTimeoutMillis, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < deadline) {
            pump()
            Thread.sleep(5)
        }
        return condition()
    }

    fun present(text: String, substring: Boolean = false): Boolean =
        textExists(text, substring)

    /** A real Activity key dispatch followed by the original eight settling frames. */
    fun press(keyCode: Int) {
        runOnUiThread { clockApp.dispatchHardware(keyCode, 0) }
        settle()
    }

    /** The real held-key DOWN/UP sequence, with one pump after every event. */
    fun hold(keyCode: Int, repeats: Int = 3) {
        clockApp.dispatchHeld(keyCode, repeats) { pump() }
    }

    fun digit(d: Int): Int = KeyEvent.KEYCODE_0 + d

    fun timerRowListed(): Boolean = present("Timer · ", substring = true)

    /** Exact semantics text of the first currently rendered running timer row. */
    fun timerRowText(): String? = clockApp.withCompose {
        onAllNodesWithText("Timer · ", substring = true)
            .fetchSemanticsNodes()
            .firstOrNull()
            ?.config
            ?.getOrNull(SemanticsProperties.Text)
            ?.joinToString(separator = "") { it.text }
    }

    fun timerRowCount(): Int = textCount("Timer · ", substring = true)

    /** Preserve substring geometry for labels whose suffix contains live elapsed time. */
    fun topOfText(text: String, substring: Boolean = false) = clockApp.withCompose {
        onNodeWithText(text, substring = substring).getUnclippedBoundsInRoot().top
    }

    /** Exact semantics text of the stopwatch readout, including centiseconds. */
    fun stopwatchReadout(): String? = clockApp.withCompose {
        onAllNodesWithTag("stopwatch-elapsed")
            .fetchSemanticsNodes()
            .firstOrNull()
            ?.config
            ?.getOrNull(SemanticsProperties.Text)
            ?.joinToString(separator = "") { it.text }
    }

    /** Keep dialog-window actions scoped to the dialog, not a matching home row. */
    fun clickDialogText(text: String) {
        clockApp.withCompose {
            onNode(hasText(text) and hasAnyAncestor(isDialog())).performClick()
        }
    }

    fun assertSelectedTab(text: String) {
        clockApp.withCompose {
            val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
            onNode(isTab and hasText(text) and isSelected()).assertExists()
        }
    }

    fun assertExactlyOneSelectedTab() {
        clockApp.withCompose {
            val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
            onAllNodes(isTab and isSelected()).assertCountEquals(1)
        }
    }
}
