package com.crowleysimon.clock.ui.screens.licences

import android.content.Context
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.R
import com.crowleysimon.clock.data.LicenseEntry
import com.crowleysimon.clock.data.Licenses
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.clock.ui.theme.ClockTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
    val composeRule = createComposeRule()

    private val navigator = Navigator()

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context().getString(id)

    private fun name(entry: LicenseEntry): String {
        val resource: Any = entry.name
        assertTrue("${entry.groupPrefix} must use a string resource", resource is Int)
        val id = resource as Int
        assertEquals("string", context().resources.getResourceTypeName(id))
        return str(id)
    }

    private fun setScreen() {
        composeRule.setContent {
            ClockTheme {
                LicencesScreen()
            }
        }
        composeRule.waitForIdle()
    }

    private fun press(keys: List<Key>) {
        keys.forEach { key ->
            composeRule.onRoot().performKeyInput { pressKey(key) }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun allLicenceNamesAreRenderedFromStringResources() {
        val names = Licenses.entries.map { name(it) }
        setScreen()

        names.forEach { name ->
            composeRule.onNodeWithText(name, substring = true).assertIsDisplayed()
            press(listOf(Key.DirectionDown))
        }
    }

    @Test
    fun `the title and the first licence entries are on screen`() {
        setScreen()

        composeRule.onNodeWithText(str(R.string.licences_title)).assertIsDisplayed()
        // Each row shows the dependency and its licence: the whole point of
        // the screen is that a user can check what the app is built on. The
        // licence text repeats across rows, so match the row's own name and
        // read the licence off that same row.
        Licenses.entries.take(3).forEach { entry ->
            composeRule.onNode(
                hasText(name(entry), substring = true) and hasText(entry.licence),
            ).assertIsDisplayed()
        }
        composeRule.onNodeWithTag("hint-bar").assertDoesNotExist()
    }

    @Test
    fun `the whole list is reachable with Down`() {
        setScreen()

        // The list is a scrolling DpadList: step exactly to the last entry
        // (wrapping would pass the end back into the top rows).
        press(List(Licenses.entries.size - 1) { Key.DirectionDown })

        composeRule.onNodeWithText(name(Licenses.entries.last()), substring = true).assertIsDisplayed()
    }

    @Test
    fun upAtTheTopWrapsToTheLastEntry() {
        setScreen()

        press(listOf(Key.DirectionUp))

        // DpadList wraps at the top like every other list on the device: one
        // Up from the first row lands on the last and scrolls it into view.
        composeRule.onNodeWithText(name(Licenses.entries.last()), substring = true).assertIsDisplayed()
    }

    @Test
    fun `OK is a no-op because the list is read-only`() {
        navigator.push(Screen.Licences)
        setScreen()

        press(listOf(Key.DirectionCenter))

        // Nothing is wired to onConfirm, so OK must neither navigate away nor
        // open any dialog over the licences.
        composeRule.runOnIdle { assertEquals(Screen.Licences, navigator.current) }
        composeRule.onNodeWithText(str(R.string.licences_title)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.common_cancel)).assertDoesNotExist()
    }
}
