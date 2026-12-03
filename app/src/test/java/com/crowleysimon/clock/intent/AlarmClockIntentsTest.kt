package com.crowleysimon.clock.intent

import android.content.Intent
import android.provider.AlarmClock
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.timer.DurationEntry
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AlarmClockIntentsTest {

    @Test
    fun nullAndNonAlarmClockActionsReturnNull() {
        assertNull(AlarmClockIntents.parse(intent = null))
        assertNull(AlarmClockIntents.parse(Intent()))
        assertNull(AlarmClockIntents.parse(Intent(Intent.ACTION_MAIN)))
        assertNull(AlarmClockIntents.parse(action = "com.example.UNKNOWN"))
    }

    @Test
    fun showAlarmsAndShowTimersParseDirectly() {
        assertEquals(
            AlarmClockRequest.ShowAlarms,
            AlarmClockIntents.parse(Intent(AlarmClock.ACTION_SHOW_ALARMS)),
        )
        assertEquals(
            AlarmClockRequest.ShowTimers,
            AlarmClockIntents.parse(Intent(AlarmClock.ACTION_SHOW_TIMERS)),
        )
    }

    @Test
    fun setTimerParsesValidLengthMessageAndSkipUi() {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, 90)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "  Tea  ")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)

        assertEquals(
            AlarmClockRequest.SetTimer(
                durationMs = 90_000L,
                message = "Tea",
                skipUi = true,
            ),
            AlarmClockIntents.parse(intent),
        )
    }

    @Test
    fun setTimerRespectsDurationBoundsAndMissingLength() {
        val missing = AlarmClockIntents.parse(Intent(AlarmClock.ACTION_SET_TIMER))
        assertEquals(AlarmClockRequest.SetTimer(durationMs = null), missing)

        val zero = AlarmClockIntents.parse(
            Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, 0),
        )
        assertEquals(AlarmClockRequest.SetTimer(durationMs = null), zero)

        val negative = AlarmClockIntents.parse(
            Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, -5),
        )
        assertEquals(AlarmClockRequest.SetTimer(durationMs = null), negative)

        val maxAllowed = DurationEntry.MAX_TOTAL_SECONDS.toInt()
        val atMax = AlarmClockIntents.parse(
            Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, maxAllowed),
        )
        assertEquals(
            AlarmClockRequest.SetTimer(durationMs = maxAllowed.toLong() * 1_000L),
            atMax,
        )

        val overMax = AlarmClockIntents.parse(
            Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, maxAllowed + 1),
        )
        assertEquals(AlarmClockRequest.SetTimer(durationMs = null), overMax)
    }

    @Test
    fun setTimerNormalizesBlankMessageToNull() {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, 30)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "   ")

        val parsed = AlarmClockIntents.parse(intent) as AlarmClockRequest.SetTimer
        assertNull(parsed.message)
        assertEquals(30_000L, parsed.durationMs)
    }

    @Test
    fun setAlarmParsesValidHourMinutesDaysMessageAndSkipUi() {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, 6)
            .putExtra(AlarmClock.EXTRA_MINUTES, 45)
            .putIntegerArrayListExtra(
                AlarmClock.EXTRA_DAYS,
                arrayListOf(
                    Calendar.MONDAY,
                    Calendar.TUESDAY,
                    Calendar.WEDNESDAY,
                    Calendar.THURSDAY,
                    Calendar.FRIDAY,
                ),
            )
            .putExtra(AlarmClock.EXTRA_MESSAGE, "Work")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)

        val parsed = AlarmClockIntents.parse(intent) as AlarmClockRequest.SetAlarm
        assertTrue(parsed.hasValidTime)
        assertEquals(6, parsed.hour)
        assertEquals(45, parsed.minute)
        assertEquals(Repeat.WEEKDAYS, parsed.repeat)
        assertEquals("Work", parsed.message)
        assertTrue(parsed.skipUi)
    }

    @Test
    fun setAlarmDefaultsMissingMinutesToZeroWhenHourIsValid() {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, 7)

        val parsed = AlarmClockIntents.parse(intent) as AlarmClockRequest.SetAlarm
        assertTrue(parsed.hasValidTime)
        assertEquals(7, parsed.hour)
        assertEquals(0, parsed.minute)
        assertEquals(Repeat.ONCE, parsed.repeat)
    }

    @Test
    fun setAlarmAcceptsBoundaryTimes() {
        val midnight = AlarmClockIntents.parse(
            action = AlarmClock.ACTION_SET_ALARM,
            hour = 0,
            minutes = 0,
        ) as AlarmClockRequest.SetAlarm
        assertTrue(midnight.hasValidTime)
        assertEquals(0, midnight.hour)
        assertEquals(0, midnight.minute)

        val endOfDay = AlarmClockIntents.parse(
            action = AlarmClock.ACTION_SET_ALARM,
            hour = 23,
            minutes = 59,
        ) as AlarmClockRequest.SetAlarm
        assertTrue(endOfDay.hasValidTime)
        assertEquals(23, endOfDay.hour)
        assertEquals(59, endOfDay.minute)
    }

    @Test
    fun setAlarmRejectsMissingHourAndOutOfRangeValues() {
        val missingBoth = AlarmClockIntents.parse(Intent(AlarmClock.ACTION_SET_ALARM))
            as AlarmClockRequest.SetAlarm
        assertFalse(missingBoth.hasValidTime)
        assertNull(missingBoth.hour)
        assertNull(missingBoth.minute)

        val missingHour = AlarmClockIntents.parse(
            Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_MINUTES, 30),
        ) as AlarmClockRequest.SetAlarm
        assertFalse(missingHour.hasValidTime)

        listOf(
            -1 to 0,
            24 to 0,
            7 to -1,
            7 to 60,
        ).forEach { (h, m) ->
            val parsed = AlarmClockIntents.parse(
                action = AlarmClock.ACTION_SET_ALARM,
                hour = h,
                minutes = m,
            ) as AlarmClockRequest.SetAlarm
            assertFalse("Expected ($h, $m) to be invalid", parsed.hasValidTime)
            assertNull(parsed.hour)
            assertNull(parsed.minute)
        }
    }

    @Test
    fun mapDaysToRepeatCoversAllBucketsAndEdgeCases() {
        assertEquals(Repeat.ONCE, AlarmClockIntents.mapDaysToRepeat(null))
        assertEquals(Repeat.ONCE, AlarmClockIntents.mapDaysToRepeat(emptyList()))
        assertEquals(
            Repeat.DAILY,
            AlarmClockIntents.mapDaysToRepeat(
                listOf(
                    Calendar.SUNDAY,
                    Calendar.MONDAY,
                    Calendar.TUESDAY,
                    Calendar.WEDNESDAY,
                    Calendar.THURSDAY,
                    Calendar.FRIDAY,
                    Calendar.SATURDAY,
                ),
            ),
        )
        assertEquals(
            Repeat.WEEKDAYS,
            AlarmClockIntents.mapDaysToRepeat(
                listOf(
                    Calendar.MONDAY,
                    Calendar.TUESDAY,
                    Calendar.WEDNESDAY,
                    Calendar.THURSDAY,
                    Calendar.FRIDAY,
                ),
            ),
        )
        assertEquals(
            Repeat.WEEKENDS,
            AlarmClockIntents.mapDaysToRepeat(listOf(Calendar.SATURDAY, Calendar.SUNDAY)),
        )
        assertEquals(
            Repeat.ONCE,
            AlarmClockIntents.mapDaysToRepeat(listOf(Calendar.MONDAY, Calendar.WEDNESDAY)),
        )
        assertEquals(
            Repeat.WEEKENDS,
            AlarmClockIntents.mapDaysToRepeat(listOf(Calendar.SATURDAY, Calendar.SUNDAY, 99, -1)),
        )
        assertEquals(
            Repeat.ONCE,
            AlarmClockIntents.mapDaysToRepeat(listOf(0, 8, 99)),
        )
    }
}
