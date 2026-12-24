package com.crowleysimon.clock.service

import com.crowleysimon.clock.data.AlarmEntity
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
    private var observedAlarms: Map<String, AlarmEntity>? = null

    init {
        scope.launch { refresh() }
    }

    suspend fun markDirty(alarmId: String): Long {
        return store.markDirty(alarmId).also {
            _health.value = _health.value.copy(pending = true)
        }
    }

    /**
     * Complete a committed mutation while holding the same lock as Room's collector.
     * A genuine no-op acknowledges its own revision without an OS write. A real
     * change updates the observation baseline and asks the caller to reconcile;
     * the matching Room emission then has no work to repeat.
     */
    suspend fun completeMutation(alarmId: String, revision: Long): Boolean = reconciliation.withLock {
        val current = repository.findById(alarmId)
        if (observedAlarms?.get(alarmId) != current) {
            val baseline = observedAlarms ?: repository.snapshot().associateBy { it.id }
            observedAlarms = if (current == null) baseline - alarmId else baseline + (alarmId to current)
            return@withLock true
        }
        store.completed(alarmId, revision)
        _health.value = ScheduleHealth(pending = store.pending().isNotEmpty())
        false
    }

    fun retry(scope: CoroutineScope, snoozes: suspend () -> Map<String, Long>) {
        scope.launch { reconcileAll(snoozes()) }
    }

    /**
     * Room is an input to durable desired state, not merely UI state. The first
     * snapshot seeds a baseline while ordinary restore reconciliation owns the
     * initial pass. Subsequent writes mark only changed IDs; an unchanged
     * snapshot never causes another OS schedule write.
     */
    suspend fun observeAlarms(
        alarms: List<AlarmEntity>,
        snoozeUntil: Map<String, Long>,
    ): Unit = reconciliation.withLock {
        val desired = alarms.associateBy { it.id }
        val previous = observedAlarms
        if (previous == desired) return@withLock
        observedAlarms = desired
        if (previous == null) return@withLock
        val changed = (previous.keys + desired.keys).filter { previous[it] != desired[it] }.toSet()
        for (id in changed) store.markDirty(id)
        reconcileLocked(snoozeUntil, ids = changed)
    }

    suspend fun reconcileAll(
        snoozeUntil: Map<String, Long> = emptyMap(),
        zone: ZoneId? = null,
    ): Unit = reconciliation.withLock {
        reconcileLocked(snoozeUntil, zone)
    }

    private suspend fun reconcileLocked(
        snoozeUntil: Map<String, Long>,
        zone: ZoneId? = null,
        ids: Set<String>? = null,
    ) {
        var failed = false
        try {
            val alarms = repository.snapshot().associateBy { it.id }
            val pending = store.pending()
            for (id in (ids ?: alarms.keys) + pending.keys) {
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
