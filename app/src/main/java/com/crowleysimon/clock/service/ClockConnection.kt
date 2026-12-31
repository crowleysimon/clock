package com.crowleysimon.clock.service

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.ThemeMode
import com.crowleysimon.clock.stopwatch.StopwatchRules
import com.crowleysimon.clock.stopwatch.StopwatchState
import com.crowleysimon.clock.timer.DurationClock
import com.crowleysimon.clock.timer.TimerRules
import com.crowleysimon.clock.timer.TimerState
import kotlinx.coroutines.flow.StateFlow

/**
 * The UI's facade over the clock state machine (the family's coordinator
 * pattern): exposes the observable flows plus the actions, and keeps the
 * foreground service alive so countdown notifications run with the app closed.
 */
class ClockConnection(
    private val context: Context,
    private val machine: ClockStateMachine,
    private val launchService: (Context) -> Unit = { serviceContext ->
        serviceContext.startForegroundService(Intent(serviceContext, ClockService::class.java))
    },
    private val launchActivity: (Intent) -> Unit = { intent -> context.startActivity(intent) },
    private val durations: DurationClock = machine.durations,
) {
    val timers: StateFlow<List<TimerState>> = machine.timers
    val stopwatch: StateFlow<StopwatchState> = machine.stopwatch
    val ringing: StateFlow<RingingState?> = machine.ringing

    // -- alarms (delegated to the same machine singleton) --

    val alarms: StateFlow<List<AlarmEntity>> = machine.alarms
    val snoozeMinutes: StateFlow<Long> = machine.snoozeMinutes
    val hintBarStyle: StateFlow<HintBarStyle> = machine.hintBarStyle
    val themeMode: StateFlow<ThemeMode> = machine.themeMode
    val hasAppearanceOverride: StateFlow<Boolean> = machine.hasAppearanceOverride
    val scheduleHealth: StateFlow<ScheduleHealth> = machine.scheduleHealth

    /** Correct time domain for TimerRules/StopwatchRules on this device. */
    fun durationNowMs(): Long = durations.elapsedMillis()

    fun remainingMs(timer: TimerState, elapsedNowMs: Long): Long = TimerRules.remaining(
        timer,
        if (timer.endsAtElapsed == null) durations.wallMillis() else elapsedNowMs,
    )

    fun stopwatchElapsedMs(stopwatch: StopwatchState, elapsedNowMs: Long): Long = StopwatchRules.elapsed(
        stopwatch,
        if (stopwatch.startedAtElapsed == null) durations.wallMillis() else elapsedNowMs,
    )

    fun newAlarm(): AlarmEntity = machine.newAlarm()

    fun saveAlarm(alarm: AlarmEntity) = machine.saveAlarm(alarm)

    fun setAlarmEnabled(alarmId: String, enabled: Boolean) = machine.setAlarmEnabled(alarmId, enabled)

    fun deleteAlarm(alarmId: String) = machine.deleteAlarm(alarmId)

    fun setSnoozeMinutes(minutes: Long) = machine.setSnoozeMinutes(minutes)

    fun setHintBarStyle(style: HintBarStyle) = machine.setHintBarStyle(style)

    fun setThemeMode(mode: ThemeMode) = machine.setThemeMode(mode)

    fun clearAppearanceOverrides() = machine.clearAppearanceOverrides()

    fun canScheduleExactAlarms(): Boolean = machine.canScheduleExactAlarms()
    fun retryScheduling() = machine.retryScheduling()

    /** The exact-alarm grant row's OK: jumps to the system grant screen, with safe fallback. */
    fun requestExactAlarmsGrant() {
        val grantPage = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolved = grantPage.resolveActivity(context.packageManager) != null
        if (resolved && launchActivityOrNull(grantPage)) {
            return
        }
        launchActivityOrNull(notificationSettingsIntent())
    }

    /** Whether the app may post notifications (the row's live value). */
    fun notificationsGranted(): Boolean =
        context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    /** The notifications row's OK: jumps to the app's system notification settings. */
    fun requestNotificationsGrant() {
        launchActivity(notificationSettingsIntent())
    }

    /** Whether alarm full-screen intents are allowed (the row's live value). */
    fun canUseFullScreenIntent(): Boolean =
        context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    /** The full-screen row's OK: the system's full-screen-intent page (minSdk 34). */
    fun requestFullScreenIntentGrant() {
        val grantPage = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Some GSIs ship no handler for the API 34 page. Resolve it first, and
        // fall back to the app's notification settings, so pressing OK cannot
        // let ActivityNotFoundException kill the app. A resolved page can also
        // lose its handler before the start, so that start is guarded too.
        val resolved = grantPage.resolveActivity(context.packageManager) != null
        if (resolved && launchActivityOrNull(grantPage)) {
            return
        }
        launchActivityOrNull(notificationSettingsIntent())
    }

    private fun notificationSettingsIntent(): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Starts [intent], reporting false when no activity can handle it. */
    private fun launchActivityOrNull(intent: Intent): Boolean =
        try {
            launchActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }

    fun startTimer(durationMs: Long): String {
        launchService(context)
        return machine.startTimer(durationMs)
    }

    fun cancelTimer(id: String) = machine.cancelTimer(id)

    /** Start/resume raise the service so the elapsed notification keeps running app-closed. */
    fun stopwatchStart() {
        launchService(context)
        machine.stopwatchStart()
    }

    fun stopwatchResume() {
        launchService(context)
        machine.stopwatchResume()
    }

    fun stopwatchPause() = machine.stopwatchPause()

    fun stopwatchLap() = machine.stopwatchLap()

    fun stopwatchReset() = machine.stopwatchReset()

    fun dismissRinging() = machine.dismissRinging()
}
