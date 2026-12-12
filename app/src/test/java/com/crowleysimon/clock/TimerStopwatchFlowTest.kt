package com.crowleysimon.clock

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.os.Looper
import android.provider.Settings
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
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.service.ClockService
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.stopwatch.StopwatchState
import com.crowleysimon.clock.testing.dispatchHeldKey
import com.crowleysimon.clock.testing.dispatchKey
import com.crowleysimon.clock.ui.nav.Screen
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * Layer-4 timer, stopwatch, tab and settings flows over the REAL graph
 * (guidelines §6 tier 4): the production Hilt wiring, real Room, a real
 * throwaway DataStore, and the real `MainActivity`'s key dispatch.
 *
 * The screen tests for these surfaces build their own `ClockConnection` over a
 * fake DAO and a mutable clock, so they prove the screens render and call the
 * connection. What they cannot prove is that the connection the real Activity
 * holds is wired to the same singleton machine these assertions read, that the
 * settings a user changes really persist to the store the machine collects
 * from, or that a state change made on one tab is visible on another. That is
 * the seam this file covers.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class TimerStopwatchFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject lateinit var machine: ClockStateMachine

    @Inject lateinit var dao: AlarmDao

    private val activity get() = composeRule.activity

    private val appShadow get() =
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())

    private fun str(id: Int): String =
        ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    // -- pumping ---------------------------------------------------------------

    private fun pump(millis: Long = 50) {
        shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS)
        composeRule.mainClock.advanceTimeBy(millis)
        composeRule.waitForIdle()
    }

    private fun settle(frames: Int = 8) {
        repeat(frames) { pump() }
    }

    /**
     * Polls a real-state condition, yielding real CPU between spins.
     *
     * The yield matters: settings writes go through a DataStore on
     * `Dispatchers.IO`, a real background thread, so advancing the looper and
     * the compose clock alone never lets the write land.
     */
    private fun pumpUntil(timeoutMillis: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < deadline) {
            pump()
            Thread.sleep(5)
        }
        return condition()
    }

    private fun present(text: String, substring: Boolean = false): Boolean =
        composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    /** The running row's text as the composition currently renders it. */
    private fun timerRowText(): String? =
        composeRule.onAllNodesWithText("Timer · ", substring = true)
            .fetchSemanticsNodes()
            .firstOrNull()
            ?.config
            ?.getOrNull(SemanticsProperties.Text)
            ?.joinToString(separator = "") { it.text }

    /** The stopwatch readout text as the composition currently renders it. */
    private fun stopwatchReadout(): String? =
        composeRule.onAllNodesWithTag("stopwatch-elapsed")
            .fetchSemanticsNodes()
            .firstOrNull()
            ?.config
            ?.getOrNull(SemanticsProperties.Text)
            ?.joinToString(separator = "") { it.text }

    private fun press(keyCode: Int) {
        composeRule.runOnUiThread { activity.dispatchKey(keyCode, 0) }
        settle()
    }

    private fun hold(keyCode: Int, repeats: Int = 3) {
        activity.dispatchHeldKey(keyCode, repeats) { pump() }
    }

    private fun digit(d: Int) = KeyEvent.KEYCODE_0 + d

    // -- timers ----------------------------------------------------------------

    /**
     * A running timer's row text.
     *
     * The row shows *remaining*, which ticks down in real time under
     * Robolectric, so the assertion is on the row existing and counting, and
     * the exact duration is asserted against the machine instead.
     */
    private fun timerRowListed(): Boolean =
        present("Timer · ", substring = true)

    @Test
    fun typingADurationAndOkStartsATimerTheRealMachineHolds() {
        composeRule.waitForIdle()
        assertTrue("Home starts on the Timers tab", present(str(R.string.timer_new_row)))

        press(KeyEvent.KEYCODE_DPAD_CENTER) // the new-timer row
        assertTrue("the timer entry opened", present("0:00"))
        // Digits group from the right: two are seconds, so `130` is 1m 30s.
        listOf(1, 3, 0).forEach { press(digit(it)) }
        assertTrue("130 groups as 1:30", present("1:30"))

        press(KeyEvent.KEYCODE_DPAD_CENTER) // start

        assertTrue("the entry popped", pumpUntil { present(str(R.string.timer_new_row)) })
        val timer = machine.timers.value.singleOrNull()
        assertNotNull("the real machine holds the timer", timer)
        assertEquals("with the duration that was typed", 90_000L, timer!!.durationMs)
        assertTrue("and the row lists it counting down", pumpUntil { timerRowListed() })
    }

    @Test
    fun aThreeDigitDurationIsReadAsMinutesAndSecondsFromTheRight() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        // `130` = 1m 30s, not 2m 10s: the last two digits are always seconds.
        listOf(1, 3, 0).forEach { press(digit(it)) }
        press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue(pumpUntil { machine.timers.value.size == 1 })
        assertEquals("the typed grouping reached the machine", 90_000L, machine.timers.value.single().durationMs)
    }

    @Test
    fun aFiveDigitDurationAddsTheHoursGroup() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        // `10000` = 1h 00m 00s, and the entry grows an hours label.
        listOf(1, 0, 0, 0, 0).forEach { press(digit(it)) }
        assertTrue("five digits show a three-group face", present("1:00:00"))
        press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue(pumpUntil { machine.timers.value.size == 1 })
        assertEquals("an hour, not ninety minutes", 3_600_000L, machine.timers.value.single().durationMs)
    }

    @Test
    fun okOnARunningTimerAsksBeforeCancellingAndConfirmingRemovesIt() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        listOf(5, 0).forEach { press(digit(it)) } // 5:00
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(pumpUntil { machine.timers.value.size == 1 })
        settle()

        // Move onto the running row and OK: cancelling must ask first.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("cancelling asks first", present(str(R.string.timer_cancel_title)))
        assertEquals("and the timer is still running", 1, machine.timers.value.size)

        // The confirm dialog is an M3 AlertDialog in its own window, which the
        // activity's key dispatch does not reach under Robolectric, so its
        // button is clicked. What matters here is the consequence.
        composeRule.onNodeWithText(str(R.string.timer_cancel_confirm)).performClick()
        settle()

        assertTrue("confirming removed it from the real machine", pumpUntil { machine.timers.value.isEmpty() })
        assertNull("and nothing is left running", machine.running.value)
        assertTrue("the row is gone from the tab", pumpUntil { !timerRowListed() })
    }

    @Test
    fun dismissingTheCancelDialogLeavesTheTimerRunning() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        listOf(5, 0).forEach { press(digit(it)) }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(pumpUntil { machine.timers.value.size == 1 })
        val id = machine.timers.value.single().id
        settle()

        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER) // the confirm dialog
        assertTrue(present(str(R.string.timer_cancel_title)))
        // The dialog is an M3 AlertDialog in its own window, which the
        // activity's key dispatch does not reach under Robolectric, so the
        // dismiss button is clicked. What matters is that declining changes
        // nothing.
        composeRule.onNode(
            hasText(str(R.string.common_cancel)) and hasAnyAncestor(isDialog()),
        ).performClick()
        settle()

        assertTrue("the dialog closed", pumpUntil { !present(str(R.string.timer_cancel_title)) })
        assertEquals("the timer is untouched", id, machine.timers.value.single().id)
        assertTrue("and still listed", timerRowListed())
    }

    @Test
    fun aTimerOutlivesLeavingTheEntryBecauseTheMachineOwnsIt() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        listOf(4, 5).forEach { press(digit(it)) } // 45 s
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(pumpUntil { machine.timers.value.size == 1 })
        val id = machine.timers.value.single().id
        settle()

        // Leave to another tab and come back: the timer must still be there,
        // which only holds if the tab reads the shared machine rather than
        // holding its own copy.
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Alarms
        assertTrue(pumpUntil { present(str(R.string.tab_alarms)) })
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Stopwatch
        assertTrue(pumpUntil { present(str(R.string.stopwatch_start)) })
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        press(KeyEvent.KEYCODE_DPAD_LEFT) // back to Timers
        assertTrue(pumpUntil { present(str(R.string.timer_new_row)) })

        assertTrue("the timer survived the tab round trip", timerRowListed())
        assertEquals("and the machine still holds exactly that one", id, machine.timers.value.single().id)
    }

    @Test
    fun startingTwoTimersListsBothAndCountsThemInTheRunningSignal() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        listOf(1, 0).forEach { press(digit(it)) }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(pumpUntil { machine.timers.value.size == 1 })
        settle()

        // Call is the timers tab's "new timer" shortcut and, unlike OK, does
        // not depend on which row happens to be focused.
        // Call is the timers tab's "new timer" shortcut. The entry may come
        // back holding the digits last typed, so erase whatever is there until
        // the face reads blank before typing the second duration.
        press(KeyEvent.KEYCODE_CALL)
        var guard = 0
        while (!present("0:00") && guard++ < 10) press(KeyEvent.KEYCODE_BACK) // erase
        assertTrue("the second entry is open", present(str(R.string.timer_unit_seconds)))
        assertTrue("and blank", present("0:00"))
        listOf(2, 0).forEach { press(digit(it)) }
        assertTrue("20 typed as 0:20", present("0:20"))
        press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue("two timers are held", pumpUntil { machine.timers.value.size == 2 })
        assertEquals("the running signal counts both", 2, machine.running.value?.timerCount)
        // Each row's text is derived from the shared machine, so two rows
        // listing at once means the tab is reading the machine, not local state.
        val rows = composeRule.onAllNodesWithText("Timer · ", substring = true)
            .fetchSemanticsNodes()
            .size
        assertEquals("both timers get a row", 2, rows)
    }

    @Test
    fun clearingTheTimerEntryStartsNothingAndStaysPut() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_CENTER) // entry opens
        assertTrue(present("0:00"))

        press(KeyEvent.KEYCODE_DPAD_CENTER) // OK on an empty entry

        assertTrue("an empty entry does not start a timer", machine.timers.value.isEmpty())
        assertTrue("and it does not pop either", present("0:00"))
        assertNull("nothing is running", machine.running.value)
    }

    /**
     * A fresh open of the entry is visit state, not remembered state: leaving
     * digits behind (here 0:12 after erasing the 3 of 1:23) must not restore
     * them on the next Call push, or OK would start a duration nobody typed.
     */
    @Test
    fun reopeningTheTimerEntryShowsTheEmptyFaceAndOkStartsNothing() {
        composeRule.waitForIdle()
        assertTrue("Home starts on the Timers tab", present(str(R.string.timer_new_row)))

        // Visit 1: a lone Call opens the entry; type 1,2,3 and erase the 3.
        press(KeyEvent.KEYCODE_CALL)
        assertTrue("the entry opened", present(str(R.string.timer_unit_seconds)))
        listOf(1, 2, 3).forEach { press(digit(it)) }
        assertTrue("123 typed as 1:23", present("1:23"))
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back leaves 0:12 on the face", present("0:12"))

        // Back out without starting anything — the root's BackHandler pops the
        // navigator and never touches the digit buffer.
        composeRule.runOnUiThread { activity.navigator.pop() }
        settle()
        assertTrue("back on the timers tab", pumpUntil { present(str(R.string.timer_new_row)) })
        assertTrue("nothing was started on the way out", machine.timers.value.isEmpty())

        // Visit 2: the same lone Call must open a fresh entry, not the last
        // visit's digits.
        press(KeyEvent.KEYCODE_CALL)
        assertTrue("the fresh face is the empty entry", pumpUntil { present("0:00") })
        assertFalse("the stale 0:12 did not come back", present("0:12"))

        // OK on the empty face starts nothing and stays on the entry.
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("OK started no stale timer", machine.timers.value.isEmpty())
        composeRule.runOnIdle {
            assertEquals("still on the entry", Screen.TimerEntry, activity.navigator.current)
        }
        assertTrue("and the entry is still showing", present(str(R.string.timer_unit_seconds)))
    }

    // -- stopwatch -------------------------------------------------------------

    private fun openStopwatch() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("on the stopwatch tab", pumpUntil { present(str(R.string.stopwatch_start)) })
    }

    @Test
    fun theStopwatchTabDrivesTheRealMachineThroughItsWholeLifecycle() {
        openStopwatch()
        assertEquals("it starts stopped", StopwatchState(), machine.stopwatch.value)
        // The control rows are not numbered in their labels — the digit
        // shortcut indexes them by position, but the text is the bare action.
        assertTrue("and offers Start", present(str(R.string.stopwatch_start)))

        press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue("Start put the real machine into a running run", pumpUntil { machine.stopwatch.value.running })
        assertTrue("the control became Pause", present(str(R.string.stopwatch_pause)))
        assertTrue("and Lap appeared", present(str(R.string.stopwatch_lap)))

        press(KeyEvent.KEYCODE_DPAD_CENTER) // Pause (row 1)
        assertTrue("Pause froze it", pumpUntil { !machine.stopwatch.value.running })
        assertTrue("the control became Resume", present(str(R.string.stopwatch_resume)))
        assertTrue("and Lap is gone while paused", !present(str(R.string.stopwatch_lap)))
        val frozenBase = machine.stopwatch.value.baseMs

        press(KeyEvent.KEYCODE_DPAD_CENTER) // Resume (row 1)
        assertTrue("Resume continued the same run", pumpUntil { machine.stopwatch.value.running })
        assertTrue("accumulating onto the frozen base", machine.stopwatch.value.baseMs == frozenBase)

        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Lap (row 2 while running)
        assertTrue("a lap was recorded on the real machine", pumpUntil { machine.stopwatch.value.laps.size == 1 })
        assertTrue("the run kept going", machine.stopwatch.value.running)

        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Reset (row 3)
        assertEquals("Reset zeroed it", StopwatchState(), machine.stopwatch.value)
        assertTrue("and Start is offered again", present(str(R.string.stopwatch_start)))
        assertTrue("while Lap is gone", !present(str(R.string.stopwatch_lap)))
        assertNull("with nothing left running", machine.running.value)
    }

    @Test
    fun aDigitShortcutRunsTheStopwatchControlAtThatPosition() {
        openStopwatch()
        assertTrue(present(str(R.string.stopwatch_start)))

        // The control rows are indexed by position for the digit shortcut even
        // though their labels carry no number: 1 is the first control.
        press(digit(1))

        assertTrue("digit 1 ran the first control, Start", pumpUntil { machine.stopwatch.value.running })
        assertTrue("and the controls became Pause and Lap", present(str(R.string.stopwatch_pause)) && present(str(R.string.stopwatch_lap)))
    }

    @Test
    fun okOnALapRowDoesNotResetTheRunAndDoesNotAddALap() {
        openStopwatch()
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(pumpUntil { machine.stopwatch.value.running })
        press(KeyEvent.KEYCODE_DPAD_DOWN) // Lap
        press(KeyEvent.KEYCODE_DPAD_CENTER) // record one
        assertTrue(pumpUntil { machine.stopwatch.value.laps.size == 1 })
        settle()

        // Walk down onto the recorded lap row: lap rows are focus targets but
        // OK is a no-op on them.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER)

        // Whatever row it landed on, OK must not have wiped the run: a lap row
        // is display-only, so OK does nothing there. Both halves must hold —
        // the START really happened (the state is not the zero state a Reset
        // leaves) AND no lap was added. The previous `laps.isNotEmpty()`
        // passed even when OK added a second lap, and only failed on a Reset.
        assertNotEquals("the run was not reset", StopwatchState(), machine.stopwatch.value)
        assertEquals("and no lap was added", 1, machine.stopwatch.value.laps.size)
    }

    @Test
    fun theStopwatchKeepsRunningWhenTheUserLeavesTheTab() {
        openStopwatch()
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(pumpUntil { machine.stopwatch.value.running })
        val startedAt = machine.stopwatch.value.startedAt
        settle()

        press(KeyEvent.KEYCODE_DPAD_LEFT) // back to Alarms
        assertTrue(pumpUntil { present(str(R.string.tab_alarms)) })
        assertTrue("the run continued while another tab was up", machine.stopwatch.value.running)
        assertEquals("from the same start instant", startedAt, machine.stopwatch.value.startedAt)

        press(KeyEvent.KEYCODE_DPAD_RIGHT) // back to Stopwatch
        assertTrue("the tab shows the run again", pumpUntil { present(str(R.string.stopwatch_pause)) })
    }

    // -- tabs ------------------------------------------------------------------

    @Test
    fun leftAndRightCycleTheThreeTabsAndWrapBothWays() {
        composeRule.waitForIdle()
        assertTrue("starts on Timers", present(str(R.string.timer_new_row)))

        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("Right reaches Alarms", present(str(R.string.alarm_new_row)))
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("Right again reaches Stopwatch", present(str(R.string.stopwatch_start)))
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("Right wraps back to Timers", present(str(R.string.timer_new_row)))

        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("Left wraps to the last tab", present(str(R.string.stopwatch_start)))
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("Left again reaches Alarms", present(str(R.string.alarm_new_row)))
    }

    @Test
    fun theStopwatchSelectionSurvivesATabRoundTrip() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("on the stopwatch", present(str(R.string.stopwatch_start)))

        press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        press(KeyEvent.KEYCODE_DPAD_DOWN) // Start -> Lap
        settle()

        // Leave and come back, then activate whatever row is focused. If the
        // selection reset to row 0 this is Pause and no lap is recorded.
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue(
            "OK after the round trip must still be on the remembered Lap row",
            pumpUntil { machine.stopwatch.value.laps.size == 1 },
        )
    }

    @Test
    fun aHeldRightCyclesEveryTabBecauseDirectionsAreNotGuarded() {
        composeRule.waitForIdle()
        assertTrue(present(str(R.string.timer_new_row)))

        // Two events: Timers -> Alarms -> Stopwatch. A guard would have left
        // the user on Alarms.
        hold(KeyEvent.KEYCODE_DPAD_RIGHT, repeats = 1)

        assertTrue("a held Right crosses more than one tab", present(str(R.string.stopwatch_start)))
    }

    @Test
    fun aHeldLeftFromTheFirstTabWrapsToTheLast() {
        composeRule.waitForIdle()
        assertTrue(present(str(R.string.timer_new_row)))

        hold(KeyEvent.KEYCODE_DPAD_LEFT, repeats = 1) // Timers -> Stopwatch -> Alarms

        assertTrue("a held Left wraps and keeps going", present(str(R.string.alarm_new_row)))
    }

    // -- settings --------------------------------------------------------------

    private fun openSettings() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_STAR)
        // The Timers bar itself advertises `* Settings` now, so the pushed
        // screen is identified by its first row, not by the word "Settings".
        assertTrue("`*` opened Settings", pumpUntil { present("Snooze length", substring = true) })
    }

    private fun openLicences() {
        openSettings()
        repeat(6) { press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 7
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("Licences is up", pumpUntil { present(str(R.string.licences_title)) })
    }

    @Test
    fun theSnoozeLengthSettingReachesTheRealMachineTheRingerReads() {
        assertEquals("the machine starts at the default", 5L, machine.snoozeMinutes.value)
        openSettings()
        press(KeyEvent.KEYCODE_DPAD_DOWN) // row 2: snooze length
        assertTrue("the row shows the default", present("2 Snooze length: 5 minutes", substring = true))

        press(KeyEvent.KEYCODE_DPAD_RIGHT) // step the snooze length up

        assertTrue("the row shows the new length", pumpUntil { present("2 Snooze length: 10 minutes", substring = true) })
        assertTrue("and the machine's flow followed", pumpUntil { machine.snoozeMinutes.value == 10L })
        assertEquals("10 minutes is a real option", 10L, machine.snoozeMinutes.value)
    }

    @Test
    fun theSnoozeLengthWrapsBothWaysThroughEveryOption() {
        openSettings()
        // Snooze is row 2; Left/Right adjusts the FOCUSED row only.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // 10
        assertTrue(pumpUntil { machine.snoozeMinutes.value == 10L })
        settle()
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // 15
        assertTrue(pumpUntil { machine.snoozeMinutes.value == 15L })
        settle()
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // wraps to 5
        assertTrue(pumpUntil { machine.snoozeMinutes.value == 5L })
        settle()
        press(KeyEvent.KEYCODE_DPAD_LEFT) // wraps back down to 15
        assertTrue(pumpUntil { machine.snoozeMinutes.value == 15L })
        assertTrue("and the row shows it", present("2 Snooze length: 15 minutes", substring = true))
    }

    @Test
    fun theHintBarStyleSettingReachesTheRealCompositionLocal() {
        assertEquals("the machine starts at the default", HintBarStyle.DEFAULT, machine.hintBarStyle.value)
        openSettings()
        // The hint bar row is row 6; Left/Right adjusts the FOCUSED row only,
        // so walk down to it first.
        repeat(5) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertTrue("focused on the hint bar row", present("6 Hint bar: Default", substring = true))

        press(KeyEvent.KEYCODE_DPAD_RIGHT)

        assertTrue("the row shows Compact", pumpUntil { present("6 Hint bar: Compact", substring = true) })
        assertEquals("and the machine's flow followed", HintBarStyle.COMPACT, machine.hintBarStyle.value)
    }

    @Test
    fun turningTheHintBarOffActuallyRemovesItFromTheRealTree() {
        openSettings()
        repeat(5) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertTrue("the adjust hint is showing before turning off", present(str(R.string.hint_adjust)))
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Default -> Compact
        assertTrue(pumpUntil { machine.hintBarStyle.value == HintBarStyle.COMPACT })
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Compact -> Off
        assertTrue(pumpUntil { machine.hintBarStyle.value == HintBarStyle.OFF })
        assertTrue("the row reads Off", present("6 Hint bar: Off", substring = true))
        // The hint bar is the screen's own `Hint · label` rows; with the style
        // OFF the bar renders nothing at all.
        assertTrue("the hint labels are gone", pumpUntil { !present(str(R.string.hint_adjust)) })
        assertTrue("the settings rows are still there", present(str(R.string.settings_title)))
    }

    @Test
    fun okOnTheLicencesRowPushesTheReadOnlyListAndBackReturns() {
        openSettings()
        repeat(6) { press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 7 is Licences
        assertTrue("focused on Licences", present("7 ${str(R.string.settings_licences)}"))

        press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue("the licences screen is up", pumpUntil { present(str(R.string.licences_title)) })
        assertTrue("with real entries listed", present("Dagger/Hilt", substring = true))
        assertTrue("and their licences", present("Apache-2.0", substring = true))

        press(KeyEvent.KEYCODE_BACK)

        assertTrue("Back returns to Settings", pumpUntil { present(str(R.string.settings_title)) })
    }

    @Test
    fun backAtTheHomeRootDoesNotNavigateAnywhere() {
        composeRule.waitForIdle()
        assertTrue(present(str(R.string.timer_new_row)))

        press(KeyEvent.KEYCODE_BACK)

        // Nothing is pushed above Home, so Back must leave the user on Home.
        assertTrue("Home is still showing", present(str(R.string.timer_new_row)))
        assertTrue("and no screen was pushed", present(str(R.string.app_name)))
    }

    @Test
    fun aHeldStarOpensSettingsOnlyOnce() {
        composeRule.waitForIdle()
        assertTrue(present(str(R.string.timer_new_row)))

        hold(KeyEvent.KEYCODE_STAR, repeats = 3)

        assertTrue("`*` opened Settings", pumpUntil { present("Snooze length", substring = true) })
        // A stacked Settings would need two Backs to clear.
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back is enough", pumpUntil { present(str(R.string.timer_new_row)) })
    }

    // -- touch taps ------------------------------------------------------------

    @Test
    fun tappingTheNewTimerRowOpensTheEntryAndTappingARunningRowAsksToCancel() {
        composeRule.waitForIdle()

        composeRule.onNodeWithText(str(R.string.timer_new_row)).performClick()
        assertTrue("the tap pushed the entry", pumpUntil { present("0:00") })

        // A 5:00 timer, then tap its row.
        listOf(5, 0).forEach { press(digit(it)) }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(pumpUntil { machine.timers.value.size == 1 })
        settle()

        composeRule.onNodeWithText("Timer · ", substring = true).performClick()
        settle()

        assertTrue("the row tap asks to cancel like OK does", present(str(R.string.timer_cancel_title)))
        assertEquals("and the timer is still running", 1, machine.timers.value.size)
    }

    @Test
    fun tappingAnAlarmRowTogglesItLikeOk() {
        runBlocking { dao.upsert(AlarmEntity("dawn", 6, 0, "DAILY", true, 0, 0)) }
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(pumpUntil { present("1 06:00 Daily ✓") })

        composeRule.onNodeWithText("1 06:00 Daily ✓").performClick()
        settle()

        assertTrue(
            "the tap toggled the row in real Room",
            pumpUntil { runBlocking { dao.findById("dawn")?.enabled } == false },
        )
    }

    @Test
    fun tappingTheStopwatchStartRowRunsTheRealMachine() {
        openStopwatch()

        composeRule.onNodeWithText(str(R.string.stopwatch_start)).performClick()
        settle()

        assertTrue("the tap started the real stopwatch", pumpUntil { machine.stopwatch.value.running })
    }

    @Test
    fun stopwatchStartAndResumeRaiseTheForegroundService() {
        openStopwatch()
        val appShadow = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
        appShadow.clearStartedServices()

        press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(pumpUntil { machine.stopwatch.value.running })
        assertEquals(
            "Start raised the service so the notification runs app-closed",
            ClockService::class.java.name,
            appShadow.nextStartedService?.component?.className,
        )

        press(KeyEvent.KEYCODE_DPAD_CENTER) // Pause
        assertTrue(pumpUntil { !machine.stopwatch.value.running })
        appShadow.clearStartedServices()

        press(KeyEvent.KEYCODE_DPAD_CENTER) // Resume
        assertTrue(pumpUntil { machine.stopwatch.value.running })
        assertEquals(
            "Resume raised it too",
            ClockService::class.java.name,
            appShadow.nextStartedService?.component?.className,
        )
    }

    // -- focus memory ----------------------------------------------------------

    @Test
    fun revisitingSettingsRestoresTheFocusedRow() {
        openSettings()
        repeat(6) { press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 7: Licences
        assertTrue("the Licences row is listed", present("7 ${str(R.string.settings_licences)}"))

        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("Licences pushed", pumpUntil { present(str(R.string.licences_title)) })

        press(KeyEvent.KEYCODE_BACK)
        assertTrue("back on Settings", pumpUntil { present(str(R.string.settings_title)) })

        // The selection was row 7 when the screen was left. If it were reset to
        // row 1 (an adjust row), OK would do nothing; the wait is on the Licences
        // title, which does not exist on Settings.
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("the focused row was restored", pumpUntil { present(str(R.string.licences_title)) })
    }

    // -- layout contracts ------------------------------------------------------

    @Test
    fun theEmptyAlarmsTabKeepsItsHintBarAtTheBottomWithOnlyItsOwnHints() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(pumpUntil { present(str(R.string.alarm_new_row)) })

        assertTrue("Call is documented", present("Call"))
        assertTrue("and Settings", present(str(R.string.hint_settings)))
        assertTrue("obvious OK hint is omitted", !present("OK"))
        assertTrue("obvious Tabs hint is omitted", !present("◀▶"))

        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        val hint = composeRule.onNodeWithText(str(R.string.hint_new_alarm)).getUnclippedBoundsInRoot()
        assertTrue(
            "the hint bar floats ${hint.bottom} vs root ${root.bottom}",
            hint.bottom > root.bottom - 48.dp,
        )
    }

    // -- permission-row jump intents -------------------------------------------

    /**
     * Robolectric ships no system settings package, so the full-screen action
     * has no handler by default (the reference GSI is the same). Register one
     * to model a device that has the API 34 grant page.
     */
    private fun addFullScreenGrantPage() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        shadowOf(context.packageManager).addResolveInfoForIntent(
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT),
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "com.android.settings"
                    name = "com.android.settings.Settings\$FullScreenIntentSettings"
                }
            },
        )
    }

    private fun addExactAlarmGrantPage() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        shadowOf(context.packageManager).addResolveInfoForIntent(
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM),
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "com.android.settings"
                    name = "com.android.settings.Settings\$AlarmsAndRemindersActivity"
                }
            },
        )
    }

    @Test
    fun okOnTheExactAlarmsRowLaunchesTheSystemGrantScreen() {
        addExactAlarmGrantPage()
        openSettings()
        repeat(2) { press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 3
        assertTrue(present("3 Exact alarms:", substring = true))
        appShadow.clearNextStartedActivities() // drop the launch-time permission-request intent

        press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertEquals(
            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            appShadow.nextStartedActivity?.action,
        )
    }

    @Test
    fun okOnTheNotificationsRowOpensThisAppsNotificationSettings() {
        openSettings()
        repeat(3) { press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 4
        appShadow.clearNextStartedActivities() // drop the launch-time permission-request intent

        press(KeyEvent.KEYCODE_DPAD_CENTER)

        val started = appShadow.nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, started?.action)
        assertEquals(
            "the system page must be scoped to this app",
            composeRule.activity.packageName,
            started?.getStringExtra(Settings.EXTRA_APP_PACKAGE),
        )
    }

    @Test
    fun okOnTheFullScreenRowOpensTheSystemFullScreenGrant() {
        addFullScreenGrantPage()
        openSettings()
        repeat(4) { press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 5
        appShadow.clearNextStartedActivities() // drop the launch-time permission-request intent

        press(KeyEvent.KEYCODE_DPAD_CENTER)

        val started = appShadow.nextStartedActivity
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, started?.action)
        assertEquals(
            "the system page must be scoped to this app",
            composeRule.activity.packageName,
            started?.getStringExtra(Settings.EXTRA_APP_PACKAGE),
        )
    }

    // -- the launch-time permission request ------------------------------------

    @Test
    fun theLaunchingActivityAsksForNotificationPermission() {
        val request = shadowOf(composeRule.activity).lastRequestedPermission
        assertEquals(
            "a sideloaded Android 14 install starts denied; the app must ask",
            listOf(Manifest.permission.POST_NOTIFICATIONS),
            request?.requestedPermissions?.toList(),
        )
    }

    // -- live grant rows -------------------------------------------------------

    @Test
    fun theSettingsGrantRowsFollowTheLivePlatformState() {
        openSettings()
        assertTrue(present("3 Exact alarms: Denied", substring = true))
        assertTrue(present("4 Notifications: Granted", substring = true))
        assertTrue(present("5 Alarm full-screen: Denied", substring = true))

        // Flip the platform, leave Settings and re-enter: the rows must follow.
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(composeRule.activity.getSystemService(NotificationManager::class.java))
            .setNotificationsEnabled(false)

        press(KeyEvent.KEYCODE_BACK)
        assertTrue(pumpUntil { present(str(R.string.timer_new_row)) })
        press(KeyEvent.KEYCODE_STAR)
        assertTrue(pumpUntil { present("Snooze length", substring = true) })

        assertTrue("the exact row followed the platform", pumpUntil { present("3 Exact alarms: Granted", substring = true) })
        assertTrue("the notifications row followed too", pumpUntil { present("4 Notifications: Denied", substring = true) })
    }

    // -- numbered shortcuts ----------------------------------------------------

    @Test
    fun settingsDigitShortcutsRunTheIndexedRows() {
        openSettings()

        // 7 -> Licences: an action row, so the push is visible.
        press(digit(7))
        assertTrue("digit 7 pushed Licences", pumpUntil { present(str(R.string.licences_title)) })
        press(KeyEvent.KEYCODE_BACK)
        assertTrue(pumpUntil { present(str(R.string.settings_title)) })

        // 6 -> Hint bar, an adjust row: the digit moves selection there.
        press(digit(6))
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("digit 6 selected the hint row", pumpUntil { present("6 Hint bar: Compact", substring = true) })

        // 2 -> Snooze length.
        press(digit(2))
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("digit 2 selected the snooze row", pumpUntil { present("2 Snooze length: 10 minutes", substring = true) })

        // 3/4/5 -> the permission rows' actions; clear the launch-time request
        // so nextStartedActivity is the press's own intent.
        appShadow.clearNextStartedActivities()
        addExactAlarmGrantPage()
        press(digit(3))
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, appShadow.nextStartedActivity?.action)
        press(digit(4))
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, appShadow.nextStartedActivity?.action)
        addFullScreenGrantPage()
        press(digit(5))
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, appShadow.nextStartedActivity?.action)
    }

    // -- live countdown --------------------------------------------------------

    @Test
    fun theRunningRowsCountdownTicksInTheRealComposition() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        listOf(9, 0).forEach { press(digit(it)) } // 90 s: plenty of runway
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(pumpUntil { machine.timers.value.size == 1 })
        assertTrue("the row rendered", pumpUntil { timerRowText() != null })

        // Only a live ticker can change the rendered text; the tier-3 test owns
        // the exact derivation, this owns that the real screen moves.
        val before = timerRowText()
        assertTrue(
            "the row counted down from $before",
            pumpUntil(timeoutMillis = 4_000) { timerRowText() != before },
        )
    }

    // -- tab semantics ---------------------------------------------------------

    @Test
    fun exactlyOneTabCarriesTheSelectedSemanticsAndItFollowsTheActiveTab() {
        val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        composeRule.waitForIdle()
        composeRule.onNode(isTab and hasText(str(R.string.tab_timers)) and isSelected()).assertExists()
        composeRule.onAllNodes(isTab and isSelected()).assertCountEquals(1)

        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(pumpUntil { present(str(R.string.alarm_new_row)) })

        composeRule.onNode(isTab and hasText(str(R.string.tab_alarms)) and isSelected()).assertExists()
        composeRule.onAllNodes(isTab and isSelected()).assertCountEquals(1)
    }

    // -- timer entry caps ------------------------------------------------------

    @Test
    fun theTimerEntryHoldsSixDigitsAndClampsAtNinetyNineFiftyNineFiftyNine() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_CENTER) // the new-timer row
        assertTrue(present("0:00"))

        repeat(7) { press(digit(9)) } // the seventh 9 must be refused
        assertTrue("the face is the six-digit cap", present("99:59:59"))

        // If all seven had been kept, Back would leave six nines (99:59:59);
        // keeping six leaves five, whose microwave grouping is 10:40:39.
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back proves only six digits were kept", pumpUntil { present("10:40:39") })

        press(digit(9)) // back to six nines
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(pumpUntil { machine.timers.value.size == 1 })
        assertEquals(359_999_000L, machine.timers.value.single().durationMs)
    }

    // -- stopwatch internals ---------------------------------------------------

    @Test
    fun lapWhilePausedIsRefusedByTheRealMachineAndOffersNoRow() {
        openStopwatch()
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(pumpUntil { machine.stopwatch.value.running })
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Pause
        assertTrue(pumpUntil { !machine.stopwatch.value.running })
        assertTrue("no Lap row while paused", !present(str(R.string.stopwatch_lap)))

        // The UI deliberately offers no lap affordance while paused, so this
        // drives the real singleton the screen is wired to and asserts its
        // refusal.
        machine.stopwatchLap()

        assertTrue("the real machine refused the lap", machine.stopwatch.value.laps.isEmpty())
    }

    @Test
    fun theStopwatchReadoutTicksAtCentisecondPrecision() {
        openStopwatch()
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(pumpUntil { machine.stopwatch.value.running })
        assertTrue("the readout renders", pumpUntil { stopwatchReadout() != null })

        val before = stopwatchReadout()!!
        assertTrue("the format carries centiseconds, was $before", before.matches(Regex("\\d{2}:\\d{2}\\.\\d{2}")))
        assertTrue("the readout advances", pumpUntil(timeoutMillis = 3_000) { stopwatchReadout() != before })
    }

    @Test
    fun startWhileTheStopwatchRunsIsIgnoredByTheRealMachine() {
        openStopwatch()
        press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(pumpUntil { machine.stopwatch.value.running })
        val startedAt = machine.stopwatch.value.startedAt
        Thread.sleep(10) // guarantee a later wall-clock instant for the mutation to show

        // While running the UI offers no Start row (the controls are
        // Pause/Lap/Reset), so this drives the real singleton the screen is
        // wired to and asserts its refusal.
        machine.stopwatchStart()

        assertEquals("the start instant is untouched", startedAt, machine.stopwatch.value.startedAt)
    }

    // -- licences (read-only screen) -------------------------------------------

    @Test
    fun theLicencesListScrollsToItsLastEntry() {
        openLicences()

        repeat(11) { press(KeyEvent.KEYCODE_DPAD_DOWN) } // 7 entries + margin

        assertTrue("the last entry is reachable", pumpUntil { present("JUnit 4 (test only)", substring = true) })
    }

    @Test
    fun upAtTheTopOfTheLicencesListWrapsToTheLastEntry() {
        openLicences()

        press(KeyEvent.KEYCODE_DPAD_UP)

        assertTrue("one Up from the top wraps to the end", pumpUntil { present("JUnit 4 (test only)", substring = true) })
    }

    @Test
    fun okOnTheLicencesListIsANoOp() {
        openLicences()

        press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue("still on Licences", present(str(R.string.licences_title)))
        assertTrue("and no dialog opened", !present(str(R.string.common_cancel)))
        assertTrue("with no other screen pushed", !present(str(R.string.settings_title)))

        press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back returns to Settings", pumpUntil { present(str(R.string.settings_title)) })
    }
}
