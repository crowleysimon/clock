package com.crowleysimon.clock.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import com.crowleysimon.clock.R
import com.crowleysimon.clock.timer.DurationEntry
import com.crowleysimon.clock.ui.screens.ringing.RingingActivity

/** Channels and builders; every string is a resource, counts use plurals. */
object Notifications {
    const val CHANNEL_RUNNING = "running"
    const val CHANNEL_ALARM = "alarm"
    const val ID_RUNNING = 1001
    const val ID_RINGING = 1002

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_RUNNING) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_RUNNING,
                    context.getString(R.string.channel_running_name),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        if (manager.getNotificationChannel(CHANNEL_ALARM) == null) {
            // The ringer plays the alarm itself; a sounding channel would double it.
            // A channel's sound cannot be changed once created, so an install that
            // predates this config keeps the default sound until it is reinstalled
            // (and deleting a channel is forbidden while a foreground service runs,
            // so there is no safe in-app migration).
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ALARM,
                    context.getString(R.string.channel_alarm_name),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    setSound(null, null)
                    enableVibration(false)
                },
            )
        }
    }

    /**
     * Low-importance live countdown; silent (updates 1 Hz while a timer or
     * the stopwatch runs). First line = time remaining/elapsed, seconds only
     * (centisecond precision lives in the UI).
     */
    fun running(context: Context, info: RunningInfo): Notification {
        ensureChannels(context)
        val firstLine = info.timerRemainingMs
            ?.let(DurationEntry::display)
            ?: info.stopwatchElapsedMs?.let(DurationEntry::display)
        val countLine = when {
            info.timerCount > 0 && info.stopwatchElapsedMs != null ->
                context.resources.getQuantityString(
                    R.plurals.notification_timers_and_stopwatch_running,
                    info.timerCount,
                    info.timerCount,
                )
            info.timerCount > 0 ->
                context.resources.getQuantityString(
                    R.plurals.notification_timers_running,
                    info.timerCount,
                    info.timerCount,
                )
            else -> context.getString(R.string.notification_stopwatch_running)
        }
        return NotificationCompat.Builder(context, CHANNEL_RUNNING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(firstLine)
            .setContentText(countLine)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    /** High-importance, silent (the ringer plays the alarm sound itself), with a
     *  content and full-screen intent to the ringing activity; both kinds get a
     *  Dismiss button, and alarms also get Snooze (both start the service, §6). */
    fun ringing(context: Context, state: RingingState): Notification {
        ensureChannels(context)
        val fullscreen = PendingIntent.getActivity(
            context,
            0,
            Intent(context, RingingActivity::class.java)
                .setAction(ACTION_SHOW_RINGING),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_ALARM)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(context.getString(R.string.ringing_timer_title))
            .setContentText(
                if (state.isAlarm) {
                    context.getString(R.string.ringing_alarm_text)
                } else {
                    context.getString(R.string.ringing_timer_text)
                },
            )
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setContentIntent(fullscreen)
            .setFullScreenIntent(fullscreen, true)
        if (state.isAlarm) {
            builder.addAction(
                0,
                context.getString(R.string.ringing_action_snooze),
                action(context, ACTION_SNOOZE),
            )
        }
        builder.addAction(
            0,
            context.getString(R.string.ringing_action_dismiss),
            action(context, ACTION_DISMISS),
        )
        // Deliberately NOT `setSilent(true)`: NotificationCompat implements it as
        // GROUP_ALERT_SUMMARY after any builder call, and Android's
        // InterruptionStateProvider then refuses the full-screen intent
        // (NO_FSI_SUPPRESSIVE_GROUP_ALERT_BEHAVIOR, measured on the Qin F22Pro).
        // The alarm channel itself carries no sound — the ringer plays it — so
        // the notification can alert and still be silent.
        return builder.build()
    }

    /** Snooze/Dismiss buttons and the ringing activity all route through intents. */
    const val ACTION_SHOW_RINGING = "com.crowleysimon.clock.action.SHOW_RINGING"
    const val ACTION_SNOOZE = "com.crowleysimon.clock.action.SNOOZE"
    const val ACTION_DISMISS = "com.crowleysimon.clock.action.DISMISS"

    private fun action(context: Context, action: String): PendingIntent =
        PendingIntent.getService(
            context,
            action.hashCode(),
            Intent(context, ClockService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** The manifest-declared foreground service type for this app. */
    const val FOREGROUND_TYPE = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
}
