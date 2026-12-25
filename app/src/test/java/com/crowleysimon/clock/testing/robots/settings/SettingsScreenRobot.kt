package com.crowleysimon.clock.testing.robots.settings

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.ThemeMode
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.testing.robots.ScreenRobot
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.testing.testSettingsStore
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.clock.ui.screens.settings.SettingsScreen
import com.crowleysimon.clock.ui.theme.ClockTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals

/** Shared fake-clock fixture for isolated settings and the real-root permission path. */
abstract class SettingsRobot(
    driver: ScreenTestHarness,
) : ScreenRobot<ScreenTestHarness>(driver) {
    protected val clock = MutableClock(nowMillis = 1_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val machine = ClockStateMachine(
        scope = scope,
        clock = clock,
        ringer = FakeRinger(),
        tickIntervalMs = 10,
        alarmRepository = AlarmRepository(FakeAlarmDao(), clock),
        settings = testSettingsStore(context(), scope),
    )
    protected val connection = ClockConnection(
        context = context(),
        machine = machine,
        launchService = { /* no service in UI tests */ },
    )
    protected abstract val navigator: Navigator

    fun close() {
        scope.cancel()
    }

    fun string(id: Int): String = context().getString(id)

    fun assertSnoozeMinutes(expected: Long) {
        runOnIdle { assertEquals(expected, machine.snoozeMinutes.value) }
    }

    fun assertThemeMode(expected: ThemeMode) {
        runOnIdle { assertEquals(expected, machine.themeMode.value) }
    }

    fun assertHintBarStyle(expected: HintBarStyle) {
        runOnIdle { assertEquals(expected, machine.hintBarStyle.value) }
    }

    fun awaitAppearanceOverride() {
        waitUntil(timeoutMillis = 5_000) { machine.hasAppearanceOverride.value }
    }

    fun awaitAppearanceOverrideCleared() {
        waitUntil(timeoutMillis = 5_000) { !machine.hasAppearanceOverride.value }
    }

    fun assertCurrentScreen(expected: Screen) {
        runOnIdle { assertEquals(expected, navigator.current) }
    }

    /** Native root key input, preserving one composition idle wait after every key. */
    protected fun press(keys: List<Key>) {
        keys.forEach { key ->
            pressKey(key)
            waitForIdle()
        }
    }

    protected fun press(key: Key) = press(listOf(key))

    private fun context(): Context = ApplicationProvider.getApplicationContext()
}

/** Numbered settings rows, native-key adjustment, touch activation, and live settings values. */
class SettingsScreenRobot(
    driver: ScreenTestHarness,
) : SettingsRobot(driver) {
    override val navigator = Navigator()

    fun show() {
        navigator.push(Screen.Settings)
        driver.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    SettingsScreen(connection = connection, navigator = navigator)
                }
            }
        }
        awaitAnyText(string(R.string.settings_title), timeoutMillis = 5_000)
    }

    fun focusNextRows(count: Int = 1) = press(List(count) { Key.DirectionDown })

    fun focusPreviousRows(count: Int = 1) = press(List(count) { Key.DirectionUp })

    fun adjustRight(times: Int = 1) = press(List(times) { Key.DirectionRight })

    fun adjustLeft() = press(Key.DirectionLeft)

    fun confirmFocusedRow() = press(Key.DirectionCenter)

    fun selectThemeWithDigit() = press(Key.One)

    fun selectSnoozeWithDigit() = press(Key.Two)

    fun selectHintStyleWithDigit() = press(Key.Six)

    fun tapRow(text: String) = clickText(text, substring = true)

    fun awaitRow(text: String) = awaitAnyText(text, substring = true, timeoutMillis = 5_000)

    fun awaitFollowFamilyRow() {
        awaitAnyText("8 ${string(R.string.settings_follow_family)}", timeoutMillis = 5_000)
    }

    fun assertFollowFamilyAbsent() = assertTextAbsent(string(R.string.settings_follow_family), substring = true)
}
