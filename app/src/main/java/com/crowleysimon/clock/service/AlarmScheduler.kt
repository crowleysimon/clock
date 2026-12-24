package com.crowleysimon.clock.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.crowleysimon.clock.alarm.AlarmRules
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.timer.TimerState
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

interface AlarmGateway {
    fun cancel(operation: PendingIntent)
    fun canScheduleExact(): Boolean
    fun schedule(type: Int, triggerAt: Long, windowMs: Long, operation: PendingIntent, exact: Boolean)
}

class AndroidAlarmGateway(private val manager: AlarmManager) : AlarmGateway {
    override fun cancel(operation: PendingIntent) = manager.cancel(operation)
    override fun canScheduleExact(): Boolean = manager.canScheduleExactAlarms()
    override fun schedule(type: Int, triggerAt: Long, windowMs: Long, operation: PendingIntent, exact: Boolean) {
        if (exact) manager.setExactAndAllowWhileIdle(type, triggerAt, operation)
        else manager.setWindow(type, triggerAt, windowMs, operation)
    }
}

/** Idempotent, per-alarm AlarmManager operations. Identities include the ID URI. */
class AlarmScheduler(
    private val context: Context,
    alarmManager: AlarmManager,
    private val repository: AlarmRepository,
    private val clock: Clock,
    private val gateway: AlarmGateway = AndroidAlarmGateway(alarmManager),
) {
    /** Legacy direct API retained for receivers/tests; no pre-emptive cancel-all. */
    suspend fun scheduleAll(snoozeUntil: Map<String, Long> = emptyMap(), zone: ZoneId = clock.zone) {
        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(clock.millis()), zone)
        for (alarm in repository.snapshot()) {
            val snoozedAt = snoozeUntil[alarm.id]?.takeIf { it > clock.millis() }
            val fireAt = snoozedAt ?: if (alarm.enabled) {
                AlarmRules.nextFire(alarm.hour, alarm.minute, alarm.repeatValue(), now)
            } else null
            if (fireAt != null) scheduleFire(alarm.id, fireAt) else cancel(alarm.id)
        }
    }

    /** Apply a single desired row. Enabled fires replace in place, never cancel first. */
    fun apply(alarmId: String, alarm: AlarmEntity?, snoozedAt: Long?, zone: ZoneId?) {
        if (alarm == null) {
            cancel(alarmId)
        } else {
            scheduleAllRow(alarm, snoozedAt, zone ?: clock.zone)
        }
    }

    private fun scheduleAllRow(alarm: AlarmEntity, snoozedAt: Long?, zone: ZoneId) {
        // Cancel the identity used by old app versions during migration. New
        // identities differ by data URI even when their String hashes collide.
        cancelLegacy(alarm.id)
        val fireAt = snoozedAt ?: if (alarm.enabled) {
            AlarmRules.nextFire(
                alarm.hour,
                alarm.minute,
                alarm.repeatValue(),
                ZonedDateTime.ofInstant(Instant.ofEpochMilli(clock.millis()), zone),
            )
        } else null
        if (fireAt != null) scheduleFire(alarm.id, fireAt) else cancel(alarm.id)
    }

    fun scheduleSnooze(alarmId: String, fireAtEpoch: Long) = scheduleFire(alarmId, fireAtEpoch)

    fun scheduleTimer(timer: TimerState?) {
        val operation = timerPendingIntent()
        gateway.cancel(operation)
        if (timer != null) {
            val elapsed = timer.endsAtElapsed
            scheduleFire(
                operation,
                timer.endsAt,
                if (elapsed != null) AlarmManager.ELAPSED_REALTIME_WAKEUP else AlarmManager.RTC_WAKEUP,
                elapsed,
            )
        }
    }

    fun cancel(alarmId: String) {
        gateway.cancel(firePendingIntent(alarmId))
        cancelLegacy(alarmId)
    }

    suspend fun cancelAll() {
        for (alarm in repository.snapshot()) cancel(alarm.id)
    }

    fun canScheduleExactAlarms(): Boolean = gateway.canScheduleExact()
    fun nowMillis(): Long = clock.millis()

    private fun scheduleFire(alarmId: String, fireAtEpoch: Long) = scheduleFire(firePendingIntent(alarmId), fireAtEpoch)

    private fun scheduleFire(
        operation: PendingIntent,
        triggerAt: Long,
        type: Int = AlarmManager.RTC_WAKEUP,
        monoTriggerAt: Long? = null,
    ) {
        gateway.schedule(
            type = type,
            triggerAt = monoTriggerAt ?: triggerAt,
            windowMs = WINDOW_LENGTH_MS,
            operation = operation,
            exact = gateway.canScheduleExact(),
        )
    }

    private fun firePendingIntent(alarmId: String): PendingIntent =
        PendingIntent.getForegroundService(
            context,
            alarmId.hashCode(),
            fireIntent(alarmId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun fireIntent(alarmId: String): Intent = Intent(context, ClockService::class.java)
        .setAction(ACTION_FIRE_ALARM)
        // PendingIntent identity ignores extras, but includes this encoded URI.
        .setData(Uri.Builder().scheme("clock").authority("alarm").appendPath(alarmId).build())
        .putExtra(EXTRA_ALARM_ID, alarmId)

    private fun cancelLegacy(alarmId: String) {
        val legacy = Intent(context, ClockService::class.java)
            .setAction(ACTION_FIRE_ALARM)
            .putExtra(EXTRA_ALARM_ID, alarmId)
        gateway.cancel(
            PendingIntent.getForegroundService(
                context,
                alarmId.hashCode(),
                legacy,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
    }

    private fun timerPendingIntent(): PendingIntent = PendingIntent.getForegroundService(
        context,
        TIMER_REQUEST_CODE,
        Intent(context, ClockService::class.java).setAction(ACTION_FIRE_TIMER),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun AlarmEntity.repeatValue(): Repeat = Repeat.entries.firstOrNull { it.name == repeat } ?: Repeat.ONCE

    companion object {
        const val ACTION_FIRE_ALARM = "com.crowleysimon.clock.action.FIRE_ALARM"
        const val EXTRA_ALARM_ID = "com.crowleysimon.clock.extra.ALARM_ID"
        const val ACTION_FIRE_TIMER = "com.crowleysimon.clock.action.FIRE_TIMER"
        const val WINDOW_LENGTH_MS = 10 * 60_000L
        private const val TIMER_REQUEST_CODE = 0x74696d65
    }
}
