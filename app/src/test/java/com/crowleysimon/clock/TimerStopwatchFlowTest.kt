package com.crowleysimon.clock

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.provider.Settings
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.service.ClockService
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.stopwatch.StopwatchState
import com.crowleysimon.clock.testing.robots.AlarmsRobot
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.HomeRobot
import com.crowleysimon.clock.testing.robots.SettingsRobot
import com.crowleysimon.clock.testing.robots.StopwatchRobot
import com.crowleysimon.clock.testing.robots.TimerEntryRobot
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
    val app = ClockAppRobot(defaultTimeoutMillis = 5_000)

    private val home = HomeRobot(app)
    private val timerEntry = TimerEntryRobot(app)
    private val stopwatch = StopwatchRobot(app)
    private val alarms = AlarmsRobot(app)
    private val settings = SettingsRobot(app)

    @Inject lateinit var machine: ClockStateMachine

    @Inject lateinit var dao: AlarmDao

    private val activity get() = app.activity

    private val appShadow get() =
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @Test
    fun typingADurationAndOkStartsATimerTheRealMachineHolds() {
        app.waitForIdle()
        assertTrue("Home starts on the Timers tab", home.isOnTimersTab())

        timerEntry.openViaNewRow()
        // Digits group from the right: two are seconds, so `130` is 1m 30s.
        timerEntry.typeDigits(1, 3, 0)
        assertTrue("130 groups as 1:30", timerEntry.showsDuration("1:30"))

        timerEntry.confirm()

        assertTrue("the entry popped", home.awaitTimersTab())
        val timer = machine.timers.value.singleOrNull()
        assertNotNull("the real machine holds the timer", timer)
        assertEquals("with the duration that was typed", 90_000L, timer!!.durationMs)
        assertTrue("and the row lists it counting down", home.awaitTimerRow())
    }

    @Test
    fun aThreeDigitDurationIsReadAsMinutesAndSecondsFromTheRight() {
        app.waitForIdle()
        timerEntry.openViaNewRow()
        // `130` = 1m 30s, not 2m 10s: the last two digits are always seconds.
        timerEntry.typeDigits(1, 3, 0)
        timerEntry.confirm()

        assertTrue(app.pumpUntil { machine.timers.value.size == 1 })
        assertEquals("the typed grouping reached the machine", 90_000L, machine.timers.value.single().durationMs)
    }

    @Test
    fun aFiveDigitDurationAddsTheHoursGroup() {
        app.waitForIdle()
        timerEntry.openViaNewRow()
        // `10000` = 1h 00m 00s, and the entry grows an hours label.
        timerEntry.typeDigits(1, 0, 0, 0, 0)
        assertTrue("five digits show a three-group face", timerEntry.showsDuration("1:00:00"))
        timerEntry.confirm()

        assertTrue(app.pumpUntil { machine.timers.value.size == 1 })
        assertEquals("an hour, not ninety minutes", 3_600_000L, machine.timers.value.single().durationMs)
    }

    @Test
    fun okOnARunningTimerAsksBeforeCancellingAndConfirmingRemovesIt() {
        app.waitForIdle()
        timerEntry.openViaNewRow()
        timerEntry.typeDigits(5, 0) // 5:00
        timerEntry.confirm()
        assertTrue(app.pumpUntil { machine.timers.value.size == 1 })
        app.settle()

        // Move onto the running row and OK: cancelling must ask first.
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("cancelling asks first", home.isCancelTimerDialogShown())
        assertEquals("and the timer is still running", 1, machine.timers.value.size)

        // The confirm dialog is an M3 AlertDialog in its own window, which the
        // activity's key dispatch does not reach under Robolectric, so its
        // button is clicked. What matters here is the consequence.
        home.confirmCancelTimer()

        assertTrue("confirming removed it from the real machine", app.pumpUntil { machine.timers.value.isEmpty() })
        assertNull("and nothing is left running", machine.running.value)
        assertTrue("the row is gone from the tab", home.awaitNoTimerRow())
    }

    @Test
    fun dismissingTheCancelDialogLeavesTheTimerRunning() {
        app.waitForIdle()
        timerEntry.openViaNewRow()
        timerEntry.typeDigits(5, 0)
        timerEntry.confirm()
        assertTrue(app.pumpUntil { machine.timers.value.size == 1 })
        val id = machine.timers.value.single().id
        app.settle()

        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // the confirm dialog
        assertTrue(home.isCancelTimerDialogShown())
        // The dialog is an M3 AlertDialog in its own window, which the
        // activity's key dispatch does not reach under Robolectric, so the
        // dismiss button is clicked. What matters is that declining changes
        // nothing.
        home.dismissCancelTimer()

        assertTrue("the dialog closed", home.awaitCancelTimerDialogClosed())
        assertEquals("the timer is untouched", id, machine.timers.value.single().id)
        assertTrue("and still listed", home.hasTimerRow())
    }

    @Test
    fun aTimerOutlivesLeavingTheEntryBecauseTheMachineOwnsIt() {
        app.waitForIdle()
        timerEntry.openViaNewRow()
        timerEntry.typeDigits(4, 5) // 45 s
        timerEntry.confirm()
        assertTrue(app.pumpUntil { machine.timers.value.size == 1 })
        val id = machine.timers.value.single().id
        app.settle()

        // Leave to another tab and come back: the timer must still be there,
        // which only holds if the tab reads the shared machine rather than
        // holding its own copy.
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Alarms
        assertTrue(home.awaitAlarmsTabHeader())
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Stopwatch
        assertTrue(stopwatch.awaitStartShown())
        app.press(KeyEvent.KEYCODE_DPAD_LEFT)
        app.press(KeyEvent.KEYCODE_DPAD_LEFT) // back to Timers
        assertTrue(home.awaitTimersTab())

        assertTrue("the timer survived the tab round trip", home.hasTimerRow())
        assertEquals("and the machine still holds exactly that one", id, machine.timers.value.single().id)
    }

    @Test
    fun startingTwoTimersListsBothAndCountsThemInTheRunningSignal() {
        app.waitForIdle()
        timerEntry.openViaNewRow()
        timerEntry.typeDigits(1, 0)
        timerEntry.confirm()
        assertTrue(app.pumpUntil { machine.timers.value.size == 1 })
        app.settle()

        // Call is the timers tab's "new timer" shortcut. The entry may come
        // back holding the digits last typed, so erase whatever is there until
        // the face reads blank before typing the second duration.
        app.press(KeyEvent.KEYCODE_CALL)
        timerEntry.clear()
        assertTrue("the second entry is open", timerEntry.isOpen())
        assertTrue("and blank", timerEntry.isEmpty())
        timerEntry.typeDigits(2, 0)
        assertTrue("20 typed as 0:20", timerEntry.showsDuration("0:20"))
        timerEntry.confirm()

        assertTrue("two timers are held", app.pumpUntil { machine.timers.value.size == 2 })
        assertEquals("the running signal counts both", 2, machine.running.value?.timerCount)
        // Each row's text is derived from the shared machine, so two rows
        // listing at once means the tab is reading the machine, not local state.
        assertEquals("both timers get a row", 2, home.timerRowCount())
    }

    @Test
    fun clearingTheTimerEntryStartsNothingAndStaysPut() {
        app.waitForIdle()
        timerEntry.openViaNewRow()

        timerEntry.confirm() // OK on an empty entry

        assertTrue("an empty entry does not start a timer", machine.timers.value.isEmpty())
        assertTrue("and it does not pop either", timerEntry.isEmpty())
        assertNull("nothing is running", machine.running.value)
    }

    /**
     * A fresh open of the entry is visit state, not remembered state: leaving
     * digits behind (here 0:12 after erasing the 3 of 1:23) must not restore
     * them on the next Call push, or OK would start a duration nobody typed.
     */
    @Test
    fun reopeningTheTimerEntryShowsTheEmptyFaceAndOkStartsNothing() {
        app.waitForIdle()
        assertTrue("Home starts on the Timers tab", home.isOnTimersTab())

        // Visit 1: a lone Call opens the entry; type 1,2,3 and erase the 3.
        app.press(KeyEvent.KEYCODE_CALL)
        assertTrue("the entry opened", timerEntry.isOpen())
        timerEntry.typeDigits(1, 2, 3)
        assertTrue("123 typed as 1:23", timerEntry.showsDuration("1:23"))
        timerEntry.eraseDigit()
        assertTrue("one Back leaves 0:12 on the face", timerEntry.showsDuration("0:12"))

        // Back out without starting anything — the root's BackHandler pops the
        // navigator and never touches the digit buffer.
        app.popNavigator()
        assertTrue("back on the timers tab", home.awaitTimersTab())
        assertTrue("nothing was started on the way out", machine.timers.value.isEmpty())

        // Visit 2: the same lone Call must open a fresh entry, not the last
        // visit's digits.
        app.press(KeyEvent.KEYCODE_CALL)
        assertTrue("the fresh face is the empty entry", timerEntry.awaitEmpty())
        assertFalse("the stale 0:12 did not come back", timerEntry.showsDuration("0:12"))

        // OK on the empty face starts nothing and stays on the entry.
        timerEntry.confirm()
        assertTrue("OK started no stale timer", machine.timers.value.isEmpty())
        app.runOnIdle {
            assertEquals("still on the entry", Screen.TimerEntry, app.currentScreen)
        }
        assertTrue("and the entry is still showing", timerEntry.isOpen())
    }

    @Test
    fun theStopwatchTabDrivesTheRealMachineThroughItsWholeLifecycle() {
        stopwatch.open()
        assertEquals("it starts stopped", StopwatchState(), machine.stopwatch.value)
        // The control rows are not numbered in their labels — the digit
        // shortcut indexes them by position, but the text is the bare action.
        assertTrue("and offers Start", stopwatch.isStartShown())

        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue("Start put the real machine into a running run", app.pumpUntil { machine.stopwatch.value.running })
        assertTrue("the control became Pause", stopwatch.isPauseShown())
        assertTrue("and Lap appeared", stopwatch.isLapShown())

        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Pause (row 1)
        assertTrue("Pause froze it", app.pumpUntil { !machine.stopwatch.value.running })
        assertTrue("the control became Resume", stopwatch.isResumeShown())
        assertTrue("and Lap is gone while paused", !stopwatch.isLapShown())
        val frozenBase = machine.stopwatch.value.baseMs

        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Resume (row 1)
        assertTrue("Resume continued the same run", app.pumpUntil { machine.stopwatch.value.running })
        assertTrue("accumulating onto the frozen base", machine.stopwatch.value.baseMs == frozenBase)

        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Lap (row 2 while running)
        assertTrue("a lap was recorded on the real machine", app.pumpUntil { machine.stopwatch.value.laps.size == 1 })
        assertTrue("the run kept going", machine.stopwatch.value.running)

        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Reset (row 3)
        assertEquals("Reset zeroed it", StopwatchState(), machine.stopwatch.value)
        assertTrue("and Start is offered again", stopwatch.isStartShown())
        assertTrue("while Lap is gone", !stopwatch.isLapShown())
        assertNull("with nothing left running", machine.running.value)
    }

    @Test
    fun aDigitShortcutRunsTheStopwatchControlAtThatPosition() {
        stopwatch.open()
        assertTrue(stopwatch.isStartShown())

        // The control rows are indexed by position for the digit shortcut even
        // though their labels carry no number: 1 is the first control.
        stopwatch.activateControl(1)

        assertTrue("digit 1 ran the first control, Start", app.pumpUntil { machine.stopwatch.value.running })
        assertTrue("and the controls became Pause and Lap", stopwatch.isPauseShown() && stopwatch.isLapShown())
    }

    @Test
    fun okOnALapRowDoesNotResetTheRunAndDoesNotAddALap() {
        stopwatch.open()
        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(app.pumpUntil { machine.stopwatch.value.running })
        app.press(KeyEvent.KEYCODE_DPAD_DOWN) // Lap
        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // record one
        assertTrue(app.pumpUntil { machine.stopwatch.value.laps.size == 1 })
        app.settle()

        // Walk down onto the recorded lap row: lap rows are focus targets but
        // OK is a no-op on them.
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertNotEquals("the run was not reset", StopwatchState(), machine.stopwatch.value)
        assertEquals("and no lap was added", 1, machine.stopwatch.value.laps.size)
    }

    @Test
    fun theStopwatchKeepsRunningWhenTheUserLeavesTheTab() {
        stopwatch.open()
        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(app.pumpUntil { machine.stopwatch.value.running })
        val startedAt = machine.stopwatch.value.startedAt
        app.settle()

        app.press(KeyEvent.KEYCODE_DPAD_LEFT) // back to Alarms
        assertTrue(home.awaitAlarmsTabHeader())
        assertTrue("the run continued while another tab was up", machine.stopwatch.value.running)
        assertEquals("from the same start instant", startedAt, machine.stopwatch.value.startedAt)

        app.press(KeyEvent.KEYCODE_DPAD_RIGHT) // back to Stopwatch
        assertTrue("the tab shows the run again", stopwatch.awaitPauseShown())
    }

    // -- tabs ------------------------------------------------------------------

    @Test
    fun leftAndRightCycleTheThreeTabsAndWrapBothWays() {
        app.waitForIdle()
        assertTrue("starts on Timers", home.isOnTimersTab())

        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("Right reaches Alarms", home.isOnAlarmsTab())
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("Right again reaches Stopwatch", home.isOnStopwatchTab())
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("Right wraps back to Timers", home.isOnTimersTab())

        app.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("Left wraps to the last tab", home.isOnStopwatchTab())
        app.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("Left again reaches Alarms", home.isOnAlarmsTab())
    }

    @Test
    fun theStopwatchSelectionSurvivesATabRoundTrip() {
        stopwatch.open()

        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        app.press(KeyEvent.KEYCODE_DPAD_DOWN) // Start -> Lap
        app.settle()

        // Leave and come back, then activate whatever row is focused. If the
        // selection reset to row 0 this is Pause and no lap is recorded.
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        app.press(KeyEvent.KEYCODE_DPAD_LEFT)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue(
            "OK after the round trip must still be on the remembered Lap row",
            app.pumpUntil { machine.stopwatch.value.laps.size == 1 },
        )
    }

    @Test
    fun aHeldRightCyclesEveryTabBecauseDirectionsAreNotGuarded() {
        app.waitForIdle()
        assertTrue(home.isOnTimersTab())

        // Two events: Timers -> Alarms -> Stopwatch. A guard would have left
        // the user on Alarms.
        app.hold(KeyEvent.KEYCODE_DPAD_RIGHT, repeats = 1)

        assertTrue("a held Right crosses more than one tab", home.isOnStopwatchTab())
    }

    @Test
    fun aHeldLeftFromTheFirstTabWrapsToTheLast() {
        app.waitForIdle()
        assertTrue(home.isOnTimersTab())

        app.hold(KeyEvent.KEYCODE_DPAD_LEFT, repeats = 1) // Timers -> Stopwatch -> Alarms

        assertTrue("a held Left wraps and keeps going", home.isOnAlarmsTab())
    }

    @Test
    fun theSnoozeLengthSettingReachesTheRealMachineTheRingerReads() {
        assertEquals("the machine starts at the default", 5L, machine.snoozeMinutes.value)
        settings.open()
        app.press(KeyEvent.KEYCODE_DPAD_DOWN) // row 2: snooze length
        assertTrue("the row shows the default", settings.showsRow("2 Snooze length: 5 minutes"))

        settings.stepFocusedNext() // step the snooze length up

        assertTrue("the row shows the new length", settings.awaitRow("2 Snooze length: 10 minutes"))
        assertTrue("and the machine's flow followed", app.pumpUntil { machine.snoozeMinutes.value == 10L })
        assertEquals("10 minutes is a real option", 10L, machine.snoozeMinutes.value)
    }

    @Test
    fun theSnoozeLengthWrapsBothWaysThroughEveryOption() {
        settings.open()
        // Snooze is row 2; Left/Right adjusts the FOCUSED row only.
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        settings.stepFocusedNext() // 10
        assertTrue(app.pumpUntil { machine.snoozeMinutes.value == 10L })
        app.settle()
        settings.stepFocusedNext() // 15
        assertTrue(app.pumpUntil { machine.snoozeMinutes.value == 15L })
        app.settle()
        settings.stepFocusedNext() // wraps to 5
        assertTrue(app.pumpUntil { machine.snoozeMinutes.value == 5L })
        app.settle()
        settings.stepFocusedPrevious() // wraps back down to 15
        assertTrue(app.pumpUntil { machine.snoozeMinutes.value == 15L })
        assertTrue("and the row shows it", settings.showsRow("2 Snooze length: 15 minutes"))
    }

    @Test
    fun theHintBarStyleSettingReachesTheRealCompositionLocal() {
        assertEquals("the machine starts at the default", HintBarStyle.DEFAULT, machine.hintBarStyle.value)
        settings.open()
        // The hint bar row is row 6; Left/Right adjusts the FOCUSED row only,
        // so walk down to it first.
        repeat(5) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertTrue("focused on the hint bar row", settings.showsRow("6 Hint bar: Default"))

        settings.stepFocusedNext()

        assertTrue("the row shows Compact", settings.awaitRow("6 Hint bar: Compact"))
        assertEquals("and the machine's flow followed", HintBarStyle.COMPACT, machine.hintBarStyle.value)
    }

    @Test
    fun turningTheHintBarOffActuallyRemovesItFromTheRealTree() {
        settings.open()
        repeat(5) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertTrue("the adjust hint is showing before turning off", settings.isAdjustHintVisible())
        settings.stepFocusedNext() // Default -> Compact
        assertTrue(app.pumpUntil { machine.hintBarStyle.value == HintBarStyle.COMPACT })
        settings.stepFocusedNext() // Compact -> Off
        assertTrue(app.pumpUntil { machine.hintBarStyle.value == HintBarStyle.OFF })
        assertTrue("the row reads Off", settings.showsRow("6 Hint bar: Off"))
        assertTrue("the hint labels are gone", settings.awaitAdjustHintHidden())
        assertTrue("the settings rows are still there", settings.isTitleShown())
    }

    @Test
    fun okOnTheLicencesRowPushesTheReadOnlyListAndBackReturns() {
        settings.open()
        repeat(6) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 7 is Licences
        assertTrue("focused on Licences", settings.showsRow("7 ${app.string(R.string.settings_licences)}", substring = false))

        settings.activateFocused()

        assertTrue("the licences screen is up", settings.awaitLicencesOpen())
        assertTrue("with real entries listed", settings.showsLicenceEntry("Dagger/Hilt"))
        assertTrue("and their licences", settings.showsLicenceEntry("Apache-2.0"))

        app.press(KeyEvent.KEYCODE_BACK)

        assertTrue("Back returns to Settings", settings.awaitTitleShown())
    }

    @Test
    fun backAtTheHomeRootDoesNotNavigateAnywhere() {
        app.waitForIdle()
        assertTrue(home.isOnTimersTab())

        app.press(KeyEvent.KEYCODE_BACK)

        // Nothing is pushed above Home, so Back must leave the user on Home.
        assertTrue("Home is still showing", home.isOnTimersTab())
        assertTrue("and no screen was pushed", home.isAppNameShown())
    }

    @Test
    fun aHeldStarOpensSettingsOnlyOnce() {
        app.waitForIdle()
        assertTrue(home.isOnTimersTab())

        app.hold(KeyEvent.KEYCODE_STAR, repeats = 3)

        assertTrue("`*` opened Settings", settings.awaitOpen())
        // A stacked Settings would need two Backs to clear.
        app.press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back is enough", home.awaitTimersTab())
    }

    // -- touch taps ------------------------------------------------------------

    @Test
    fun tappingTheNewTimerRowOpensTheEntryAndTappingARunningRowAsksToCancel() {
        app.waitForIdle()

        home.tapNewTimerRow()
        assertTrue("the tap pushed the entry", timerEntry.awaitEmpty())

        // A 5:00 timer, then tap its row.
        timerEntry.typeDigits(5, 0)
        timerEntry.confirm()
        assertTrue(app.pumpUntil { machine.timers.value.size == 1 })
        app.settle()

        home.tapFirstTimerRow()

        assertTrue("the row tap asks to cancel like OK does", home.isCancelTimerDialogShown())
        assertEquals("and the timer is still running", 1, machine.timers.value.size)
    }

    @Test
    fun tappingAnAlarmRowTogglesItLikeOk() {
        alarms.seed(dao, AlarmEntity("dawn", 6, 0, "DAILY", true, 0, 0))
        alarms.openTab()
        assertTrue(alarms.awaitRow("1 06:00 Daily ✓"))

        alarms.tapRow("1 06:00 Daily ✓")

        assertTrue(
            "the tap toggled the row in real Room",
            app.pumpUntil { runBlocking { dao.findById("dawn")?.enabled } == false },
        )
    }

    @Test
    fun tappingTheStopwatchStartRowRunsTheRealMachine() {
        stopwatch.open()

        stopwatch.tapStart()

        assertTrue("the tap started the real stopwatch", app.pumpUntil { machine.stopwatch.value.running })
    }

    @Test
    fun stopwatchStartAndResumeRaiseTheForegroundService() {
        stopwatch.open()
        val appShadow = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())
        appShadow.clearStartedServices()

        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(app.pumpUntil { machine.stopwatch.value.running })
        assertEquals(
            "Start raised the service so the notification runs app-closed",
            ClockService::class.java.name,
            appShadow.nextStartedService?.component?.className,
        )

        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Pause
        assertTrue(app.pumpUntil { !machine.stopwatch.value.running })
        appShadow.clearStartedServices()

        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Resume
        assertTrue(app.pumpUntil { machine.stopwatch.value.running })
        assertEquals(
            "Resume raised it too",
            ClockService::class.java.name,
            appShadow.nextStartedService?.component?.className,
        )
    }

    // -- focus memory ----------------------------------------------------------

    @Test
    fun revisitingSettingsRestoresTheFocusedRow() {
        settings.open()
        repeat(6) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 7: Licences
        assertTrue("the Licences row is listed", settings.showsRow("7 ${app.string(R.string.settings_licences)}", substring = false))

        settings.activateFocused()
        assertTrue("Licences pushed", settings.awaitLicencesOpen())

        app.press(KeyEvent.KEYCODE_BACK)
        assertTrue("back on Settings", settings.awaitTitleShown())

        // The selection was row 7 when the screen was left. If it were reset to
        // row 1 (an adjust row), OK would do nothing; the wait is on the Licences
        // title, which does not exist on Settings.
        settings.activateFocused()
        assertTrue("the focused row was restored", settings.awaitLicencesOpen())
    }

    // -- layout contracts ------------------------------------------------------

    @Test
    fun theEmptyAlarmsTabKeepsItsHintBarAtTheBottomWithOnlyItsOwnHints() {
        app.waitForIdle()
        alarms.openTab()
        assertTrue(alarms.awaitTab())

        alarms.assertEmptyTabHintBarAtBottom()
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
        settings.open()
        repeat(2) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 3
        assertTrue(settings.showsRow("3 Exact alarms:"))
        appShadow.clearNextStartedActivities() // drop the launch-time permission-request intent

        settings.activateFocused()

        assertEquals(
            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            appShadow.nextStartedActivity?.action,
        )
    }

    @Test
    fun okOnTheNotificationsRowOpensThisAppsNotificationSettings() {
        settings.open()
        repeat(3) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 4
        appShadow.clearNextStartedActivities() // drop the launch-time permission-request intent

        settings.activateFocused()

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
        settings.open()
        repeat(4) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) } // row 5
        appShadow.clearNextStartedActivities() // drop the launch-time permission-request intent

        settings.activateFocused()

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
        settings.open()
        assertTrue(settings.showsRow("3 Exact alarms: Denied"))
        assertTrue(settings.showsRow("4 Notifications: Granted"))
        assertTrue(settings.showsRow("5 Alarm full-screen: Denied"))

        // Flip the platform, leave Settings and re-enter: the rows must follow.
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(activity.getSystemService(NotificationManager::class.java))
            .setNotificationsEnabled(false)

        app.press(KeyEvent.KEYCODE_BACK)
        assertTrue(home.awaitTimersTab())
        app.press(KeyEvent.KEYCODE_STAR)
        assertTrue(settings.awaitOpen())

        assertTrue("the exact row followed the platform", settings.awaitRow("3 Exact alarms: Granted"))
        assertTrue("the notifications row followed too", settings.awaitRow("4 Notifications: Denied"))
    }

    // -- numbered shortcuts ----------------------------------------------------

    @Test
    fun settingsDigitShortcutsRunTheIndexedRows() {
        settings.open()

        // 7 -> Licences: an action row, so the push is visible.
        settings.selectRow(7)
        assertTrue("digit 7 pushed Licences", settings.awaitLicencesOpen())
        app.press(KeyEvent.KEYCODE_BACK)
        assertTrue(settings.awaitTitleShown())

        // 6 -> Hint bar, an adjust row: the digit moves selection there.
        settings.selectRow(6)
        settings.stepFocusedNext()
        assertTrue("digit 6 selected the hint row", settings.awaitRow("6 Hint bar: Compact"))

        // 2 -> Snooze length.
        settings.selectRow(2)
        settings.stepFocusedNext()
        assertTrue("digit 2 selected the snooze row", settings.awaitRow("2 Snooze length: 10 minutes"))

        // 3/4/5 -> the permission rows' actions; clear the launch-time request
        // so nextStartedActivity is the press's own intent.
        appShadow.clearNextStartedActivities()
        addExactAlarmGrantPage()
        settings.selectRow(3)
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, appShadow.nextStartedActivity?.action)
        settings.selectRow(4)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, appShadow.nextStartedActivity?.action)
        addFullScreenGrantPage()
        settings.selectRow(5)
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, appShadow.nextStartedActivity?.action)
    }

    // -- live countdown --------------------------------------------------------

    @Test
    fun theRunningRowsCountdownTicksInTheRealComposition() {
        app.waitForIdle()
        timerEntry.openViaNewRow()
        timerEntry.typeDigits(9, 0) // 90 s: plenty of runway
        timerEntry.confirm()
        assertTrue(app.pumpUntil { machine.timers.value.size == 1 })
        assertTrue("the row rendered", app.pumpUntil { home.timerRowText() != null })

        // Only a live ticker can change the rendered text; the tier-3 test owns
        // the exact derivation, this owns that the real screen moves.
        val before = home.timerRowText()
        assertTrue(
            "the row counted down from $before",
            app.pumpUntil(timeoutMillis = 4_000) { home.timerRowText() != before },
        )
    }

    // -- tab semantics ---------------------------------------------------------

    @Test
    fun exactlyOneTabCarriesTheSelectedSemanticsAndItFollowsTheActiveTab() {
        app.waitForIdle()
        home.assertSelectedTab(app.string(R.string.tab_timers))
        home.assertExactlyOneSelectedTab()

        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(home.awaitAlarmsTab())

        home.assertSelectedTab(app.string(R.string.tab_alarms))
        home.assertExactlyOneSelectedTab()
    }

    // -- timer entry caps ------------------------------------------------------

    @Test
    fun theTimerEntryHoldsSixDigitsAndClampsAtNinetyNineFiftyNineFiftyNine() {
        app.waitForIdle()
        timerEntry.openViaNewRow()

        repeat(7) { app.press(app.digitKey(9)) } // the seventh 9 must be refused
        assertTrue("the face is the six-digit cap", timerEntry.showsDuration("99:59:59"))

        // If all seven had been kept, Back would leave six nines (99:59:59);
        // keeping six leaves five, whose microwave grouping is 10:40:39.
        timerEntry.eraseDigit()
        assertTrue("one Back proves only six digits were kept", timerEntry.awaitDuration("10:40:39"))

        timerEntry.typeDigits(9) // back to six nines
        timerEntry.confirm()
        assertTrue(app.pumpUntil { machine.timers.value.size == 1 })
        assertEquals(359_999_000L, machine.timers.value.single().durationMs)
    }

    // -- stopwatch internals ---------------------------------------------------

    @Test
    fun lapWhilePausedIsRefusedByTheRealMachineAndOffersNoRow() {
        stopwatch.open()
        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(app.pumpUntil { machine.stopwatch.value.running })
        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Pause
        assertTrue(app.pumpUntil { !machine.stopwatch.value.running })
        assertTrue("no Lap row while paused", !stopwatch.isLapShown())

        // The UI deliberately offers no lap affordance while paused, so this
        // drives the real singleton the screen is wired to and asserts its
        // refusal.
        machine.stopwatchLap()

        assertTrue("the real machine refused the lap", machine.stopwatch.value.laps.isEmpty())
    }

    @Test
    fun theStopwatchReadoutTicksAtCentisecondPrecision() {
        stopwatch.open()
        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(app.pumpUntil { machine.stopwatch.value.running })
        assertTrue("the readout renders", app.pumpUntil { stopwatch.readout() != null })

        val before = stopwatch.readout()!!
        assertTrue("the format carries centiseconds, was $before", before.matches(Regex("\\d{2}:\\d{2}\\.\\d{2}")))
        assertTrue("the readout advances", app.pumpUntil(timeoutMillis = 3_000) { stopwatch.readout() != before })
    }

    @Test
    fun startWhileTheStopwatchRunsIsIgnoredByTheRealMachine() {
        stopwatch.open()
        app.press(KeyEvent.KEYCODE_DPAD_CENTER) // Start
        assertTrue(app.pumpUntil { machine.stopwatch.value.running })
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
        settings.openLicences()

        repeat(com.crowleysimon.clock.data.Licenses.entries.size - 1) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) }

        assertTrue("the last entry is reachable", settings.awaitLicenceEntry("JUnit 4 (test only)"))
    }

    @Test
    fun upAtTheTopOfTheLicencesListWrapsToTheLastEntry() {
        settings.openLicences()

        app.press(KeyEvent.KEYCODE_DPAD_UP)

        assertTrue("one Up from the top wraps to the end", settings.awaitLicenceEntry("JUnit 4 (test only)"))
    }

    @Test
    fun okOnTheLicencesListIsANoOp() {
        settings.openLicences()

        settings.activateFocused()

        assertTrue("still on Licences", settings.isLicencesOpen())
        assertTrue("and no dialog opened", !home.isCancelTimerDialogShown())
        assertTrue("with no other screen pushed", !settings.isTitleShown())

        app.press(KeyEvent.KEYCODE_BACK)
        assertTrue("one Back returns to Settings", settings.awaitTitleShown())
    }
}
