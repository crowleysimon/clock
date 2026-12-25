package com.crowleysimon.clock.testing.robots.settings

import android.content.Context
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.R
import com.crowleysimon.clock.data.LicenseEntry
import com.crowleysimon.clock.data.Licenses
import com.crowleysimon.clock.testing.robots.ScreenRobot
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.clock.ui.screens.licences.LicencesScreen
import com.crowleysimon.clock.ui.theme.ClockTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/** Read-only licence resource checks and native-key scrolling for the isolated licences screen. */
class LicencesScreenRobot(
    driver: ScreenTestHarness,
) : ScreenRobot<ScreenTestHarness>(driver) {
    private val navigator = Navigator()

    fun allLicenceNames(): List<String> = Licenses.entries.map(::name)

    fun lastLicenceName(): String = name(Licenses.entries.last())

    fun show() {
        driver.setContent {
            ClockTheme {
                LicencesScreen()
            }
        }
        waitForIdle()
    }

    fun showAtLicences() {
        navigator.push(Screen.Licences)
        show()
    }

    fun focusNextRow() = press(Key.DirectionDown)

    fun focusPreviousRow() = press(Key.DirectionUp)

    fun scrollPastEnd() = press(List(Licenses.entries.size + 4) { Key.DirectionDown })

    fun confirmFocusedRow() = press(Key.DirectionCenter)

    fun assertTitleDisplayed() = assertTextDisplayed(string(R.string.licences_title))

    fun assertNoHintDock() = assertTagAbsent("hint-bar")

    /** Match each dependency and its licence on the same row, not two unrelated nodes. */
    fun assertFirstLicenceRowsDisplayed() {
        Licenses.entries.take(3).forEach { entry ->
            driver.withCompose {
                onNode(
                    hasText(name(entry), substring = true) and hasText(entry.licence),
                ).assertIsDisplayed()
            }
        }
    }

    fun assertStillAtLicences() {
        runOnIdle { assertEquals(Screen.Licences, navigator.current) }
    }

    fun assertNoCancelDialog() = assertTextAbsent(string(R.string.common_cancel))

    private fun name(entry: LicenseEntry): String {
        val resource: Any = entry.name
        assertTrue("${entry.groupPrefix} must use a string resource", resource is Int)
        val id = resource as Int
        assertEquals("string", context().resources.getResourceTypeName(id))
        return string(id)
    }

    private fun string(id: Int): String = context().getString(id)

    private fun press(keys: List<Key>) {
        keys.forEach { key ->
            pressKey(key)
            waitForIdle()
        }
    }

    private fun press(key: Key) = press(listOf(key))

    private fun context(): Context = ApplicationProvider.getApplicationContext()
}
