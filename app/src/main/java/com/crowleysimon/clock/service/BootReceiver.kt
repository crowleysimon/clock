package com.crowleysimon.clock.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.crowleysimon.clock.timer.TimerStore
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Re-schedules every enabled alarm and the earliest running timer after a
 * reboot (pending intents do not survive one). Persisted snoozes are passed
 * to the wholesale re-arm so a snoozed fire is not cancelled and lost. The
 * injected application scope runs the coroutine, while [goAsync] keeps the
 * process alive until it completes on a cold boot; the pending result is
 * finished afterwards.
 */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {
    @Inject lateinit var scheduler: AlarmScheduler

    @Inject lateinit var timerStore: TimerStore

    @Inject lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        scope.launch {
            try {
                scheduler.scheduleAll(timerStore.loadSnoozes())
                scheduler.scheduleTimer(timerStore.load().minByOrNull { it.endsAt })
            } finally {
                pendingResult.finish()
            }
        }
    }
}
