package com.crowleysimon.clock.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.crowleysimon.clock.alarm.AlarmRules
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.timer.TimerState
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Keeps AlarmManager in step with the alarm store: one pending intent per
 * alarm (request code = the alarm id's hash), firing into ClockService with
 * FIRE_ALARM + the alarm id, plus one timer-expiry intent at the earliest
 * running timer's end. Exact while the platform permits exact alarms
 * (`USE_EXACT_ALARM` is install-granted; devices that still deny it fall back
 * to `setWindow`) — never crash, still schedule (Review Focus 5).
 */
class AlarmScheduler(
    private val context: Context,
    private val alarmManager: AlarmManager,
    private val repository: AlarmRepository,
    private val clock: Clock,
) {
    /**
     * (Re)schedules every enabled alarm after cancelling all pending fires.
     * [snoozeUntil] entries survive this wholesale re-arm: an alarm's pending
     * fire is min(nextFire, snooze) — a snoozed ONCE alarm that was disabled
     * at fire time still rings at its snooze time.
     */
    suspend fun scheduleAll(snoozeUntil: Map<String, Long> = emptyMap(), zone: ZoneId = clock.zone) {
        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(clock.millis()), zone)
        val alarms = repository.snapshot()
        for (alarm in alarms) {
            alarmManager.cancel(firePendingIntent(alarm.id))
        }
        for (alarm in alarms) {
            val next = AlarmRules.nextFire(alarm.hour, alarm.minute, alarm.repeatValue(), now)
            val snoozedAt = snoozeUntil[alarm.id]
            val fireAt = when {
                next != null && snoozedAt != null -> minOf(next, snoozedAt)
                next != null -> next
                snoozedAt != null -> snoozedAt
                else -> continue
            }
            if (!alarm.enabled && snoozedAt == null) continue
            scheduleFire(alarm.id, fireAt)
        }
    }

    /** Re-arms one alarm's pending intent at an absolute epoch (a snooze). */
    fun scheduleSnooze(alarmId: String, fireAtEpoch: Long) {
        scheduleFire(alarmId, fireAtEpoch)
    }

    /**
     * Replaces the single timer-expiry fire with [timer]'s end, or clears it
     * when no timer remains. The machine always passes its earliest active
     * timer, so one pending intent covers the whole list.
     */
    fun scheduleTimer(timer: TimerState?) {
        val operation = timerPendingIntent()
        alarmManager.cancel(operation)
        if (timer != null) {
            scheduleFire(operation, timer.endsAt)
        }
    }

    suspend fun cancel(alarmId: String) {
        alarmManager.cancel(firePendingIntent(alarmId))
    }

    suspend fun cancelAll() {
        for (alarm in repository.snapshot()) {
            alarmManager.cancel(firePendingIntent(alarm.id))
        }
    }

    fun canScheduleExactAlarms(): Boolean = alarmManager.canScheduleExactAlarms()

    private fun scheduleFire(alarmId: String, fireAtEpoch: Long) {
        scheduleFire(firePendingIntent(alarmId), fireAtEpoch)
    }

    private fun scheduleFire(operation: PendingIntent, fireAtEpoch: Long) {
        if (alarmManager.canScheduleExactAlarms()) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAtEpoch, operation)
        } else {
            alarmManager.setWindow(AlarmManager.RTC_WAKEUP, fireAtEpoch, WINDOW_LENGTH_MS, operation)
        }
    }

    private fun firePendingIntent(alarmId: String): PendingIntent =
        PendingIntent.getForegroundService(
            context,
            alarmId.hashCode(),
            Intent(context, ClockService::class.java)
                .setAction(ACTION_FIRE_ALARM)
                .putExtra(EXTRA_ALARM_ID, alarmId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun timerPendingIntent(): PendingIntent =
        PendingIntent.getForegroundService(
            context,
            TIMER_REQUEST_CODE,
            Intent(context, ClockService::class.java).setAction(ACTION_FIRE_TIMER),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun AlarmEntity.repeatValue(): Repeat =
        Repeat.entries.firstOrNull { it.name == repeat } ?: Repeat.ONCE

    companion object {
        const val ACTION_FIRE_ALARM = "com.crowleysimon.clock.action.FIRE_ALARM"
        const val EXTRA_ALARM_ID = "com.crowleysimon.clock.extra.ALARM_ID"
        const val ACTION_FIRE_TIMER = "com.crowleysimon.clock.action.FIRE_TIMER"

        /** Inexact fallback: anywhere within ten minutes of the intended fire. */
        const val WINDOW_LENGTH_MS = 10 * 60_000L

        private const val TIMER_REQUEST_CODE = 0x74696d65
    }
}
