package com.crowleysimon.clock.testing.robots.alarmscreens

import android.content.Context
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.testing.robots.ScreenRobot
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.testing.testSettingsStore
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.robolectric.shadows.ShadowLooper

/** Shared fake-clock and repository fixture; concrete robots own their navigation and screen. */
abstract class AlarmRobot(
    driver: ScreenTestHarness,
) : ScreenRobot<ScreenTestHarness>(driver) {
    val clock = MutableClock(nowMillis = 1_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val dao = FakeAlarmDao()
    private val settings = testSettingsStore(context(), scope)
    private val machine = ClockStateMachine(
        scope = scope,
        clock = clock,
        ringer = FakeRinger(),
        tickIntervalMs = 10,
        alarmRepository = AlarmRepository(dao, clock),
        settings = settings,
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

    fun assertCurrentScreen(expected: Screen) {
        runOnIdle { assertEquals(expected, navigator.current) }
    }

    fun pumpUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            waitForIdle()
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        return condition()
    }

    protected fun alarm(
        id: String,
        hour: Int,
        minute: Int,
        repeat: Repeat,
        enabled: Boolean,
    ) = AlarmEntity(
        id = id,
        hour = hour,
        minute = minute,
        repeat = repeat.name,
        enabled = enabled,
        createdAt = 0L,
        updatedAt = 0L,
    )

    protected fun nativeKey(key: Key) {
        pressKey(key)
        waitForIdle()
    }

    protected fun nativeKeys(keys: List<Key>) {
        keys.forEach(::nativeKey)
    }

    protected fun nativeDigit(digit: Int) {
        nativeKey(
            when (digit) {
                0 -> Key.Zero
                1 -> Key.One
                2 -> Key.Two
                3 -> Key.Three
                4 -> Key.Four
                5 -> Key.Five
                6 -> Key.Six
                7 -> Key.Seven
                8 -> Key.Eight
                9 -> Key.Nine
                else -> throw IllegalArgumentException("Not a keypad digit: $digit")
            },
        )
    }

    protected fun nativeDigits(digits: IntArray) {
        digits.forEach(::nativeDigit)
    }

    protected val density: Density get() = driver.withCompose { density }

    protected fun awaitTag(tag: String, timeoutMillis: Long = 5_000) {
        driver.withCompose { waitUntilAtLeastOneExists(hasTestTag(tag), timeoutMillis) }
    }

    protected fun assertEditorOwnsKeypadFocus() {
        driver.withCompose { onNode(isFocusable() and isFocused()).assertIsFocused() }
    }

    protected fun assertSelectedTabExists(title: String) {
        driver.withCompose { onNode(hasText(title) and isSelected()).assertExists() }
    }

    protected fun textLayoutAndUnclippedBounds(
        text: String,
        useUnmergedTree: Boolean = false,
    ): Pair<TextLayoutResult, DpRect> = driver.withCompose {
        val node = onNodeWithText(text, useUnmergedTree = useUnmergedTree)
        node.textLayoutResult() to node.getUnclippedBoundsInRoot()
    }

    protected fun unclippedBoundsOfText(text: String): DpRect = driver.withCompose {
        onNodeWithText(text).getUnclippedBoundsInRoot()
    }

    protected fun displayedClippedTextBounds(text: String): DpRect = driver.withCompose {
        onNodeWithText(text, useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
    }

    protected fun clippedTagBounds(tag: String): DpRect = driver.withCompose {
        onNodeWithTag(tag).getBoundsInRoot()
    }

    protected fun clippedRootBounds(): DpRect = driver.withCompose { onRoot().getBoundsInRoot() }

    private fun SemanticsNodeInteraction.textLayoutResult(): TextLayoutResult {
        val action = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        checkNotNull(action) { "the node has no text layout semantics" }
        val results = mutableListOf<TextLayoutResult>()
        action.invoke(results)
        return results.single()
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()
}
