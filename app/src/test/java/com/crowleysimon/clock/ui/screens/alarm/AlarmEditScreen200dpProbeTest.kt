package com.crowleysimon.clock.ui.screens.alarm

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.testing.testSettingsStore
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.theme.ClockTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class AlarmEditScreen200dpProbeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val clock = MutableClock(nowMillis = 1_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dao = FakeAlarmDao()
    private val machine = ClockStateMachine(
        scope = scope,
        clock = clock,
        ringer = FakeRinger(),
        tickIntervalMs = 10,
        alarmRepository = AlarmRepository(dao, clock),
        settings = testSettingsStore(context(), scope),
    )
    private val connection = ClockConnection(
        context = context(),
        machine = machine,
        launchService = { },
    )
    private val navigator = Navigator()

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun setScreen() {
        composeRule.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    Box(modifier = Modifier.width(200.dp).testTag("alarm-200dp")) {
                        AlarmEditScreen(
                            connection = connection,
                            navigator = navigator,
                            alarmId = null,
                        )
                    }
                }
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

    private fun SemanticsNodeInteraction.textLayoutResult(): TextLayoutResult {
        val action = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        checkNotNull(action) { "the node has no text layout semantics" }
        val results = mutableListOf<TextLayoutResult>()
        action.invoke(results)
        return results.single()
    }

    private fun report(display: String) {
        val node = composeRule.onNodeWithText(display, useUnmergedTree = true)
        val layout = node.textLayoutResult()
        val bounds = node.getUnclippedBoundsInRoot()
        val box = composeRule.onNodeWithTag("alarm-200dp").getUnclippedBoundsInRoot()
        println(
            "PROBE display=$display size=${layout.size} lineCount=${layout.lineCount} " +
                "ellipsized=${layout.isLineEllipsized(0)} didOverflowHeight=${layout.didOverflowHeight} " +
                "lineLeft=${layout.getLineLeft(0)} lineRight=${layout.getLineRight(0)} " +
                "bounds=$bounds box=$box",
        )
        assertEquals(display, 1, layout.lineCount)
        assertFalse(display, layout.isLineEllipsized(0))
        assertFalse(display, layout.didOverflowHeight)
        assertTrue(display, layout.getLineLeft(0) >= -1f)
        assertTrue(display, layout.getLineRight(0) <= layout.size.width + 1f)
        assertTrue(display, bounds.left >= box.left - 0.5.dp)
        assertTrue(display, bounds.right <= box.right + 0.5.dp)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun probeDefault0700() {
        setScreen()
        report("07:00")
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun probeWidest2359() {
        setScreen()
        press(listOf(Key.Back, Key.Two, Key.Three, Key.Five, Key.Nine))
        report("23:59")
    }
}
