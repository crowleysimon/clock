package com.crowleysimon.clock

import android.app.Application
import android.content.pm.ApplicationInfo
import com.crowleysimon.clock.service.ClockStateMachine
import dagger.hilt.android.HiltAndroidApp
import io.sentry.android.core.SentryAndroid
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@HiltAndroidApp
class ClockApplication : Application() {
    @Inject lateinit var machine: ClockStateMachine
    @Inject lateinit var scope: CoroutineScope

    override fun onCreate() {
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) {
            SentryAndroid.init(this) { options ->
                options.tracesSampleRate = 1.0
                options.isEnableAutoSessionTracking = false
            }
        }
        super.onCreate()
        // Reconcile only after timers, alarms and ringing snapshots have loaded.
        // Per-alarm apply repairs missing/stale fires without a cancel-all window.
        scope.launch { machine.reconcileAfterRestore() }
    }
}
