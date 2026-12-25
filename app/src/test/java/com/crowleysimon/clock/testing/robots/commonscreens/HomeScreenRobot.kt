package com.crowleysimon.clock.testing.robots.commonscreens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.testing.robots.ScreenRobot
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.screens.home.HomeScreen
import com.crowleysimon.clock.ui.theme.ClockTheme
import java.time.Clock

/** The Home shell's tab navigation, selected states, content and shortcut legend. */
class HomeScreenRobot(
    driver: ScreenTestHarness,
) : ScreenRobot<ScreenTestHarness>(driver) {
    fun render(
        clock: Clock,
        navigator: Navigator,
        controller: AppController,
        connection: ClockConnection,
        timersTabTitle: String,
    ) {
        driver.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    HomeScreen(
                        navigator = navigator,
                        controller = controller,
                        connection = connection,
                    )
                }
            }
        }
        awaitAnyText(timersTabTitle)
    }

    fun assertAppTitleIsDisplayed(title: String) {
        assertTextDisplayed(title)
    }

    fun assertTabIsSelected(title: String) = driver.withCompose {
        onNode(hasText(title) and isSelected()).assertExists()
    }

    fun assertTabIsNotSelected(title: String) {
        assertTextNotSelected(title)
    }

    fun selectNextTab() {
        press(Key.DirectionRight)
    }

    fun selectPreviousTab() {
        press(Key.DirectionLeft)
    }

    fun selectStopwatchFromTimers() {
        press(listOf(Key.DirectionRight, Key.DirectionRight))
        awaitStopwatch()
    }

    fun assertNewTimerRowIsDisplayed(label: String) {
        assertTextDisplayed(label)
    }

    fun assertNewTimerRowIsAbsent(label: String) {
        assertTextAbsent(label)
    }

    fun assertAlarmRowIsDisplayed() {
        awaitAnyText(ALARM_ROW, substring = true)
        assertTextDisplayed(ALARM_ROW, substring = true)
    }

    fun awaitStopwatch() = driver.withCompose {
        waitUntilAtLeastOneExists(hasTestTag(STOPWATCH_TAG), timeoutMillis = 5_000)
    }

    fun assertStopwatchElapsedExists() {
        assertTagExists(STOPWATCH_TAG)
    }

    fun assertAlarmRowIsAbsent() {
        assertTextAbsent(ALARM_ROW, substring = true)
    }

    fun assertTimerHintsAreDisplayed(newTimerHint: String, settingsHint: String) {
        assertTextDisplayed(newTimerHint)
        assertTextDisplayed(settingsHint)
        assertTextAbsent("OK")
        assertTextAbsent("◀▶")
    }

    fun assertStopwatchHintsAreDisplayed(settingsHint: String) {
        assertTextDisplayed(settingsHint)
        assertTextAbsent("1-3")
        assertTextAbsent("OK")
        assertTextAbsent("◀▶")
    }

    private fun press(keys: List<Key>) {
        keys.forEach { key ->
            pressKey(key)
            waitForIdle()
        }
    }

    private fun press(key: Key) = press(listOf(key))

    private companion object {
        const val ALARM_ROW = "07:30 Daily"
        const val STOPWATCH_TAG = "stopwatch-elapsed"
    }
}
