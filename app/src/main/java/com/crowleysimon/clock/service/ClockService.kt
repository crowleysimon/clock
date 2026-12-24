package com.crowleysimon.clock.service

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground host for the clock's state machine: owns the notification
 * machinery (running countdown 1 Hz, ringing) while the machine itself holds
 * state in flows. Starts foreground only while timers run or something rings
 * and stops itself when both go quiet — scheduled alarms still fire cold via
 * AlarmManager, which starts the service again on demand. Scheduled alarms
 * fire into this service (FIRE_ALARM) — the ringing notification becomes the
 * foreground content while anything rings, which also satisfies the
 * foreground obligation of the alarm's pending intent.
 */
@AndroidEntryPoint
class ClockService : Service() {
    @Inject lateinit var machine: ClockStateMachine

    private var scope: CoroutineScope? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            AlarmScheduler.ACTION_FIRE_ALARM -> {
                val alarmId = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID)
                if (alarmId != null) {
                    machine.ring(alarmId)
                    // Promptly foreground: the alarm's pending intent may have
                    // started this service with the process cold.
                    startForeground(
                        Notifications.ID_RINGING,
                        Notifications.ringing(
                            this,
                            machine.ringing.value ?: RingingState(id = alarmId, isAlarm = true),
                        ),
                        Notifications.FOREGROUND_TYPE,
                    )
                }
            }

            AlarmScheduler.ACTION_FIRE_TIMER -> machine.timerAlarmFired()

            Notifications.ACTION_SNOOZE -> machine.snoozeRinging()

            Notifications.ACTION_DISMISS -> machine.dismissRinging()
        }
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = serviceScope
        scope?.launch { machine.recoverAfterServiceRestart() }
        Notifications.ensureChannels(this)
        serviceScope.launch {
            var sawRunning = false
            machine.running.collect { info ->
                if (machine.ringing.value != null) {
                    // While anything rings the ringing notification owns the
                    // foreground slot; the countdown restores after dismissal.
                    return@collect
                }
                if (info != null) {
                    sawRunning = true
                    startForeground(
                        Notifications.ID_RUNNING,
                        Notifications.running(this@ClockService, info),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                    )
                } else if (sawRunning) {
                    // Only a transition back to empty may stop the service. The
                    // initial empty emission runs inside onCreate, before the
                    // start command that created the service is handled; stopping
                    // there fails Android's foreground-service obligation and the
                    // process is killed (ForegroundServiceDidNotStartInTimeException,
                    // measured on the Qin F22Pro with a cold alarm fire).
                    maybeStop()
                }
            }
        }
        serviceScope.launch {
            var sawRinging = false
            machine.ringing.collect { state ->
                val manager = getSystemService(NotificationManager::class.java)
                if (state != null) {
                    sawRinging = true
                    startForeground(
                        Notifications.ID_RINGING,
                        Notifications.ringing(this@ClockService, state),
                        Notifications.FOREGROUND_TYPE,
                    )
                } else {
                    manager.cancel(Notifications.ID_RINGING)
                    val info = machine.running.value
                    if (info != null) {
                        startForeground(
                            Notifications.ID_RUNNING,
                            Notifications.running(this@ClockService, info),
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                        )
                    } else if (sawRinging) {
                        // As above: the initial empty emission is the service's
                        // own creation, not a state transition to stop on.
                        maybeStop()
                    }
                }
            }
        }
    }

    /**
     * Nothing runs and nothing rings: drop the foreground obligation and let
     * the process shed the service. Scheduled alarms still fire cold via
     * AlarmManager, which starts the service again on demand.
     */
    private fun maybeStop() {
        if (machine.running.value != null || machine.ringing.value != null) return
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope?.cancel()
        scope = null
        super.onDestroy()
    }
}
