package com.crowleysimon.clock.ui.screens.alarm

import com.crowleysimon.clock.R
import com.crowleysimon.clock.testing.robots.alarmscreens.AlarmMoreScreenRobot
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.ui.nav.Screen
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The alarm `*` menu rendered on its own: the header carries the alarm's time,
 * the two numbered actions start on Edit, Down reaches Delete, OK opens the
 * confirm dialog and confirming removes the alarm from the store.
 */
@RunWith(RobolectricTestRunner::class)
class AlarmMoreScreenTest {
    @get:Rule
    val harness = ScreenTestHarness()
    private val robot = AlarmMoreScreenRobot(harness)

    @After
    fun tearDown() {
        robot.close()
    }

    @Test
    fun `the menu header names the alarm and both actions are numbered`() {
        robot.seedMorning()
        robot.show()

        robot.assertTextDisplayed(robot.string(R.string.alarm_options_title))
        // The subtitle is the alarm's own time — the only clue which alarm the
        // menu is acting on.
        robot.assertTextDisplayed("07:30", substring = true)
        robot.assertTextDisplayed("1 ${robot.string(R.string.alarm_more_edit)}")
        robot.assertTextDisplayed("2 ${robot.string(R.string.alarm_more_delete)}")
        robot.assertTagAbsent("hint-bar")
    }

    @Test
    fun `OK on the focused Edit pushes the editor for this alarm`() {
        robot.seedMorning()
        robot.show()

        robot.chooseFocusedAction() // Edit is row 1

        robot.assertCurrentScreen(Screen.AlarmEdit(alarmId = "morning"))
        assertTrue("Edit must not delete the alarm", robot.dao.rows.value.isNotEmpty())
    }

    @Test
    fun `Down then OK opens the delete confirmation`() {
        robot.seedMorning()
        robot.show()

        robot.focusDelete() // focus Delete
        robot.chooseFocusedAction()

        robot.assertTextDisplayed(robot.string(R.string.alarm_delete_title))
        robot.assertTextDisplayed(robot.string(R.string.alarm_delete_message))
        // Still here: confirming is a separate step.
        assertTrue(robot.dao.rows.value.any { it.id == "morning" })
    }

    @Test
    fun `confirming the delete removes the alarm and leaves the menu`() {
        robot.seedMorning()
        robot.show()

        robot.focusDelete()
        robot.chooseFocusedAction()
        robot.confirmDelete()

        assertTrue(robot.dao.rows.value.none { it.id == "morning" })
        robot.assertCurrentScreen(Screen.Home)
    }

    @Test
    fun `a menu for an unknown alarm still renders without a time subtitle`() {
        robot.show(alarmId = "missing")

        robot.assertTextDisplayed(robot.string(R.string.alarm_options_title))
        robot.assertTextDisplayed("1 ${robot.string(R.string.alarm_more_edit)}")
        robot.assertTextAbsent("07:30", substring = true)
    }
}
