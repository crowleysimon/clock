package com.crowleysimon.clock.ui.screens.alarm

import com.crowleysimon.clock.R
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.testing.robots.alarmscreens.AlarmTabScreenRobot
import com.crowleysimon.clock.ui.nav.Screen
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Alarms tab rendered on its own: the leading "New alarm" row, the
 * numbered alarm rows with their repeat and enabled mark, the OK toggle (and
 * the OK Open on the new row), and the tab's Call/`*` key override (which
 * takes over the controller's Home defaults while composed).
 */
@RunWith(RobolectricTestRunner::class)
class AlarmTabScreenTest {
    @get:Rule
    val harness = ScreenTestHarness()
    private val robot = AlarmTabScreenRobot(harness)

    @After
    fun tearDown() {
        robot.close()
    }

    @Test
    fun `rows are numbered and only enabled ones carry the tick`() {
        robot.seed()
        robot.show()

        robot.assertTagExists("alarms-tab")
        // The enabled mark is what tells the user the alarm will actually ring.
        robot.assertTextDisplayed("1 07:30 Daily ✓")
        robot.assertTextDisplayed("2 22:15 Today · Once")
        robot.assertTextAbsent("2 22:15 Today · Once ✓")
    }

    @Test
    fun oneShotRowsShowTodayAndTomorrow() {
        robot.seedOneShotDays()
        robot.show()

        // The day belongs only to one-shot rows: Daily keeps its familiar
        // time-and-repeat face, while the two Once rows say which day their
        // tick refers to.
        robot.assertTextDisplayed("1 07:00 Daily ✓")
        robot.assertTextDisplayed("2 07:00 Tomorrow · Once ✓")
        robot.assertTextDisplayed("3 08:45 Today · Once ✓")
    }

    @Test
    fun `an empty tab leads with the New alarm row and shows only non-obvious hints`() {
        robot.show()

        // The Timers tab's affordance, mirrored: the add row is the list.
        robot.assertTextDisplayed(robot.string(R.string.alarm_new_row))
        robot.assertTextAbsent("OK")
        robot.assertTextAbsent("◀▶")
        // The Call hint is still in the bar, so the row and its hint agree on
        // how the user adds an alarm. It must be *visible*: this bar used to be
        // laid out at zero height when the empty state filled the column, and
        // assertExists() alone would not have noticed.
        robot.assertTextDisplayed(robot.string(R.string.hint_new_alarm))
    }

    @Test
    fun `the New alarm row leads the list without renumbering the alarms`() {
        robot.seed()
        robot.show()

        robot.assertTextDisplayed(robot.string(R.string.alarm_new_row))
        // The digits and the printed numbers both still belong to the alarms.
        robot.assertTextDisplayed("1 07:30 Daily ✓")
        robot.assertTextDisplayed("2 22:15 Today · Once")
    }

    @Test
    fun `the tab opens on the first alarm so OK still toggles immediately`() {
        robot.seed()
        robot.show()

        robot.toggleFocusedAlarm() // no Down first: the first alarm holds focus

        robot.awaitAnyText("1 07:30 Daily", substring = true)
        assertFalse(
            "OK toggles the first alarm, not the New alarm row",
            robot.dao.rows.value.single { it.id == "morning" }.enabled,
        )
        robot.assertNotNewAlarmEditor("the tab did not open the editor behind the user's back")
    }

    @Test
    fun `OK on the New alarm row pushes the editor`() {
        robot.seed()
        robot.show()

        robot.focusNewAlarmRow() // the leading New alarm row
        robot.assertTextDisplayed(robot.string(R.string.alarm_new_row))
        robot.activateFocusedRow()

        robot.assertCurrentScreen(Screen.AlarmEdit(alarmId = null))
    }

    @Test
    fun `digit 1 still reaches the first alarm with the New alarm row in front`() {
        robot.seed()
        robot.show()

        robot.selectAlarm(1)

        robot.awaitAnyText("1 07:30 Daily", substring = true)
        assertFalse(
            "digit 1 must reach alarm 1, not the unnumbered row above it",
            robot.dao.rows.value.single { it.id == "morning" }.enabled,
        )
        robot.assertNotNewAlarmEditor("nor activate it")
    }

    @Test
    fun `the Star hint follows the focused row`() {
        robot.seed()
        robot.show()

        // On an alarm row: `*` opens More; OK is self-evident and omitted.
        robot.assertHint("*", robot.string(R.string.hint_more))
        robot.assertTextAbsent("OK")

        robot.focusNewAlarmRow() // the New alarm row

        robot.assertHint("*", robot.string(R.string.hint_settings))
    }

    @Test
    fun `Star on the New alarm row falls through to Settings`() {
        robot.seed()
        robot.show()

        robot.focusNewAlarmRow() // the New alarm row: no alarm to open More for

        robot.assertHint("*", robot.string(R.string.hint_settings))
        robot.openSettings()
        robot.assertCurrentScreen(Screen.Settings)
    }

    @Test
    fun seededTabAdvertisesStarAsMore() {
        robot.seed()
        robot.show()

        robot.assertHint("*", "More")
    }

    @Test
    fun emptyTabAdvertisesStarAsSettings() {
        robot.show()

        robot.assertHint("*", robot.string(R.string.hint_settings))
    }

    @Test
    fun `OK on the focused row toggles that alarm in the store`() {
        robot.seed()
        robot.show()

        robot.toggleFocusedAlarm() // row 1 (07:30, enabled) → off

        robot.awaitAnyText("1 07:30 Daily", substring = true)
        val morning = robot.dao.rows.value.single { it.id == "morning" }
        assertFalse("OK toggles the focused alarm off", morning.enabled)
        // The other row must not have moved with it.
        assertFalse(robot.dao.rows.value.single { it.id == "night" }.enabled)
        robot.assertTextAbsent("1 07:30 Daily ✓")
    }

    @Test
    fun `Call opens a new alarm instead of the controller's timer entry`() {
        robot.seed()
        robot.show()

        robot.openNewAlarmWithCall()

        // The tab's override wins over Home's Call → timer entry default.
        robot.assertCurrentScreen(Screen.AlarmEdit(alarmId = null))
    }

    @Test
    fun `Star on the focused row opens that alarm's More menu`() {
        robot.seed()
        robot.show()

        robot.focusSecondAlarm() // focus the second row
        robot.openMoreForFocusedAlarm()

        robot.assertCurrentScreen(Screen.AlarmMore(alarmId = "night"))
    }

    @Test
    fun `Star on an empty tab falls through to the controller's Settings default`() {
        robot.show()

        robot.openSettings()

        robot.assertCurrentScreen(Screen.Settings)
    }

    /**
     * Home hands this tab `Modifier.weight(1f)`, so the tab must pass it to
     * its root: that is what fills the slot above its own HintBar. Swallowing
     * the modifier leaves the parent Column without a weighted child,
     * squeezing the following composable to zero height and floating the bar
     * above dead space (the Settings 20eae2d defect class, Qin F22Pro
     * 2026-10-04). Rendering the empty tab keeps the content short, the case
     * where a floating bar is visible; `assertIsDisplayed` catches the
     * swallowed-weight mutation, because a zero-height marker still reports
     * `gap == 0`.
     */
    @Test
    fun theContentFillsItsWeightedSlotSoAFollowingBarPinsToTheBottom() {
        robot.showWithFollowingBar()

        robot.assertFollowingBarPinnedToBottom()
    }
}
