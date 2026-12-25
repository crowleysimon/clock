package com.crowleysimon.clock.ui.screens.licences

import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.testing.robots.settings.LicencesScreenRobot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The licences screen rendered on its own: it is read-only, so the contract is
 * that the licence rows and their SPDX names are on screen, Up/Down scroll and
 * wrap at the ends like every other DpadList, and OK does nothing at all (no
 * row has an action).
 */
@RunWith(RobolectricTestRunner::class)
class LicencesScreenTest {
    @get:Rule
    val harness = ScreenTestHarness()
    private val robot = LicencesScreenRobot(harness)

    @Test
    fun allLicenceNamesAreRenderedFromStringResources() {
        val names = robot.allLicenceNames()
        robot.show()

        names.forEach { name ->
            robot.assertTextDisplayed(name, substring = true)
            robot.focusNextRow()
        }
    }

    @Test
    fun `the title and the first licence entries are on screen`() {
        robot.show()

        robot.assertTitleDisplayed()
        // Each row shows the dependency and its licence: the whole point of
        // the screen is that a user can check what the app is built on. The
        // licence text repeats across rows, so match the row's own name and
        // read the licence off that same row.
        robot.assertFirstLicenceRowsDisplayed()
        robot.assertNoHintDock()
    }

    @Test
    fun `the whole list is reachable with Down`() {
        robot.show()

        // The list is a scrolling DpadList: the last entry must come into view.
        robot.scrollPastEnd()

        robot.assertTextDisplayed(robot.lastLicenceName(), substring = true)
    }

    @Test
    fun upAtTheTopWrapsToTheLastEntry() {
        robot.show()

        robot.focusPreviousRow()

        // DpadList wraps at the top like every other list on the device: one
        // Up from the first row lands on the last and scrolls it into view.
        robot.assertTextDisplayed(robot.lastLicenceName(), substring = true)
    }

    @Test
    fun `OK is a no-op because the list is read-only`() {
        robot.showAtLicences()

        robot.confirmFocusedRow()

        // Nothing is wired to onConfirm, so OK must neither navigate away nor
        // open any dialog over the licences.
        robot.assertStillAtLicences()
        robot.assertTitleDisplayed()
        robot.assertNoCancelDialog()
    }
}
