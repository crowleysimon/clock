package com.crowleysimon.clock.ui.screens.alarm

import com.crowleysimon.clock.R
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.testing.robots.alarmscreens.AlarmEditScreenRobot
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The alarm editor rendered on its own: the 07:00 default for a new alarm, the
 * stored time for an existing one, the digit face, the repeat label, the
 * keypad focus and the save/erase hints.
 */
@RunWith(RobolectricTestRunner::class)
class AlarmEditScreenTest {
    @get:Rule
    val harness = ScreenTestHarness()
    private val robot = AlarmEditScreenRobot(harness)

    @After
    fun tearDown() {
        robot.close()
    }

    private fun alarm(id: String, hour: Int, minute: Int, repeat: Repeat, enabled: Boolean) = AlarmEntity(
        id = id,
        hour = hour,
        minute = minute,
        repeat = repeat.name,
        enabled = enabled,
        createdAt = 0L,
        updatedAt = 0L,
    )

    @Test
    fun `a new alarm opens on the 07 00 default with the Once label and the save hints`() {
        robot.show(alarmId = null)

        robot.assertTextDisplayed(robot.string(R.string.alarm_new_title))
        // The digit-entry face the user reads before typing: 07:00 with hh/mm.
        robot.assertTextDisplayed("07:00")
        robot.assertTextDisplayed(robot.string(R.string.alarm_unit_hours))
        robot.assertTextDisplayed(robot.string(R.string.alarm_unit_minutes))
        robot.assertTextDisplayed(robot.string(R.string.repeat_once))
        robot.assertTextDisplayed(robot.string(R.string.hint_save))
        robot.assertTextDisplayed(robot.string(R.string.hint_repeat))
        robot.assertTextDisplayed(robot.string(R.string.hint_erase))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun unitLabelsAreCentredUnderTheirDigitGroups() {
        robot.show(alarmId = null)

        robot.assertDefaultLabelsCentred()
    }

    @Test
    fun `clearing the alarm digits hides the Back Erase hint`() {
        robot.show(alarmId = null)
        robot.assertTextDisplayed(robot.string(R.string.hint_erase))

        robot.clearTime()

        robot.assertTextAbsent(robot.string(R.string.hint_erase))
        robot.assertTextAbsent("Back")
        // The empty face has nothing to save: no Save hint, and OK is a no-op
        // that leaves the editor open rather than popping with a silent save.
        robot.assertTextAbsent(robot.string(R.string.hint_save))
        robot.assertTextDisplayed(robot.string(R.string.hint_repeat))
        robot.save()
        robot.assertTextDisplayed(robot.string(R.string.alarm_new_title))
        assertTrue("OK on the empty face must not save", robot.dao.rows.value.isEmpty())

        // A typed 0 makes 00:00 a real entry, so Save returns and stores it.
        robot.editTime(0)
        robot.assertTextDisplayed(robot.string(R.string.hint_save))
        robot.save()
        val saved = robot.dao.rows.value.single()
        assertEquals(0, saved.hour)
        assertEquals(0, saved.minute)
    }

    @Test
    fun `the first digit pressed on a new alarm replaces the seeded 07 00 instead of being rejected`() {
        robot.show(alarmId = null)

        // The 07:00 is a displayed seed, not typed input: it sits on the face
        // until a key is pressed, and then the first digit starts a fresh entry
        // instead of being swallowed by the four-digit cap.
        robot.assertTextDisplayed("07:00")

        robot.editTime(5)
        robot.assertTextDisplayed("0:05")
        robot.assertTextAbsent("07:00")

        robot.save() // OK saves the typed entry, not the default
        val saved = robot.dao.rows.value.single()
        assertEquals(0, saved.hour)
        assertEquals(5, saved.minute)
    }

    @Test
    fun `Back on the seeded 07 00 clears it in one press instead of jumping to 1 10`() {
        robot.show(alarmId = null)

        // The 07:00 is a displayed seed, not typed input: one Back clears the
        // whole face to the empty entry (0:00). Dropping a single digit would
        // leave 070, whose 70 minutes carry to the surprising 1:10.
        robot.clearTime()
        robot.assertTextAbsent("1:10")
        robot.assertTextDisplayed("0:00")

        // From the cleared face the typed entry is ordinary: Five reads 0:05
        // and OK saves it as 00:05.
        robot.editTime(5)
        robot.assertTextDisplayed("0:05")

        robot.save() // OK saves
        val saved = robot.dao.rows.value.single()
        assertEquals(0, saved.hour)
        assertEquals(5, saved.minute)
    }

    @Test
    fun `the editor holds keypad focus so the digits below reach it`() {
        robot.show(alarmId = null)

        // The screen owns the keypad: its column must be the focused node, or
        // every digit would fall through to the launcher behind it.
        robot.assertKeypadFocused()
    }

    @Test
    fun `an existing alarm opens with the stored time and repeat`() {
        robot.dao.rows.value = listOf(alarm("night", 22, 15, Repeat.WEEKDAYS, enabled = true))
        robot.show(alarmId = "night")

        robot.awaitAnyText("22:15")
        robot.assertTextDisplayed(robot.string(R.string.alarm_edit_title))
        robot.assertTextDisplayed("22:15")
        robot.assertTextDisplayed(robot.string(R.string.repeat_weekdays))
        // The new-alarm defaults must not survive an edit of a stored alarm.
        robot.assertTextAbsent(robot.string(R.string.repeat_once))
        robot.assertTextAbsent("07:00")
    }

    @Test
    fun `typing over the erased default and OK saves the alarm`() {
        robot.show(alarmId = null)

        // Back clears the seeded 07:00 in one press; the empty entry is where
        // fresh digits start.
        robot.clearTime()
        robot.assertTextDisplayed("0:00")
        robot.editTime(1, 2, 3, 0)
        robot.assertTextDisplayed("12:30")

        robot.save() // OK saves

        val saved = robot.dao.rows.value.single()
        assertEquals(12, saved.hour)
        assertEquals(30, saved.minute)
        assertEquals(Repeat.ONCE.name, saved.repeat)
        assertTrue("a new alarm is stored enabled", saved.enabled)
    }

    @Test
    fun `Left and Right cycle the repeat label in both directions`() {
        robot.show(alarmId = null)

        robot.previousRepeat() // Once → Weekends (wrap)
        robot.assertTextDisplayed(robot.string(R.string.repeat_weekends))
        robot.assertTextAbsent(robot.string(R.string.repeat_once))

        robot.toggleRepeat() // Weekends → Once (wrap)
        robot.assertTextDisplayed(robot.string(R.string.repeat_once))

        robot.toggleRepeat() // Once → Daily
        robot.assertTextDisplayed(robot.string(R.string.repeat_daily))
    }

    @Test
    fun `digits past the four-digit cap are rejected so the face stays a valid time`() {
        robot.show(alarmId = null)

        robot.clearTime() // clear the 07:00 default in one press
        // 1,2,3,4 fills the four-digit cap; the fifth is refused, so the face
        // stays 12:34 instead of drifting to a five-digit time.
        robot.editTime(1, 2, 3, 4, 5)
        robot.assertTextDisplayed("12:34")

        robot.save() // OK saves exactly those four digits
        val saved = robot.dao.rows.value.single()
        assertEquals(12, saved.hour)
        assertEquals(34, saved.minute)
    }
}
