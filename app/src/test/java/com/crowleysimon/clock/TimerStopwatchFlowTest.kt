package com.crowleysimon.clock

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.service.ClockService
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.stopwatch.StopwatchState
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.timeractivity.TimerActivityRobot
import com.crowleysimon.clock.testing.robots.timeractivity.currentScreen
import com.crowleysimon.clock.testing.robots.timeractivity.openLicences
import com.crowleysimon.clock.testing.robots.timeractivity.openSettings
import com.crowleysimon.clock.testing.robots.timeractivity.openStopwatch
import com.crowleysimon.clock.testing.robots.timeractivity.popNavigator
import com.crowleysimon.clock.ui.nav.Screen
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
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
    val app = ClockAppRobot()

    @Inject lateinit var machine: ClockStateMachine

    @Inject lateinit var dao: AlarmDao

    private val clock = TimerActivityRobot(app)
    private val activity get() = app.activity

    private val appShadow get() =
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())

    private fun str(id: Int): String =
        ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun typingADurationAndOkStartsATimerTheRealMachineHolds() {
        clock.waitForIdle()
        assertTrue("Home starts on the Timers tab", clock.present(str(R.string.timer_new_row)))

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // the new-timer row
        assertTrue("the timer entry opened", clock.present("0:00"))
        // Digits group from the right: two are seconds, so `130` is 1m 30s.
        listOf(1, 3, 0).forEach { clock.press(clock.digit(it)) }
        assertTrue("130 groups as 1:30", clock.present("1:30"))

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // start

        assertTrue("the entry popped", clock.pumpUntil { clock.present(str(R.string.timer_new_row)) })
        val timer = machine.timers.value.singleOrNull()
        assertNotNull("the real machine holds the timer", timer)
        assertEquals("with the duration that was typed", 90_000L, timer!!.durationMs)
        assertTrue("and the row lists it counting down", clock.pumpUntil { clock.timerRowListed() })
    }

    @Test
    fun aThreeDigitDurationIsReadAsMinutesAndSecondsFromTheRight() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        // `130` = 1m 30s, not 2m 10s: the last two digits are always seconds.
        listOf(1, 3, 0).forEach { clock.press(clock.digit(it)) }
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue(clock.pumpUntil { machine.timers.value.size == 1 })
        assertEquals("the typed grouping reached the machine", 90_000L, machine.timers.value.single().durationMs)
    }

    @Test
    fun aFiveDigitDurationAddsTheHoursGroup() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        // `10000` = 1h 00m 00s, and the entry grows an hours label.
        listOf(1, 0, 0, 0, 0).forEach { clock.press(clock.digit(it)) }
        assertTrue("five digits show a three-group face", clock.present("1:00:00"))
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue(clock.pumpUntil { machine.timers.value.size == 1 })
        assertEquals("an hour, not ninety minutes", 3_600_000L, machine.timers.value.single().durationMs)
    }

    @Test
    fun okOnARunningTimerAsksBeforeCancellingAndConfirmingRemovesIt() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        listOf(5, 0).forEach { clock.press(clock.digit(it)) } // 5:00
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(clock.pumpUntil { machine.timers.value.size == 1 })
        clock.settle()

        // Move onto the running row and OK: cancelling must ask first.
        clock.press(KeyEvent.KEYCODE_DPAD_DOWN)
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("cancelling asks first", clock.present(str(R.string.timer_cancel_title)))
        assertEquals("and the timer is still running", 1, machine.timers.value.size)

        // The confirm dialog is an M3 AlertDialog in its own window, which the
        // activity's key dispatch does not reach under Robolectric, so its
        // button is clicked. What matters here is the consequence.
        clock.clickText(str(R.string.timer_cancel_confirm))
        clock.settle()

        assertTrue("confirming removed it from the real machine", clock.pumpUntil { machine.timers.value.isEmpty() })
        assertNull("and nothing is left running", machine.running.value)
        assertTrue("the row is gone from the tab", clock.pumpUntil { !clock.timerRowListed() })
    }

    @Test
    fun dismissingTheCancelDialogLeavesTheTimerRunning() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        listOf(5, 0).forEach { clock.press(clock.digit(it)) }
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(clock.pumpUntil { machine.timers.value.size == 1 })
        val id = machine.timers.value.single().id
        clock.settle()

        clock.press(KeyEvent.KEYCODE_DPAD_DOWN)
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // the confirm dialog
        assertTrue(clock.present(str(R.string.timer_cancel_title)))
        // The dialog is an M3 AlertDialog in its own window, which the
        // activity's key dispatch does not reach under Robolectric, so the
        // dismiss button is clicked. What matters is that declining changes
        // nothing.
        clock.clickDialogText(str(R.string.common_cancel))
        clock.settle()

        assertTrue("the dialog closed", clock.pumpUntil { !clock.present(str(R.string.timer_cancel_title)) })
        assertEquals("the timer is untouched", id, machine.timers.value.single().id)
        assertTrue("and still listed", clock.timerRowListed())
    }

    @Test
    fun aTimerOutlivesLeavingTheEntryBecauseTheMachineOwnsIt() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        listOf(4, 5).forEach { clock.press(clock.digit(it)) } // 45 s
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(clock.pumpUntil { machine.timers.value.size == 1 })
        val id = machine.timers.value.single().id
        clock.settle()

        // Leave to another tab and come back: the timer must still be there,
        // which only holds if the tab reads the shared machine rather than
        // holding its own copy.
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Alarms
        assertTrue(clock.pumpUntil { clock.present(str(R.string.tab_alarms)) })
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Stopwatch
        assertTrue(clock.pumpUntil { clock.present(str(R.string.stopwatch_start)) })
        clock.press(KeyEvent.KEYCODE_DPAD_LEFT)
        clock.press(KeyEvent.KEYCODE_DPAD_LEFT) // back to Timers
        assertTrue(clock.pumpUntil { clock.present(str(R.string.timer_new_row)) })

        assertTrue("the timer survived the tab round trip", clock.timerRowListed())
        assertEquals("and the machine still holds exactly that one", id, machine.timers.value.single().id)
    }

    @Test
    fun startingTwoTimersListsBothAndCountsThemInTheRunningSignal() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        listOf(1, 0).forEach { clock.press(clock.digit(it)) }
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(clock.pumpUntil { machine.timers.value.size == 1 })
        clock.settle()

        // Call is the timers tab's "new timer" shortcut and, unlike OK, does
        // not depend on which row happens to be focused.
        // Call is the timers tab's "new timer" shortcut. The entry may come
        // back holding the digits last typed, so erase whatever is there until
        // the face reads blank before typing the second duration.
        clock.press(KeyEvent.KEYCODE_CALL)
        var guard = 0
        while (!clock.present("0:00") && guard++ < 10) clock.press(KeyEvent.KEYCODE_BACK) // erase
        assertTrue("the second entry is open", clock.present(str(R.string.timer_unit_seconds)))
        assertTrue("and blank", clock.present("0:00"))
        listOf(2, 0).forEach { clock.press(clock.digit(it)) }
        assertTrue("20 typed as 0:20", clock.present("0:20"))
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue("two timers are held", clock.pumpUntil { machine.timers.value.size == 2 })
        assertEquals("the running signal counts both", 2, machine.running.value?.timerCount)
        // Each row's text is derived from the shared machine, so two rows
        // listing at once means the tab is reading the machine, not local state.
        val rows = clock.timerRowCount()
        assertEquals("both timers get a row", 2, rows)
    }

    @Test
    fun clearingTheTimerEntryStartsNothingAndStaysPut() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // entry opens
        assertTrue(clock.present("0:00"))

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // OK on an empty entry

        assertTrue("an empty entry does not start a timer", machine.timers.value.isEmpty())
        assertTrue("and it does not pop either", clock.present("0:00"))
        assertNull("nothing is running", machine.running.value)
    }

    /**
     * A fresh open of the entry is visit state, not remembered state: leaving
     * digits behind (here 0:12 after erasing the 3 of 1:23) must not restore
     * them on the next Call push, or OK would start a duration nobody typed.
     */
    @Test
    fun reopeningTheTimerEntryShowsTheEmptyFaceAndOkStartsNothing() {
        clock.waitForIdle()
        assertTrue("Home starts on the Timers tab", clock.present(str(R.string.timer_new_row)))

        // Visit 1: a lone Call opens the entry; type 1,2,3 and erase the 3.
        clock.press(KeyEvent.KEYCODE_CALL)
        assertTrue("the entry opened", clock.present(str(R.string.timer_unit_seconds)))
        listOf(1, 2, 3).forEach { clock.press(clock.digit(it)) }
        assertTrue("123 typed as 1:23", clock.present("1:23"))
        clock.press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back leaves 0:12 on the face", clock.present("0:12"))

        // Back out without starting anything — the root's BackHandler pops the
        // navigator and never touches the digit buffer.
        clock.popNavigator()
        clock.settle()
        assertTrue("back on the timers tab", clock.pumpUntil { clock.present(str(R.string.timer_new_row)) })
        assertTrue("nothing was started on the way out", machine.timers.value.isEmpty())

        // Visit 2: the same lone Call must open a fresh entry, not the last
        // visit's digits.
        clock.press(KeyEvent.KEYCODE_CALL)
        assertTrue("the fresh face is the empty entry", clock.pumpUntil { clock.present("0:00") })
        assertFalse("the stale 0:12 did not come back", clock.present("0:12"))

        // OK on the empty face starts nothing and stays on the entry.
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("OK started no stale timer", machine.timers.value.isEmpty())
        clock.runOnIdle {
            assertEquals("still on the entry", Screen.TimerEntry, clock.currentScreen)
        }
        assertTrue("and the entry is still showing", clock.present(str(R.string.timer_unit_seconds)))
    }

    @Test
    fun theStopwatchTabDrivesTheRealMachineThroughItsWholeLifecycle() {
        clock.openStopwatch()
        assertEquals("it starts stopped", StopwatchState(), machine.stopwatch.value)
        // The control rows are not numbered in their labels — the digit
        // shortcut indexes them by position, but the text is the bare action.
        assertTrue("and offers Start", clock.present(str(R.string.stopwatch_start)))

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue("Start put the real machine into a running run", clock.pumpUntil { machine.stopwatch.value.running })
        assertTrue("the control became Pause", clock.present(str(R.string.stopwatch_pause)))
        assertTrue("and Lap appeared", clock.present(str(R.string.stopwatch_lap)))

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Pause (row 1)
        assertTrue("Pause froze it", clock.pumpUntil { !machine.stopwatch.value.running })
        assertTrue("the control became Resume", clock.present(str(R.string.stopwatch_resume)))
        assertTrue("and Lap is gone while paused", !clock.present(str(R.string.stopwatch_lap)))
        val frozenBase = machine.stopwatch.value.baseMs

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Resume (row 1)
        assertTrue("Resume continued the same run", clock.pumpUntil { machine.stopwatch.value.running })
        assertTrue("accumulating onto the frozen base", machine.stopwatch.value.baseMs == frozenBase)

        clock.press(KeyEvent.KEYCODE_DPAD_DOWN)
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Lap (row 2 while running)
        assertTrue("a lap was recorded on the real machine", clock.pumpUntil { machine.stopwatch.value.laps.size == 1 })
        assertTrue("the run kept going", machine.stopwatch.value.running)

        clock.press(KeyEvent.KEYCODE_DPAD_DOWN)
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Reset (row 3)
        assertEquals("Reset zeroed it", StopwatchState(), machine.stopwatch.value)
        assertTrue("and Start is offered again", clock.present(str(R.string.stopwatch_start)))
        assertTrue("while Lap is gone", !clock.present(str(R.string.stopwatch_lap)))
        assertNull("with nothing left running", machine.running.value)
    }

    @Test
    fun aDigitShortcutRunsTheStopwatchControlAtThatPosition() {
        clock.openStopwatch()
        assertTrue(clock.present(str(R.string.stopwatch_start)))

        // The control rows are indexed by position for the digit shortcut even
        // though their labels carry no number: 1 is the first control.
        clock.press(clock.digit(1))

        assertTrue("digit 1 ran the first control, Start", clock.pumpUntil { machine.stopwatch.value.running })
        assertTrue("and the controls became Pause and Lap", clock.present(str(R.string.stopwatch_pause)) && clock.present(str(R.string.stopwatch_lap)))
    }

    @Test
    fun okOnALapRowDoesNotResetTheRunAndDoesNotAddALap() {
        clock.openStopwatch()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(clock.pumpUntil { machine.stopwatch.value.running })
        clock.press(KeyEvent.KEYCODE_DPAD_DOWN) // Lap
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // record one
        assertTrue(clock.pumpUntil { machine.stopwatch.value.laps.size == 1 })
        clock.settle()

        // Walk down onto the recorded lap row: lap rows are focus targets but
        // OK is a no-op on them.
        clock.press(KeyEvent.KEYCODE_DPAD_DOWN)
        clock.press(KeyEvent.KEYCODE_DPAD_DOWN)
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)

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
        clock.openStopwatch()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(clock.pumpUntil { machine.stopwatch.value.running })
        val startedAt = machine.stopwatch.value.startedAt
        clock.settle()

        clock.press(KeyEvent.KEYCODE_DPAD_LEFT) // back to Alarms
        assertTrue(clock.pumpUntil { clock.present(str(R.string.tab_alarms)) })
        assertTrue("the run continued while another tab was up", machine.stopwatch.value.running)
        assertEquals("from the same start instant", startedAt, machine.stopwatch.value.startedAt)

        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT) // back to Stopwatch
        assertTrue("the tab shows the run again", clock.pumpUntil { clock.present(str(R.string.stopwatch_pause)) })
    }

    // -- tabs ------------------------------------------------------------------

    @Test
    fun leftAndRightCycleTheThreeTabsAndWrapBothWays() {
        clock.waitForIdle()
        assertTrue("starts on Timers", clock.present(str(R.string.timer_new_row)))

        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("Right reaches Alarms", clock.present(str(R.string.alarm_new_row)))
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("Right again reaches Stopwatch", clock.present(str(R.string.stopwatch_start)))
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("Right wraps back to Timers", clock.present(str(R.string.timer_new_row)))

        clock.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("Left wraps to the last tab", clock.present(str(R.string.stopwatch_start)))
        clock.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("Left again reaches Alarms", clock.present(str(R.string.alarm_new_row)))
    }

    @Test
    fun theStopwatchSelectionSurvivesATabRoundTrip() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("on the stopwatch", clock.present(str(R.string.stopwatch_start)))

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        clock.press(KeyEvent.KEYCODE_DPAD_DOWN) // Start -> Lap
        clock.settle()

        // Leave and come back, then activate whatever row is focused. If the
        // selection reset to row 0 this is Pause and no lap is recorded.
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        clock.press(KeyEvent.KEYCODE_DPAD_LEFT)
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue(
            "OK after the round trip must still be on the remembered Lap row",
            clock.pumpUntil { machine.stopwatch.value.laps.size == 1 },
        )
    }

    @Test
    fun aHeldRightCyclesEveryTabBecauseDirectionsAreNotGuarded() {
        clock.waitForIdle()
        assertTrue(clock.present(str(R.string.timer_new_row)))

        // Two events: Timers -> Alarms -> Stopwatch. A guard would have left
        // the user on Alarms.
        clock.hold(KeyEvent.KEYCODE_DPAD_RIGHT, repeats = 1)

        assertTrue("a held Right crosses more than one tab", clock.present(str(R.string.stopwatch_start)))
    }

    @Test
    fun aHeldLeftFromTheFirstTabWrapsToTheLast() {
        clock.waitForIdle()
        assertTrue(clock.present(str(R.string.timer_new_row)))

        clock.hold(KeyEvent.KEYCODE_DPAD_LEFT, repeats = 1) // Timers -> Stopwatch -> Alarms

        assertTrue("a held Left wraps and keeps going", clock.present(str(R.string.alarm_new_row)))
    }

    @Test
    fun theSnoozeLengthSettingReachesTheRealMachineTheRingerReads() {
        assertEquals("the machine starts at the default", 5L, machine.snoozeMinutes.value)
        clock.openSettings()
        clock.press(KeyEvent.KEYCODE_DPAD_DOWN) // row 2: snooze length
        assertTrue("the row shows the default", clock.present("2 Snooze length: 5 minutes", substring = true))

        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT) // step the snooze length up

        assertTrue("the row shows the new length", clock.pumpUntil { clock.present("2 Snooze length: 10 minutes", substring = true) })
        assertTrue("and the machine's flow followed", clock.pumpUntil { machine.snoozeMinutes.value == 10L })
        assertEquals("10 minutes is a real option", 10L, machine.snoozeMinutes.value)
    }

    @Test
    fun theSnoozeLengthWrapsBothWaysThroughEveryOption() {
        clock.openSettings()
        // Snooze is row 2; Left/Right adjusts the FOCUSED row only.
        clock.press(KeyEvent.KEYCODE_DPAD_DOWN)
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT) // 10
        assertTrue(clock.pumpUntil { machine.snoozeMinutes.value == 10L })
        clock.settle()
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT) // 15
        assertTrue(clock.pumpUntil { machine.snoozeMinutes.value == 15L })
        clock.settle()
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT) // wraps to 5
        assertTrue(clock.pumpUntil { machine.snoozeMinutes.value == 5L })
        clock.settle()
        clock.press(KeyEvent.KEYCODE_DPAD_LEFT) // wraps back down to 15
        assertTrue(clock.pumpUntil { machine.snoozeMinutes.value == 15L })
        assertTrue("and the row shows it", clock.present("2 Snooze length: 15 minutes", substring = true))
    }

    @Test
    fun theHintBarStyleSettingReachesTheRealCompositionLocal() {
        assertEquals("the machine starts at the default", HintBarStyle.DEFAULT, machine.hintBarStyle.value)
        clock.openSettings()
        // The hint bar row is row 6; Left/Right adjusts the FOCUSED row only,
        // so walk down to it first.
        repeat(5) { clock.press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertTrue("focused on the hint bar row", clock.present("6 Hint bar: Default", substring = true))

        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)

        assertTrue("the row shows Compact", clock.pumpUntil { clock.present("6 Hint bar: Compact", substring = true) })
        assertEquals("and the machine's flow followed", HintBarStyle.COMPACT, machine.hintBarStyle.value)
    }

    @Test
    fun turningTheHintBarOffActuallyRemovesItFromTheRealTree() {
        clock.openSettings()
        repeat(5) { clock.press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertTrue("the adjust hint is showing before turning off", clock.present(str(R.string.hint_adjust)))
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Default -> Compact
        assertTrue(clock.pumpUntil { machine.hintBarStyle.value == HintBarStyle.COMPACT })
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Compact -> Off
        assertTrue(clock.pumpUntil { machine.hintBarStyle.value == HintBarStyle.OFF })
        assertTrue("the row reads Off", clock.present("6 Hint bar: Off", substring = true))
        // The hint bar is the screen's own `Hint · label` rows; with the style
        // OFF the bar renders nothing at all.
        assertTrue("the hint labels are gone", clock.pumpUntil { !clock.present(str(R.string.hint_adjust)) })
        assertTrue("the settings rows are still there", clock.present(str(R.string.settings_title)))
    }

    @Test
    fun okOnTheLicencesRowPushesTheReadOnlyListAndBackReturns() {
        clock.openSettings()
        repeat(6) { clock.press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 7 is Licences
        assertTrue("focused on Licences", clock.present("7 ${str(R.string.settings_licences)}"))

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue("the licences screen is up", clock.pumpUntil { clock.present(str(R.string.licences_title)) })
        assertTrue("with real entries listed", clock.present("Dagger/Hilt", substring = true))
        assertTrue("and their licences", clock.present("Apache-2.0", substring = true))

        clock.press(KeyEvent.KEYCODE_BACK)

        assertTrue("Back returns to Settings", clock.pumpUntil { clock.present(str(R.string.settings_title)) })
    }

    @Test
    fun backAtTheHomeRootDoesNotNavigateAnywhere() {
        clock.waitForIdle()
        assertTrue(clock.present(str(R.string.timer_new_row)))

        clock.press(KeyEvent.KEYCODE_BACK)

        // Nothing is pushed above Home, so Back must leave the user on Home.
        assertTrue("Home is still showing", clock.present(str(R.string.timer_new_row)))
        assertTrue("and no screen was pushed", clock.present(str(R.string.app_name)))
    }

    @Test
    fun aHeldStarOpensSettingsOnlyOnce() {
        clock.waitForIdle()
        assertTrue(clock.present(str(R.string.timer_new_row)))

        clock.hold(KeyEvent.KEYCODE_STAR, repeats = 3)

        assertTrue("`*` opened Settings", clock.pumpUntil { clock.present("Snooze length", substring = true) })
        // A stacked Settings would need two Backs to clear.
        clock.press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back is enough", clock.pumpUntil { clock.present(str(R.string.timer_new_row)) })
    }

    // -- touch taps ------------------------------------------------------------

    @Test
    fun tappingTheNewTimerRowOpensTheEntryAndTappingARunningRowAsksToCancel() {
        clock.waitForIdle()

        clock.clickText(str(R.string.timer_new_row))
        assertTrue("the tap pushed the entry", clock.pumpUntil { clock.present("0:00") })

        // A 5:00 timer, then tap its row.
        listOf(5, 0).forEach { clock.press(clock.digit(it)) }
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(clock.pumpUntil { machine.timers.value.size == 1 })
        clock.settle()

        clock.clickText("Timer · ", substring = true)
        clock.settle()

        assertTrue("the row tap asks to cancel like OK does", clock.present(str(R.string.timer_cancel_title)))
        assertEquals("and the timer is still running", 1, machine.timers.value.size)
    }

    @Test
    fun tappingAnAlarmRowTogglesItLikeOk() {
        runBlocking { dao.upsert(AlarmEntity("dawn", 6, 0, "DAILY", true, 0, 0)) }
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(clock.pumpUntil { clock.present("1 06:00 Daily ✓") })

        clock.clickText("1 06:00 Daily ✓")
        clock.settle()

        assertTrue(
            "the tap toggled the row in real Room",
            clock.pumpUntil { runBlocking { dao.findById("dawn")?.enabled } == false },
        )
    }

    @Test
    fun tappingTheStopwatchStartRowRunsTheRealMachine() {
        clock.openStopwatch()

        clock.clickText(str(R.string.stopwatch_start))
        clock.settle()

        assertTrue("the tap started the real stopwatch", clock.pumpUntil { machine.stopwatch.value.running })
    }

    @Test
    fun stopwatchStartAndResumeRaiseTheForegroundService() {
        clock.openStopwatch()
        val appShadow = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
        appShadow.clearStartedServices()

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(clock.pumpUntil { machine.stopwatch.value.running })
        assertEquals(
            "Start raised the service so the notification runs app-closed",
            ClockService::class.java.name,
            appShadow.nextStartedService?.component?.className,
        )

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Pause
        assertTrue(clock.pumpUntil { !machine.stopwatch.value.running })
        appShadow.clearStartedServices()

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Resume
        assertTrue(clock.pumpUntil { machine.stopwatch.value.running })
        assertEquals(
            "Resume raised it too",
            ClockService::class.java.name,
            appShadow.nextStartedService?.component?.className,
        )
    }

    // -- focus memory ----------------------------------------------------------

    @Test
    fun revisitingSettingsRestoresTheFocusedRow() {
        clock.openSettings()
        repeat(6) { clock.press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 7: Licences
        assertTrue("the Licences row is listed", clock.present("7 ${str(R.string.settings_licences)}"))

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("Licences pushed", clock.pumpUntil { clock.present(str(R.string.licences_title)) })

        clock.press(KeyEvent.KEYCODE_BACK)
        assertTrue("back on Settings", clock.pumpUntil { clock.present(str(R.string.settings_title)) })

        // The selection was row 7 when the screen was left. If it were reset to
        // row 1 (an adjust row), OK would do nothing; the wait is on the Licences
        // title, which does not exist on Settings.
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("the focused row was restored", clock.pumpUntil { clock.present(str(R.string.licences_title)) })
    }

    // -- layout contracts ------------------------------------------------------

    @Test
    fun theEmptyAlarmsTabKeepsItsHintBarAtTheBottomWithOnlyItsOwnHints() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(clock.pumpUntil { clock.present(str(R.string.alarm_new_row)) })

        assertTrue("Call is documented", clock.present("Call"))
        assertTrue("and Settings", clock.present(str(R.string.hint_settings)))
        assertTrue("obvious OK hint is omitted", !clock.present("OK"))
        assertTrue("obvious Tabs hint is omitted", !clock.present("◀▶"))

        val root = clock.rootBounds()
        val hint = clock.boundsOfText(str(R.string.hint_new_alarm))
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
        clock.openSettings()
        repeat(2) { clock.press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 3
        assertTrue(clock.present("3 Exact alarms:", substring = true))
        appShadow.clearNextStartedActivities() // drop the launch-time permission-request intent

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertEquals(
            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            appShadow.nextStartedActivity?.action,
        )
    }

    @Test
    fun okOnTheNotificationsRowOpensThisAppsNotificationSettings() {
        clock.openSettings()
        repeat(3) { clock.press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 4
        appShadow.clearNextStartedActivities() // drop the launch-time permission-request intent

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)

        val started = appShadow.nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, started?.action)
        assertEquals(
            "the system page must be scoped to this app",
            activity.packageName,
            started?.getStringExtra(Settings.EXTRA_APP_PACKAGE),
        )
    }

    @Test
    fun okOnTheFullScreenRowOpensTheSystemFullScreenGrant() {
        addFullScreenGrantPage()
        clock.openSettings()
        repeat(4) { clock.press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 5
        appShadow.clearNextStartedActivities() // drop the launch-time permission-request intent

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)

        val started = appShadow.nextStartedActivity
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, started?.action)
        assertEquals(
            "the system page must be scoped to this app",
            activity.packageName,
            started?.getStringExtra(Settings.EXTRA_APP_PACKAGE),
        )
    }

    // -- the launch-time permission request ------------------------------------

    @Test
    fun theLaunchingActivityAsksForNotificationPermission() {
        val request = shadowOf(activity).lastRequestedPermission
        assertEquals(
            "a sideloaded Android 14 install starts denied; the app must ask",
            listOf(Manifest.permission.POST_NOTIFICATIONS),
            request?.requestedPermissions?.toList(),
        )
    }

    // -- live grant rows -------------------------------------------------------

    @Test
    fun theSettingsGrantRowsFollowTheLivePlatformState() {
        clock.openSettings()
        assertTrue(clock.present("3 Exact alarms: Denied", substring = true))
        assertTrue(clock.present("4 Notifications: Granted", substring = true))
        assertTrue(clock.present("5 Alarm full-screen: Denied", substring = true))

        // Flip the platform, leave Settings and re-enter: the rows must follow.
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(activity.getSystemService(NotificationManager::class.java))
            .setNotificationsEnabled(false)

        clock.press(KeyEvent.KEYCODE_BACK)
        assertTrue(clock.pumpUntil { clock.present(str(R.string.timer_new_row)) })
        clock.press(KeyEvent.KEYCODE_STAR)
        assertTrue(clock.pumpUntil { clock.present("Snooze length", substring = true) })

        assertTrue("the exact row followed the platform", clock.pumpUntil { clock.present("3 Exact alarms: Granted", substring = true) })
        assertTrue("the notifications row followed too", clock.pumpUntil { clock.present("4 Notifications: Denied", substring = true) })
    }

    // -- numbered shortcuts ----------------------------------------------------

    @Test
    fun settingsDigitShortcutsRunTheIndexedRows() {
        clock.openSettings()

        // 7 -> Licences: an action row, so the push is visible.
        clock.press(clock.digit(7))
        assertTrue("digit 7 pushed Licences", clock.pumpUntil { clock.present(str(R.string.licences_title)) })
        clock.press(KeyEvent.KEYCODE_BACK)
        assertTrue(clock.pumpUntil { clock.present(str(R.string.settings_title)) })

        // 6 -> Hint bar, an adjust row: the digit moves selection there.
        clock.press(clock.digit(6))
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("digit 6 selected the hint row", clock.pumpUntil { clock.present("6 Hint bar: Compact", substring = true) })

        // 2 -> Snooze length.
        clock.press(clock.digit(2))
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("digit 2 selected the snooze row", clock.pumpUntil { clock.present("2 Snooze length: 10 minutes", substring = true) })

        // 3/4/5 -> the permission rows' actions; clear the launch-time request
        // so nextStartedActivity is the press's own intent.
        appShadow.clearNextStartedActivities()
        addExactAlarmGrantPage()
        clock.press(clock.digit(3))
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, appShadow.nextStartedActivity?.action)
        clock.press(clock.digit(4))
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, appShadow.nextStartedActivity?.action)
        addFullScreenGrantPage()
        clock.press(clock.digit(5))
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, appShadow.nextStartedActivity?.action)
    }

    // -- live countdown --------------------------------------------------------

    @Test
    fun theRunningRowsCountdownTicksInTheRealComposition() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        listOf(9, 0).forEach { clock.press(clock.digit(it)) } // 90 s: plenty of runway
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(clock.pumpUntil { machine.timers.value.size == 1 })
        assertTrue("the row rendered", clock.pumpUntil { clock.timerRowText() != null })

        // Only a live ticker can change the rendered text; the tier-3 test owns
        // the exact derivation, this owns that the real screen moves.
        val before = clock.timerRowText()
        assertTrue(
            "the row counted down from $before",
            clock.pumpUntil(timeoutMillis = 4_000) { clock.timerRowText() != before },
        )
    }

    // -- tab semantics ---------------------------------------------------------

    @Test
    fun exactlyOneTabCarriesTheSelectedSemanticsAndItFollowsTheActiveTab() {
        clock.waitForIdle()
        clock.assertSelectedTab(str(R.string.tab_timers))
        clock.assertExactlyOneSelectedTab()

        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(clock.pumpUntil { clock.present(str(R.string.alarm_new_row)) })

        clock.assertSelectedTab(str(R.string.tab_alarms))
        clock.assertExactlyOneSelectedTab()
    }

    // -- timer entry caps ------------------------------------------------------

    @Test
    fun theTimerEntryHoldsSixDigitsAndClampsAtNinetyNineFiftyNineFiftyNine() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // the new-timer row
        assertTrue(clock.present("0:00"))

        repeat(7) { clock.press(clock.digit(9)) } // the seventh 9 must be refused
        assertTrue("the face is the six-digit cap", clock.present("99:59:59"))

        // If all seven had been kept, Back would leave six nines (99:59:59);
        // keeping six leaves five, whose microwave grouping is 10:40:39.
        clock.press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back proves only six digits were kept", clock.pumpUntil { clock.present("10:40:39") })

        clock.press(clock.digit(9)) // back to six nines
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(clock.pumpUntil { machine.timers.value.size == 1 })
        assertEquals(359_999_000L, machine.timers.value.single().durationMs)
    }

    // -- stopwatch internals ---------------------------------------------------

    @Test
    fun lapWhilePausedIsRefusedByTheRealMachineAndOffersNoRow() {
        clock.openStopwatch()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(clock.pumpUntil { machine.stopwatch.value.running })
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Pause
        assertTrue(clock.pumpUntil { !machine.stopwatch.value.running })
        assertTrue("no Lap row while paused", !clock.present(str(R.string.stopwatch_lap)))

        // The UI deliberately offers no lap affordance while paused, so this
        // drives the real singleton the screen is wired to and asserts its
        // refusal.
        machine.stopwatchLap()

        assertTrue("the real machine refused the lap", machine.stopwatch.value.laps.isEmpty())
    }

    @Test
    fun theStopwatchReadoutTicksAtCentisecondPrecision() {
        clock.openStopwatch()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(clock.pumpUntil { machine.stopwatch.value.running })
        assertTrue("the readout renders", clock.pumpUntil { clock.stopwatchReadout() != null })

        val before = clock.stopwatchReadout()!!
        assertTrue("the format carries centiseconds, was $before", before.matches(Regex("\\d{2}:\\d{2}\\.\\d{2}")))
        assertTrue("the readout advances", clock.pumpUntil(timeoutMillis = 3_000) { clock.stopwatchReadout() != before })
    }

    @Test
    fun startWhileTheStopwatchRunsIsIgnoredByTheRealMachine() {
        clock.openStopwatch()
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(clock.pumpUntil { machine.stopwatch.value.running })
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
        clock.openLicences()

        repeat(11) { clock.press(KeyEvent.KEYCODE_DPAD_DOWN) } // 7 entries + margin

        assertTrue("the last entry is reachable", clock.pumpUntil { clock.present("JUnit 4 (test only)", substring = true) })
    }

    @Test
    fun upAtTheTopOfTheLicencesListWrapsToTheLastEntry() {
        clock.openLicences()

        clock.press(KeyEvent.KEYCODE_DPAD_UP)

        assertTrue("one Up from the top wraps to the end", clock.pumpUntil { clock.present("JUnit 4 (test only)", substring = true) })
    }

    @Test
    fun okOnTheLicencesListIsANoOp() {
        clock.openLicences()

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue("still on Licences", clock.present(str(R.string.licences_title)))
        assertTrue("and no dialog opened", !clock.present(str(R.string.common_cancel)))
        assertTrue("with no other screen pushed", !clock.present(str(R.string.settings_title)))

        clock.press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back returns to Settings", clock.pumpUntil { clock.present(str(R.string.settings_title)) })
    }
}
