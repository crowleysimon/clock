package com.crowleysimon.clock.status

import com.crowleysimon.clock.alarm.AlarmRules
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.timer.TimerRules
import com.crowleysimon.clock.timer.TimerState
import com.crowleysimon.family.ui.status.FamilyStatusContract
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** Glanceable status row exposed via [ClockStatusProvider]. */
data class ClockStatusSnapshot(
    val text: String,
    val kind: String,
    val targetEpochMs: Long,
    val label: String,
)

/**
 * Pure formatter deriving the Launcher glanceable status summary from the
 * clock's live timers and alarms. Active running timers take priority over
 * scheduled alarms; returns `null` when neither is active.
 */
object ClockStatusFormatter {

    fun format(
        timers: List<TimerState>,
        alarms: List<AlarmEntity>,
        snoozeUntil: Map<String, Long> = emptyMap(),
        nowEpochMs: Long,
        zone: ZoneId,
        nowElapsedMs: Long? = null,
    ): ClockStatusSnapshot? {
        val durationNow: (TimerState) -> Long = {
            if (it.endsAtElapsed != null) nowElapsedMs ?: nowEpochMs else nowEpochMs
        }
        val nextTimer = timers
            .filterNot { TimerRules.isRinging(it, durationNow(it)) }
            .minByOrNull { TimerRules.remaining(it, durationNow(it)) }
        if (nextTimer != null) {
            val remainingMs = TimerRules.remaining(nextTimer, durationNow(nextTimer))
            return ClockStatusSnapshot(
                text = "Timer ${formatRemaining(remainingMs)}",
                kind = FamilyStatusContract.Clock.KIND_TIMER,
                targetEpochMs = nowEpochMs + remainingMs,
                label = "",
            )
        }

        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowEpochMs), zone)
        var earliestAlarmFire: Long? = null
        for (alarm in alarms) {
            val repeat = Repeat.entries.firstOrNull { it.name == alarm.repeat } ?: Repeat.ONCE
            val scheduled = if (alarm.enabled) {
                AlarmRules.nextFire(alarm.hour, alarm.minute, repeat, now)
            } else {
                null
            }
            val snoozed = snoozeUntil[alarm.id]?.takeIf { it > nowEpochMs }
            val fireAt = listOfNotNull(scheduled, snoozed).minOrNull() ?: continue
            if (earliestAlarmFire == null || fireAt < earliestAlarmFire) {
                earliestAlarmFire = fireAt
            }
        }
        val fireAt = earliestAlarmFire ?: return null
        val fireTime = ZonedDateTime.ofInstant(Instant.ofEpochMilli(fireAt), zone)
        return ClockStatusSnapshot(
            text = "Alarm ${AlarmRules.display(fireTime.hour, fireTime.minute)}",
            kind = FamilyStatusContract.Clock.KIND_ALARM,
            targetEpochMs = fireAt,
            label = "",
        )
    }

    /** Formats remaining timer millis concisely (`04:30` under an hour, `1:05:00` from 1h up). */
    fun formatRemaining(remainingMs: Long): String {
        val totalSeconds = ((remainingMs.coerceAtLeast(0L) + 999L) / 1_000L)
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%02d:%02d".format(minutes, seconds)
        }
    }
}
