package com.crowleysimon.clock.testing.robots

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.crowleysimon.clock.R
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.ui.nav.Screen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue

/** Layer-4 robot for the Alarms tab, alarm editor, and alarm options menu. */
class AlarmsRobot(
    private val app: ClockAppRobot,
) {
    fun seed(dao: AlarmDao, vararg alarms: AlarmEntity) {
        runBlocking { alarms.forEach { dao.upsert(it) } }
        app.waitForIdle()
    }

    fun openTab() {
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
    }

    fun openSeededTab(dao: AlarmDao, vararg alarms: AlarmEntity) {
        seed(dao, *alarms)
        openTab()
        val first = alarms.minBy { it.hour * 60 + it.minute }
        val firstTime = "%02d:%02d".format(first.hour, first.minute)
        assertTrue(
            "the seeded rows are listed",
            app.pumpUntil { textPresent(firstTime, substring = true) },
        )
        app.settle()
    }

    fun isOnTab(): Boolean =
        textPresent(app.string(R.string.alarms_empty)) ||
            textPresent(":", substring = true)

    fun awaitTab(): Boolean =
        app.pumpUntil { isOnTab() }

    fun hasRow(text: String, substring: Boolean = false): Boolean =
        textPresent(text, substring)

    fun awaitRow(text: String, substring: Boolean = false): Boolean =
        app.pumpUntil { hasRow(text, substring) }

    fun awaitNoRow(text: String, substring: Boolean = false): Boolean =
        app.pumpUntil { !hasRow(text, substring) }

    fun tapRow(text: String) {
        app.composeRule.onNodeWithText(text).performClick()
        app.settle()
    }

    fun toggleFocused() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun toggleRowByDigit(number: Int) {
        app.press(app.digitKey(number))
    }

    fun openNewEditor() {
        app.press(KeyEvent.KEYCODE_CALL)
    }

    fun openMoreMenu() {
        app.press(KeyEvent.KEYCODE_STAR)
    }

    fun openMoreFor(alarmId: String) {
        app.runOnUiThread {
            app.activity.navigator.push(Screen.AlarmMore(alarmId = alarmId))
        }
    }

    /**
     * Reads the focused alarm's time through the visible More menu subtitle,
     * then backs out once.
     */
    fun focusedAlarmTime(): String {
        openMoreMenu()
        val timePattern = Regex("""\b\d{2}:\d{2}\b""")
        val time = app.composeRule
            .onAllNodesWithText(":", substring = true)
            .fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
            .mapNotNull { timePattern.find(it.text)?.value }
            .firstOrNull()
        app.press(KeyEvent.KEYCODE_BACK)
        return time ?: error("no alarm time subtitle in the More menu")
    }

    // -- editor ----------------------------------------------------------------

    fun isEditorTitleShown(): Boolean =
        textPresent(app.string(R.string.alarm_new_title)) ||
            textPresent(app.string(R.string.alarm_edit_title))

    fun showsEditorTime(time: String): Boolean =
        textPresent(time)

    fun awaitEditorTime(time: String): Boolean =
        app.pumpUntil { showsEditorTime(time) }

    fun showsRepeat(label: String): Boolean =
        textPresent(label)

    fun awaitRepeat(label: String): Boolean =
        app.pumpUntil { showsRepeat(label) }

    fun clearSeed() {
        app.press(KeyEvent.KEYCODE_BACK)
        assertTrue("the entry was cleared to 0:00", showsEditorTime("0:00"))
    }

    /** Clears the untouched editor seed, then enters the requested hardware digits. */
    fun typeTime(vararg digits: Int) {
        clearSeed()
        digits.forEach { app.press(app.digitKey(it)) }
    }

    fun cycleRepeatNext() {
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
    }

    fun cycleRepeatPrevious() {
        app.press(KeyEvent.KEYCODE_DPAD_LEFT)
    }

    fun tapRepeatHint() {
        app.composeRule.onNodeWithText("Repeat").performClick()
        app.settle()
    }

    fun save() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    /** Requires exactly one focused AND focusable node, matching the original assertion. */
    fun assertEditorOwnsKeypadFocus() {
        app.composeRule.onNode(isFocusable() and isFocused()).assertIsFocused()
    }

    // -- More menu & delete dialog ---------------------------------------------

    fun isMoreMenuOpen(): Boolean =
        textPresent(app.string(R.string.alarm_options_title))

    fun awaitMoreMenuOpen(): Boolean =
        app.pumpUntil { isMoreMenuOpen() }

    fun showsMoreSubtitle(time: String): Boolean =
        textPresent(time, substring = true)

    fun hasEditAction(): Boolean =
        textPresent("1 ${app.string(R.string.alarm_more_edit)}")

    fun hasDeleteAction(): Boolean =
        textPresent("2 ${app.string(R.string.alarm_more_delete)}")

    fun assertHintBarAbsent() {
        app.composeRule.onNodeWithTag("hint-bar").assertDoesNotExist()
    }

    /** The same merged-tree, non-hidden zero-count assertion as the original flow. */
    fun assertNoTimeSubtitle() {
        app.composeRule.onAllNodes(hasText(":", substring = true)).assertCountEquals(0)
    }

    fun openEditFromMore() {
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun openEditFromMoreByDigit() {
        app.press(app.digitKey(1))
    }

    fun requestDeleteFromMore() {
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    fun requestDeleteByDigit() {
        app.press(app.digitKey(2))
    }

    fun isDeleteDialogShown(): Boolean =
        textPresent(app.string(R.string.alarm_delete_title))

    fun awaitDeleteDialog(): Boolean =
        app.pumpUntil { isDeleteDialogShown() }

    fun awaitDeleteDialogClosed(): Boolean =
        app.pumpUntil { !isDeleteDialogShown() }

    fun confirmDelete() {
        app.composeRule.onNodeWithText(app.string(R.string.alarm_delete_confirm)).performClick()
        app.settle()
    }

    // -- layout contract -------------------------------------------------------

    fun assertEmptyTabHintBarAtBottom() {
        assertTrue("Call is documented", textPresent("Call"))
        assertTrue("and Settings", textPresent(app.string(R.string.hint_settings)))
        assertTrue("obvious OK hint is omitted", !textPresent("OK"))
        assertTrue("obvious Tabs hint is omitted", !textPresent("◀▶"))

        val root = app.composeRule.onRoot().getUnclippedBoundsInRoot()
        val hint = app.composeRule.onNodeWithText(app.string(R.string.hint_new_alarm))
            .getUnclippedBoundsInRoot()
        assertTrue(
            "the hint bar floats ${hint.bottom} vs root ${root.bottom}",
            hint.bottom > root.bottom - 48.dp,
        )
    }

    private fun textPresent(text: String, substring: Boolean = false): Boolean =
        app.composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
}
