package com.crowleysimon.clock.ui.screens.alarm

import com.crowleysimon.clock.R
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.testing.robots.alarmscreens.AlarmRootScreenRobot
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.ui.nav.Screen
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Wave 3 UI contract: the Alarms tab (rows, OK toggle, More menu, new-alarm
 * Call), the hhmm editor (digits, Back-erase, repeat cycle, save) and the
 * Settings screen (snooze length, exact-alarm grant, hint bar, licences).
 */
@RunWith(RobolectricTestRunner::class)
class AlarmScreenTest {
    @get:Rule
    val harness = ScreenTestHarness()
    private val robot = AlarmRootScreenRobot(harness)

    @After
    fun tearDown() {
        robot.close()
    }

    @Test
    fun `the alarms tab lists rows with their repeat and enabled mark`() {
        robot.seedAlarms()
        robot.showAlarms()

        robot.assertTextDisplayed("1 07:30 Daily ✓")
        robot.assertTextDisplayed("2 22:15 Today · Once")
        robot.assertTabSelected("Alarms")
    }

    @Test
    fun `an empty alarms tab leads with the New alarm row`() {
        robot.showAlarms()

        robot.assertTextDisplayed(robot.string(R.string.alarm_new_row))
    }

    @Test
    fun `OK toggles an alarm enabled in the store`() {
        robot.seedAlarms()
        robot.showAlarms()

        robot.toggleFocusedAlarm() // the first row (07:30, enabled) → off

        assertTrue(
            robot.pumpUntil { robot.dao.rows.value.firstOrNull { it.id == "morning" }?.enabled == false },
        )
        robot.waitForIdle()
        robot.awaitAnyText("07:30 Daily", substring = true)
    }

    @Test
    fun `Call on the alarms tab opens a new-alarm editor showing the 07h00 default`() {
        robot.showAlarms()

        robot.openNewAlarmEditor()

        robot.awaitAnyText("07:00")
        robot.assertTextDisplayed("Once")
        robot.assertCurrentScreen(Screen.AlarmEdit(alarmId = null))
    }

    @Test
    fun `the editor clears the seeded 07 00 with one Back before popping`() {
        robot.showAlarms()
        robot.openNewAlarmEditor()
        robot.awaitAnyText("07:00")

        // The seeded 07:00 was never typed: one Back clears the whole face to
        // the empty 0:00 instead of dropping a digit (070 would carry to the
        // surprising 1:10). Only an already-empty entry pops.
        robot.clearTime()
        robot.assertTextDisplayed("0:00")
        robot.assertTextAbsent("1:10")
        robot.leaveEmptyEditor() // empty → pops
        robot.assertCurrentScreen(Screen.Home)
    }

    @Test
    fun `the editor cycles the repeat and OK saves and pops`() {
        robot.showAlarms()
        robot.openNewAlarmEditor()
        robot.awaitAnyText("07:00")

        robot.toggleRepeat() // Once → Daily
        robot.assertTextDisplayed("Daily")
        robot.save() // save

        robot.assertCurrentScreen(Screen.Home)
        assertTrue(
            robot.pumpUntil {
                robot.dao.rows.value.any {
                    it.hour == 7 && it.minute == 0 && it.repeat == Repeat.DAILY.name && it.enabled
                }
            },
        )
    }

    @Test
    fun `Star opens the alarm's More menu and Edit pushes the editor with the stored time`() {
        robot.seedAlarms()
        robot.showAlarms()

        robot.openMoreMenu()

        robot.awaitAnyText("Alarm options")
        robot.assertTextDisplayed("1 Edit")
        robot.chooseFocusedAction() // Edit

        robot.awaitAnyText("07:30")
        robot.assertTextDisplayed("Daily")
        robot.assertCurrentScreen(Screen.AlarmEdit(alarmId = "morning"))
    }

    @Test
    fun `delete from the More menu asks to confirm and removes the alarm`() {
        robot.seedAlarms()
        robot.showAlarms()
        robot.openMoreMenu()
        robot.awaitAnyText("Alarm options")

        robot.focusDelete() // focus Delete
        robot.chooseFocusedAction() // open the dialog
        robot.assertTextDisplayed("Delete alarm?")
        robot.confirmDelete()

        assertTrue(robot.pumpUntil { robot.dao.rows.value.none { it.id == "morning" } })
        robot.assertCurrentScreen(Screen.Home)
    }

    @Test
    fun `Star from the timers tab pushes settings with its rows`() {
        robot.showTimers()

        robot.openTimerSettings()

        // The Timers bar itself advertises `* Settings`, so wait on the
        // Settings screen's own first row rather than the word "Settings".
        robot.awaitAnyText("Snooze length", substring = true)
        robot.assertCurrentScreen(Screen.Settings)
        robot.assertTextDisplayed("Snooze length: 5 minutes", substring = true)
        robot.assertTextDisplayed("Exact alarms: Denied", substring = true)
        robot.assertTextDisplayed("Hint bar: Default", substring = true)
        robot.assertTextDisplayed("Licences", substring = true)
    }

    @Test
    fun `the settings rows adjust with left and right and wrap`() {
        robot.showTimers()
        robot.openTimerSettings()
        robot.awaitAnyText("Snooze length", substring = true)

        robot.focusNextRows(1) // row 2: snooze
        robot.adjustSelectedSetting() // snooze 5 → 10
        robot.awaitAnyText("10 minutes", substring = true)
        robot.adjustSelectedSetting() // 10 → 15
        robot.adjustSelectedSetting() // 15 → wrap 5
        robot.awaitAnyText("5 minutes", substring = true)
    }

    @Test
    fun `the hint-bar settings row cycles its style`() {
        robot.showTimers()
        robot.openTimerSettings()
        robot.awaitAnyText("Snooze length", substring = true)

        robot.focusNextRows(5) // focus the hint bar row
        robot.adjustSelectedSetting() // Default → Compact

        robot.awaitAnyText("Hint bar: Compact", substring = true)
    }

    @Test
    fun `OK on the licences row pushes the licences screen`() {
        robot.showTimers()
        robot.openTimerSettings()
        robot.awaitAnyText("Snooze length", substring = true)

        // Licences row (notifications + full-screen rows land before it).
        robot.focusNextRows(6)
        robot.chooseFocusedAction()

        robot.assertCurrentScreen(Screen.Licences)
        robot.assertTextDisplayed("Licences")
    }
}
