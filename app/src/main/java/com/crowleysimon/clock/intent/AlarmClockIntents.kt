package com.crowleysimon.clock.intent

import android.content.Intent
import android.provider.AlarmClock
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.timer.DurationEntry
import java.util.Calendar

/**
 * Pure parsed representation of standard Android [AlarmClock] cross-app intents.
 */
sealed interface AlarmClockRequest {
    data object ShowAlarms : AlarmClockRequest

    data object ShowTimers : AlarmClockRequest

    /**
     * Parsed `ACTION_SET_TIMER`. [durationMs] is non-null when `EXTRA_LENGTH`
     * falls within `1..DurationEntry.MAX_TOTAL_SECONDS`; otherwise null so the
     * caller opens the timer entry screen.
     */
    data class SetTimer(
        val durationMs: Long?,
        val message: String? = null,
        val skipUi: Boolean = false,
    ) : AlarmClockRequest

    /**
     * Parsed `ACTION_SET_ALARM`. [hour] and [minute] are both non-null when a
     * valid time was supplied (`hour` in `0..23`, `minute` in `0..59`, with an
     * omitted `EXTRA_MINUTES` defaulting to `0` per the Android `AlarmClock`
     * contract); otherwise both are null so the caller opens the alarm editor.
     */
    data class SetAlarm(
        val hour: Int?,
        val minute: Int?,
        val repeat: Repeat = Repeat.ONCE,
        val message: String? = null,
        val skipUi: Boolean = false,
    ) : AlarmClockRequest {
        val hasValidTime: Boolean get() = hour != null && minute != null
    }
}

/**
 * Pure intent-parsing rules for standard Android [AlarmClock] actions.
 */
object AlarmClockIntents {
    private val WEEKDAYS = setOf(
        Calendar.MONDAY,
        Calendar.TUESDAY,
        Calendar.WEDNESDAY,
        Calendar.THURSDAY,
        Calendar.FRIDAY,
    )
    private val WEEKENDS = setOf(
        Calendar.SATURDAY,
        Calendar.SUNDAY,
    )
    private val ALL_DAYS = WEEKDAYS + WEEKENDS

    fun parse(intent: Intent?): AlarmClockRequest? {
        if (intent == null) return null
        val action = intent.action ?: return null
        return parse(
            action = action,
            lengthSeconds = intent.intExtraOrNull(AlarmClock.EXTRA_LENGTH),
            hour = intent.intExtraOrNull(AlarmClock.EXTRA_HOUR),
            minutes = intent.intExtraOrNull(AlarmClock.EXTRA_MINUTES),
            days = intent.getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS),
            message = intent.getStringExtra(AlarmClock.EXTRA_MESSAGE),
            skipUi = intent.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false),
        )
    }

    fun parse(
        action: String?,
        lengthSeconds: Int? = null,
        hour: Int? = null,
        minutes: Int? = null,
        days: Collection<Int>? = null,
        message: String? = null,
        skipUi: Boolean = false,
    ): AlarmClockRequest? = when (action) {
        AlarmClock.ACTION_SHOW_ALARMS -> AlarmClockRequest.ShowAlarms
        AlarmClock.ACTION_SHOW_TIMERS -> AlarmClockRequest.ShowTimers
        AlarmClock.ACTION_SET_TIMER -> parseSetTimer(lengthSeconds, message, skipUi)
        AlarmClock.ACTION_SET_ALARM -> parseSetAlarm(hour, minutes, days, message, skipUi)
        else -> null
    }

    /**
     * Maps `AlarmClock.EXTRA_DAYS` (`Calendar.SUNDAY..SATURDAY`) onto Clock's
     * four-value [Repeat] enum. Partial day subsets that cannot be represented
     * fall back to [Repeat.ONCE] rather than firing on unrequested days.
     */
    fun mapDaysToRepeat(days: Collection<Int>?): Repeat {
        if (days.isNullOrEmpty()) return Repeat.ONCE
        val valid = days.filterTo(mutableSetOf()) { it in ALL_DAYS }
        return when (valid) {
            ALL_DAYS -> Repeat.DAILY
            WEEKDAYS -> Repeat.WEEKDAYS
            WEEKENDS -> Repeat.WEEKENDS
            else -> Repeat.ONCE
        }
    }

    private fun parseSetTimer(
        lengthSeconds: Int?,
        message: String?,
        skipUi: Boolean,
    ): AlarmClockRequest.SetTimer {
        val validDurationMs = lengthSeconds
            ?.takeIf { it > 0 && it.toLong() <= DurationEntry.MAX_TOTAL_SECONDS }
            ?.let { it.toLong() * 1_000L }
        return AlarmClockRequest.SetTimer(
            durationMs = validDurationMs,
            message = message?.trim()?.takeIf { it.isNotEmpty() },
            skipUi = skipUi,
        )
    }

    private fun parseSetAlarm(
        hour: Int?,
        minutes: Int?,
        days: Collection<Int>?,
        message: String?,
        skipUi: Boolean,
    ): AlarmClockRequest.SetAlarm {
        val normalizedMinutes = if (hour != null && minutes == null) 0 else minutes
        val valid = hour != null && hour in 0..23 && normalizedMinutes != null && normalizedMinutes in 0..59
        return AlarmClockRequest.SetAlarm(
            hour = if (valid) hour else null,
            minute = if (valid) normalizedMinutes else null,
            repeat = mapDaysToRepeat(days),
            message = message?.trim()?.takeIf { it.isNotEmpty() },
            skipUi = skipUi,
        )
    }

    private fun Intent.intExtraOrNull(key: String): Int? =
        if (hasExtra(key)) getIntExtra(key, Int.MIN_VALUE) else null
}
