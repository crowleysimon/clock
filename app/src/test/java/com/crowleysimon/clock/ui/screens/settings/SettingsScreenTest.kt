package com.crowleysimon.clock.ui.screens.settings

import com.crowleysimon.clock.R
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.ThemeMode
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.testing.robots.settings.SettingsScreenRobot
import com.crowleysimon.clock.ui.nav.Screen
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Settings screen rendered on its own: the seven numbered rows with their
 * live values, the theme/snooze/hint-bar rows adjusting with Right and wrapping,
 * and the Licences row pushing the read-only list.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsScreenTest {
    @get:Rule
    val harness = ScreenTestHarness()
    private val robot = SettingsScreenRobot(harness)

    @After
    fun tearDown() {
        robot.close()
    }

    @Test
    fun `every row is numbered and shows its live value`() {
        robot.show()

        robot.assertTextDisplayed(robot.string(R.string.settings_title))
        // Numbered 1..7 in display order — the digit shortcuts a user sees.
        robot.assertTextDisplayed("1 Theme: Auto", substring = true)
        robot.assertTextDisplayed("2 Snooze length: 5 minutes", substring = true)
        robot.assertTextDisplayed("3 Exact alarms: ", substring = true)
        robot.assertTextDisplayed("4 Notifications: ", substring = true)
        robot.assertTextDisplayed("5 Alarm full-screen: ", substring = true)
        robot.assertTextDisplayed("6 Hint bar: Default", substring = true)
        robot.assertTextDisplayed("7 ${robot.string(R.string.settings_licences)}")
        robot.assertTextDisplayed(robot.string(R.string.hint_adjust))
    }

    @Test
    fun theAdjustHintFollowsTheFocusedRowAndHidesDockOnActionRows() {
        robot.show()

        // Row 1 (theme) adjusts with Left/Right.
        robot.assertTextDisplayed(robot.string(R.string.hint_adjust))
        robot.assertTextAbsent("OK")
        robot.assertTextAbsent("Back")

        robot.focusNextRows(6) // row 7: Licences, an action row
        robot.assertTextAbsent(robot.string(R.string.hint_adjust))
        robot.assertTagAbsent("hint-bar")

        robot.focusPreviousRows() // row 6: Hint bar adjusts
        robot.assertTextDisplayed(robot.string(R.string.hint_adjust))

        robot.focusPreviousRows() // row 5: Alarm full-screen, action-only
        robot.assertTextAbsent(robot.string(R.string.hint_adjust))
        robot.assertTagAbsent("hint-bar")

        robot.focusPreviousRows(4) // back to row 1
        robot.assertTextDisplayed(robot.string(R.string.hint_adjust))
    }

    @Test
    fun `Right on the snooze row steps the length up and wraps after the top`() {
        robot.show()

        robot.focusNextRows() // row 2: snooze length
        robot.adjustRight() // 5 → 10
        robot.awaitRow("2 Snooze length: 10 minutes")
        robot.assertSnoozeMinutes(10L)

        robot.adjustRight(2) // 10 → 15 → wrap 5
        robot.awaitRow("2 Snooze length: 5 minutes")
        robot.assertSnoozeMinutes(5L)
    }

    @Test
    fun `Left on the snooze row steps the length down and wraps at the shortest`() {
        robot.show()

        robot.focusNextRows() // row 2: snooze length
        robot.adjustLeft() // 5 → 15 (wrap backwards through the cycle)

        robot.awaitRow("2 Snooze length: 15 minutes")
        robot.assertSnoozeMinutes(15L)

        robot.adjustLeft() // 15 → 10
        robot.awaitRow("2 Snooze length: 10 minutes")
        robot.assertSnoozeMinutes(10L)
    }

    @Test
    fun `Right on the hint-bar row cycles its style through all three`() {
        robot.show()

        robot.focusNextRows(5) // focus the hint-bar row
        robot.adjustRight()

        robot.awaitRow("6 Hint bar: Compact")
        robot.assertHintBarStyle(HintBarStyle.COMPACT)

        robot.adjustRight()
        robot.awaitRow("6 Hint bar: Off")
        robot.assertHintBarStyle(HintBarStyle.OFF)

        robot.adjustRight() // wraps back to the default
        robot.awaitRow("6 Hint bar: Default")
        robot.assertHintBarStyle(HintBarStyle.DEFAULT)
    }

    @Test
    fun `Right on the theme row cycles auto light dark and wraps`() {
        robot.show()

        robot.assertTextDisplayed("1 Theme: Auto", substring = true)
        robot.assertThemeMode(ThemeMode.SYSTEM)

        robot.adjustRight()
        robot.awaitRow("1 Theme: Light")
        robot.assertThemeMode(ThemeMode.LIGHT)

        robot.adjustRight()
        robot.awaitRow("1 Theme: Dark")
        robot.assertThemeMode(ThemeMode.DARK)

        robot.adjustRight() // wraps back to auto
        robot.awaitRow("1 Theme: Auto")
        robot.assertThemeMode(ThemeMode.SYSTEM)
    }

    @Test
    fun `Right on a row with no adjust does nothing`() {
        robot.show()

        robot.focusNextRows() // row 2: snooze, adjustable
        robot.adjustRight() // snooze: 5 → 10
        robot.focusNextRows() // → exact alarms, action-only
        robot.adjustRight(3)

        // The exact-alarm row has no adjust, so its value must not move…
        robot.assertTextDisplayed("3 Exact alarms: ", substring = true)
        // …and Right must not have leaked onto the next rows either.
        robot.assertSnoozeMinutes(10L)
        robot.assertThemeMode(ThemeMode.SYSTEM)
        robot.assertHintBarStyle(HintBarStyle.DEFAULT)
    }

    @Test
    fun `OK on the licences row pushes the licences screen`() {
        robot.show()

        robot.focusNextRows(6) // focus the licences row
        robot.confirmFocusedRow()

        robot.assertCurrentScreen(Screen.Licences)
    }

    @Test
    fun `overriding appearance shows Follow family row and activating it clears overrides`() {
        robot.show()

        robot.assertFollowFamilyAbsent()

        // Override theme (Auto -> Light)
        robot.adjustRight()
        robot.awaitAppearanceOverride()

        // Move to row 8 (Follow family), confirm it appears, and press OK
        robot.focusNextRows(7)
        robot.awaitFollowFamilyRow()
        robot.confirmFocusedRow()

        robot.awaitAppearanceOverrideCleared()
        robot.assertFollowFamilyAbsent()
        robot.assertThemeMode(ThemeMode.SYSTEM)
    }

    @Test
    fun `OK on the theme row cycles auto light dark and wraps`() {
        robot.show()

        robot.assertTextDisplayed("1 Theme: Auto", substring = true)
        robot.assertThemeMode(ThemeMode.SYSTEM)

        robot.confirmFocusedRow()
        robot.awaitRow("1 Theme: Light")
        robot.assertThemeMode(ThemeMode.LIGHT)

        robot.confirmFocusedRow()
        robot.awaitRow("1 Theme: Dark")
        robot.assertThemeMode(ThemeMode.DARK)

        robot.confirmFocusedRow()
        robot.awaitRow("1 Theme: Auto")
        robot.assertThemeMode(ThemeMode.SYSTEM)
    }

    @Test
    fun `digit shortcuts select adjustable rows without adjusting them`() {
        robot.show()

        // A digit only moves selection; a following Right adjusts exactly once.
        robot.selectThemeWithDigit()
        robot.awaitRow("1 Theme: Auto")
        robot.assertThemeMode(ThemeMode.SYSTEM)
        robot.adjustRight()
        robot.awaitRow("1 Theme: Light")
        robot.assertThemeMode(ThemeMode.LIGHT)

        robot.selectSnoozeWithDigit()
        robot.awaitRow("2 Snooze length: 5 minutes")
        robot.assertSnoozeMinutes(5L)
        robot.adjustRight()
        robot.awaitRow("2 Snooze length: 10 minutes")
        robot.assertSnoozeMinutes(10L)

        robot.selectHintStyleWithDigit()
        robot.awaitRow("6 Hint bar: Default")
        robot.assertHintBarStyle(HintBarStyle.DEFAULT)
        robot.adjustRight()
        robot.awaitRow("6 Hint bar: Compact")
        robot.assertHintBarStyle(HintBarStyle.COMPACT)
    }

    @Test
    fun `tapping adjustable rows cycles their values`() {
        robot.show()

        robot.tapRow("1 Theme: Auto")
        robot.awaitRow("1 Theme: Light")
        robot.assertThemeMode(ThemeMode.LIGHT)

        robot.tapRow("2 Snooze length: 5 minutes")
        robot.awaitRow("2 Snooze length: 10 minutes")
        robot.assertSnoozeMinutes(10L)

        robot.tapRow("6 Hint bar: Default")
        robot.awaitRow("6 Hint bar: Compact")
        robot.assertHintBarStyle(HintBarStyle.COMPACT)
    }
}
