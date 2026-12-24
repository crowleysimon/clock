package com.crowleysimon.clock.service

import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.di.MachineScope
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ScheduleHealth(
    val pending: Boolean = false,
    val failed: Boolean = false,
)

/**
 * Applies durable desired alarm state individually, never cancel-all on startup.
 * Each outstanding alarm has a durable revision; retry does not acknowledge a
 * newer edit. Reconciliation is serialized so old retries cannot overwrite new work.
 */
@Singleton
class ScheduleReconciler @Inject constructor(
    private val scheduler: AlarmScheduler,
    private val repository: AlarmRepository,
    private val store: ScheduleStore,
    @MachineScope scope: CoroutineScope,
) {
    private val _health = MutableStateFlow(ScheduleHealth())
    val health: StateFlow<ScheduleHealth> = _health.asStateFlow()
    private val reconciliation = Mutex()

    init {
        scope.launch { refresh() }
    }

    suspend fun markDirty(alarmId: String) {
        store.markDirty(alarmId)
        _health.value = _health.value.copy(pending = true)
    }

    fun retry(scope: CoroutineScope, snoozes: suspend () -> Map<String, Long>) {
        scope.launch { reconcileAll(snoozes()) }
    }

    suspend fun reconcileAll(
        snoozeUntil: Map<String, Long> = emptyMap(),
        zone: ZoneId? = null,
    ) = reconciliation.withLock {
        var failed = false
        try {
            val alarms = repository.snapshot().associateBy { it.id }
            val pending = store.pending()
            for (id in alarms.keys + pending.keys) {
                currentCoroutineContext().ensureActive()
                try {
                    val snoozedAt = snoozeUntil[id]?.takeIf { it > scheduler.nowMillis() }
                    scheduler.apply(id, alarms[id], snoozedAt, zone)
                    pending[id]?.let { revision -> store.completed(id, revision) }
                } catch (cancelled: CancellationException) {
                    if (id in pending) store.markDirty(id)
                    // Remaining IDs are already durable and must stay for retry.
                    throw cancelled
                } catch (_: Exception) {
                    if (id in pending) store.markDirty(id)
                    failed = true
                }
            }
            _health.value = ScheduleHealth(pending = store.pending().isNotEmpty(), failed = failed)
        } catch (cancelled: CancellationException) {
            _health.value = ScheduleHealth(pending = true, failed = true)
            throw cancelled
        } catch (_: Exception) {
            _health.value = ScheduleHealth(pending = true, failed = true)
        }
    }

    private suspend fun refresh() {
        _health.value = ScheduleHealth(pending = store.pending().isNotEmpty())
    }
}
