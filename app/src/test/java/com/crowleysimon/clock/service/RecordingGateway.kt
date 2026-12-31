package com.crowleysimon.clock.service

import android.app.PendingIntent

/** Framework-free scheduler fake: schedule/cancel failures explicitly targeted by tests. */
internal class RecordingGateway : AlarmGateway {
    data class Scheduled(val type: Int, val triggerAt: Long, val exact: Boolean, val operation: PendingIntent)

    val scheduled = mutableListOf<Scheduled>()
    val cancelled = mutableListOf<PendingIntent>()
    var exact = true
    var failScheduleContaining: String? = null
    var failAtScheduleCall: Int? = null
    var failCancellation = false
    var cancelAtScheduleCall: Int? = null
    private var scheduleCalls = 0

    override fun cancel(operation: PendingIntent) {
        if (failCancellation) throw IllegalStateException("cancel failed")
        cancelled += operation
    }

    override fun canScheduleExact(): Boolean = exact

    override fun schedule(type: Int, triggerAt: Long, windowMs: Long, operation: PendingIntent, exact: Boolean) {
        scheduleCalls++
        if (cancelAtScheduleCall == scheduleCalls) throw kotlinx.coroutines.CancellationException("injected interruption")
        if (failScheduleContaining != null || failAtScheduleCall == scheduleCalls) {
            throw IllegalStateException("injected schedule failure")
        }
        scheduled += Scheduled(type, triggerAt, exact, operation)
    }
}
