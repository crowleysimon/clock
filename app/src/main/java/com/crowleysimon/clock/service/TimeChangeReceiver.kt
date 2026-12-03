package com.crowleysimon.clock.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Re-schedules every enabled alarm after the wall clock or time zone moves.
 * AlarmManager holds the absolute instant resolved from the local wall-clock
 * time when the alarm was armed, so either change leaves the pending fires at
 * the old instant until the next mutation re-arms them. The zone is read from
 * the platform here because the injected [java.time.Clock] captures the zone
 * it was created with and would keep resolving against the old one.
 *
 * The re-arm goes through [ClockStateMachine] rather than the scheduler
 * directly: a wholesale re-arm cancels every pending intent first, so only
 * the machine's snooze snapshot keeps a snoozed fire alive.
 */
@AndroidEntryPoint
class TimeChangeReceiver : BroadcastReceiver() {
    @Inject lateinit var machine: ClockStateMachine

    @Inject lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_TIME_CHANGED &&
            intent.action != Intent.ACTION_TIMEZONE_CHANGED
        ) {
            return
        }
        val pendingResult = goAsync()
        scope.launch {
            try {
                machine.rearmForTimeChange(zone = ZoneId.systemDefault())
            } finally {
                pendingResult.finish()
            }
        }
    }
}
