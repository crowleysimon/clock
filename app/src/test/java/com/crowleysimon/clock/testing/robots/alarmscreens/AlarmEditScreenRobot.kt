package com.crowleysimon.clock.testing.robots.alarmscreens

import com.crowleysimon.clock.testing.robots.ScreenTestHarness

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.screens.alarm.AlarmEditScreen
import com.crowleysimon.clock.ui.theme.ClockTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/** Keypad, repeat, layout, and save operations for the isolated alarm editor. */
class AlarmEditScreenRobot(
    driver: ScreenTestHarness,
) : AlarmRobot(driver) {
    override val navigator = Navigator()

    /** Renders the editor alone; `alarmId = null` is the new-alarm case. */
    fun show(alarmId: String?) {
        driver.setContent {
            CompositionLocalProvider(LocalClock provides clock) {
                ClockTheme {
                    AlarmEditScreen(
                        connection = connection,
                        navigator = navigator,
                        alarmId = alarmId,
                    )
                }
            }
        }
        waitForIdle()
    }

    fun showAtMinimumWidth() {
        driver.setContent {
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
        waitForIdle()
    }

    fun editTime(vararg digits: Int) = nativeDigits(digits)

    fun clearTime() = nativeKey(Key.Back)

    fun leaveEmptyEditor() = nativeKey(Key.Back)

    fun save() = nativeKey(Key.DirectionCenter)

    fun toggleRepeat() = nativeKey(Key.DirectionRight)

    fun previousRepeat() = nativeKey(Key.DirectionLeft)

    fun assertKeypadFocused() = assertEditorOwnsKeypadFocus()

    /** Each unit label's centre remains under the centre of its own digit group. */
    fun assertLabelsCentredUnder(display: String, groups: List<Pair<IntRange, String>>) {
        val (layout, bounds) = textLayoutAndUnclippedBounds(display)
        val density = this.density
        groups.forEach { (digitRange, unit) ->
            val left = layout.getHorizontalPosition(digitRange.first, usePrimaryDirection = true)
            val right = layout.getHorizontalPosition(digitRange.last + 1, usePrimaryDirection = true)
            val expected = bounds.left + with(density) { ((left + right) / 2f).toDp() }
            val label = unclippedBoundsOfText(unit)
            val actual = (label.left + label.right) / 2f
            assertEquals(
                "'$unit' must sit centred under its own digits",
                expected.value,
                actual.value,
                1f,
            )
        }
    }

    fun assertDisplayFits200dp(display: String) {
        val (layout, bounds) = textLayoutAndUnclippedBounds(display, useUnmergedTree = true)
        val box = driver.boundsOfTag("alarm-200dp")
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

    fun assertDefaultLabelsCentred() {
        assertLabelsCentredUnder(
            display = "07:00",
            groups = listOf(
                0..1 to string(R.string.alarm_unit_hours),
                3..4 to string(R.string.alarm_unit_minutes),
            ),
        )
    }
}
