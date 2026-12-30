package com.crowleysimon.clock.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.crowleysimon.clock.R
import org.junit.Assert.assertTrue

/** Layer-4 robot for Settings and Licences screens. */
class SettingsRobot(
    private val app: ClockAppRobot,
) {
    fun open() {
        app.waitForIdle()
        app.press(KeyEvent.KEYCODE_STAR)
        // Identify the pushed screen by its first adjust row; the Timers hint also names Settings.
        assertTrue("`*` opened Settings", awaitOpen())
    }

    fun openLicences() {
        open()
        repeat(6) { app.press(KeyEvent.KEYCODE_DPAD_DOWN) }
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("Licences is up", awaitLicencesOpen())
    }

    fun isOpen(): Boolean =
        textPresent("Snooze length", substring = true)

    fun awaitOpen(): Boolean =
        app.pumpUntil { isOpen() }

    fun isTitleShown(): Boolean =
        textPresent(app.string(R.string.settings_title))

    fun awaitTitleShown(): Boolean =
        app.pumpUntil { isTitleShown() }

    fun isLicencesOpen(): Boolean =
        textPresent(app.string(R.string.licences_title))

    fun awaitLicencesOpen(): Boolean =
        app.pumpUntil { isLicencesOpen() }

    fun showsRow(text: String, substring: Boolean = true): Boolean =
        textPresent(text, substring)

    fun awaitRow(text: String, substring: Boolean = true): Boolean =
        app.pumpUntil { showsRow(text, substring) }

    fun isFollowFamilyVisible(): Boolean =
        textPresent(app.string(R.string.settings_follow_family), substring = true)

    fun awaitFollowFamilyRow(text: String): Boolean =
        app.pumpUntil { textPresent(text) }

    fun awaitFollowFamilyHidden(): Boolean =
        app.pumpUntil { !isFollowFamilyVisible() }

    fun isAdjustHintVisible(): Boolean =
        textPresent(app.string(R.string.hint_adjust))

    fun awaitAdjustHintHidden(): Boolean =
        app.pumpUntil { !isAdjustHintVisible() }

    fun tapAdjustHint() {
        app.composeRule.onNodeWithText(app.string(R.string.hint_adjust)).performClick()
        app.settle()
    }

    fun selectRow(number: Int) {
        app.press(app.digitKey(number))
    }

    fun stepFocusedNext() {
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
    }

    fun stepFocusedPrevious() {
        app.press(KeyEvent.KEYCODE_DPAD_LEFT)
    }

    fun activateFocused() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun showsLicenceEntry(text: String): Boolean =
        textPresent(text, substring = true)

    fun awaitLicenceEntry(text: String): Boolean =
        app.pumpUntil { showsLicenceEntry(text) }

    private fun textPresent(text: String, substring: Boolean = false): Boolean =
        app.composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
}
