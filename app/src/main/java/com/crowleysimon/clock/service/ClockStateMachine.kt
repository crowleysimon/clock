package com.crowleysimon.clock.service

import android.util.Log
import com.crowleysimon.clock.alarm.AlarmRules
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.SettingsStore
import com.crowleysimon.clock.settings.ThemeMode
import com.crowleysimon.clock.status.ClockStatusFormatter
import com.crowleysimon.clock.status.ClockStatusStore
import com.crowleysimon.clock.stopwatch.StopwatchRules
import com.crowleysimon.clock.stopwatch.StopwatchState
import com.crowleysimon.clock.timer.DurationClock
import com.crowleysimon.clock.timer.DurationEntry
import com.crowleysimon.clock.timer.TimerRules
import com.crowleysimon.clock.timer.TimerState
import com.crowleysimon.clock.timer.TimerStore
import java.time.Clock
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

data class RunningInfo(
    val timerRemainingMs: Long? = null,
    val timerCount: Int = 0,
    val stopwatchElapsedMs: Long? = null,
)

/** The single owner of calendar alarms, elapsed timers, stopwatch and recovery. */
class ClockStateMachine(
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val ringer: Ringer,
    private val tickIntervalMs: Long = 1_000,
    private val alarmRepository: AlarmRepository? = null,
    private val scheduler: AlarmScheduler? = null,
    private val settings: SettingsStore? = null,
    private val timerStore: TimerStore? = null,
    private val statusStore: ClockStatusStore? = null,
    internal val durations: DurationClock = DurationClock.forTestClock(clock),
    private val reconciler: ScheduleReconciler? = null,
) {
    private val _timers = MutableStateFlow<List<TimerState>>(emptyList())
    val timers: StateFlow<List<TimerState>> = _timers
    private val _stopwatch = MutableStateFlow(StopwatchState())
    val stopwatch: StateFlow<StopwatchState> = _stopwatch
    private val _ringing = MutableStateFlow<RingingState?>(null)
    val ringing: StateFlow<RingingState?> = _ringing
    private val _alarms = MutableStateFlow<List<AlarmEntity>>(emptyList())
    val alarms: StateFlow<List<AlarmEntity>> = _alarms

    private val _snoozeMinutes = MutableStateFlow(SettingsStore.DEFAULT_SNOOZE_MINUTES)
    val snoozeMinutes: StateFlow<Long> = _snoozeMinutes
    private val _hintBarStyle = MutableStateFlow(HintBarStyle.DEFAULT)
    val hintBarStyle: StateFlow<HintBarStyle> = _hintBarStyle
    private val _themeMode = MutableStateFlow(ThemeMode.SYSTEM)
    val themeMode: StateFlow<ThemeMode> = _themeMode
    private val _hasAppearanceOverride = MutableStateFlow(false)
    val hasAppearanceOverride: StateFlow<Boolean> = _hasAppearanceOverride
    val scheduleHealth: StateFlow<ScheduleHealth> = reconciler?.health ?: MutableStateFlow(ScheduleHealth())

    private val _snoozeUntil = mutableMapOf<String, Long>()
    private val _clearedSnoozeIds = mutableSetOf<String>()
    private var snoozesRestored = false
    private var recovery = RingingRecovery()
    private val _running = MutableStateFlow<RunningInfo?>(null)
    val running: StateFlow<RunningInfo?> = _running
    private val tickTrigger = Channel<Unit>(Channel.CONFLATED)

    private fun triggerTick() {
        tickTrigger.trySend(Unit)
    }
    private var timersRestored = timerStore == null
    private var stopwatchRestored = timerStore == null
    private var stopwatchMutatedBeforeRestore = false
    private val restored = CompletableDeferred<Unit>()
    private val ringMutex = kotlinx.coroutines.sync.Mutex()
    private val alarmsReady = CompletableDeferred<Unit>().apply {
        if (alarmRepository == null) complete(Unit)
    }

    init {
        if (timerStore == null) restored.complete(Unit)
        scope.launch {
            while (isActive) {
                tick()
                val idle = _timers.value.isEmpty() && !_stopwatch.value.running && _ringing.value == null
                withTimeoutOrNull(if (idle) 5_000L else tickIntervalMs) { tickTrigger.receive() }
            }
        }
        alarmRepository?.let { repo ->
            scope.launch {
                repo.observeAll().collect { rows ->
                    _alarms.value = rows
                    if (!alarmsReady.isCompleted) alarmsReady.complete(Unit)
                    reconciler?.observeAlarms(rows, _snoozeUntilSnapshot())
                    publishStatus()
                }
            }
        }
        settings?.let { store ->
            scope.launch { store.snoozeMinutes.collect { _snoozeMinutes.value = it } }
            scope.launch { store.hintBarStyle.collect { _hintBarStyle.value = it } }
            scope.launch { store.themeMode.collect { _themeMode.value = it } }
            scope.launch {
                combine(store.themeModeOverride, store.hintBarStyleOverride) { theme, hint ->
                    theme != null || hint != null
                }.collect { _hasAppearanceOverride.value = it }
            }
        }
        timerStore?.let { store ->
            scope.launch {
                val loaded = store.load().map { TimerRules.restored(it, durations) }
                _timers.update { current -> (loaded + current).distinctBy { it.id } }
                val loadedStopwatch = store.loadStopwatch()?.let { StopwatchRules.restored(it, durations) }
                if (loadedStopwatch != null && !stopwatchMutatedBeforeRestore) _stopwatch.value = loadedStopwatch
                stopwatchRestored = true
                timersRestored = true
                if (stopwatchMutatedBeforeRestore) persistStopwatch() else persistStopwatchIfRunning()
                ensureSnoozesLoaded()
                persistSnoozes() // Prunes expired snoozes; never revive or schedule them.
                persistTimers()
                // Room's snapshot is required for labels and original alarm flags
                // before a recovered alarm is exposed or makes a transition.
                alarmsReady.await()
                restoreRinging(store.loadRinging())
                restored.complete(Unit)
                recomputeRunning()
                triggerTick()
                scheduleTimerAlarm()
                reconcileAlarms()
                publishStatus()
            }
        }
    }

    fun newAlarm(): AlarmEntity = AlarmEntity(
        id = UUID.randomUUID().toString(),
        hour = AlarmRules.DEFAULT_HOUR,
        minute = AlarmRules.DEFAULT_MINUTE,
        repeat = Repeat.ONCE.name,
        enabled = true,
        createdAt = 0L,
        updatedAt = 0L,
    )

    /** Durable dirty ID is the write-ahead request; Room alone is not success. */
    fun saveAlarm(alarm: AlarmEntity) {
        val repo = alarmRepository ?: return
        scope.launch {
            val revision = reconciler?.markDirty(alarm.id)
            repo.save(alarm)
            if (revision == null || reconciler.completeMutation(alarm.id, revision)) reconcileAlarms()
        }
    }

    fun setAlarmEnabled(alarmId: String, enabled: Boolean) {
        val repo = alarmRepository ?: return
        scope.launch {
            val revision = reconciler?.markDirty(alarmId)
            repo.setEnabled(alarmId, enabled)
            if (revision == null || reconciler.completeMutation(alarmId, revision)) reconcileAlarms()
        }
    }

    fun deleteAlarm(alarmId: String) {
        val repo = alarmRepository ?: return
        _snoozeUntil.remove(alarmId)
        _clearedSnoozeIds.add(alarmId)
        scope.launch {
            val revision = reconciler?.markDirty(alarmId)
            persistSnoozes()
            if (reconciler == null) scheduler?.cancel(alarmId)
            repo.delete(alarmId)
            if (revision == null || reconciler.completeMutation(alarmId, revision)) reconcileAlarms()
        }
    }

    suspend fun rearmForTimeChange(zone: ZoneId) {
        restored.await()
        scope.async {
            restoreDurations() // Same-boot epoch correction cannot change elapsed durations.
            reconcileAlarms(zone)
            rescheduleTimers()
            publishStatus(zone)
        }.await()
    }

    /** Boot and ordinary application startup use the same idempotent recovery. */
    suspend fun reconcileAfterRestore() {
        restored.await()
        scope.async {
            restoreDurations()
            scheduleTimerAlarm()
            tick() // Deliberately ring/close an overdue restored timer.
            reconcileAlarms()
            publishStatus()
        }.await()
    }

    /** START_STICKY has no caller to receive a cancelled child of its service scope. */
    fun recoverAfterServiceRestart() {
        scope.launch { reconcileAfterRestore() }
    }

    fun retryScheduling() = reconciler?.retry(scope) { _snoozeUntilSnapshot() }

    fun setSnoozeMinutes(minutes: Long) = scope.launch { settings?.setSnoozeMinutes(minutes) }
    fun setHintBarStyle(style: HintBarStyle) = scope.launch { settings?.setHintBarStyle(style) }
    fun setThemeMode(mode: ThemeMode) = scope.launch { settings?.setThemeMode(mode) }

    fun clearAppearanceOverrides() = scope.launch { settings?.clearAppearanceOverrides() }
    fun canScheduleExactAlarms(): Boolean = scheduler?.canScheduleExactAlarms() ?: false

    fun startTimer(durationMs: Long): String {
        val id = UUID.randomUUID().toString()
        val timer = TimerRules.started(id, durationMs, durations)
        _timers.update { current -> current + timer }
        recomputeRunning()
        triggerTick()
        persistTimers()
        scheduleTimerAlarm()
        publishStatus()
        return id
    }

    fun timerAlarmFired() {
        triggerTick()
        scheduleTimerAlarm()
    }

    fun cancelTimer(id: String) {
        _timers.update { current -> current.filterNot { it.id == id } }
        if (_ringing.value?.let { !it.isAlarm && it.id == id } == true) {
            advanceAfterTimerRing(id)
        }
        recomputeRunning()
        triggerTick()
        persistTimers()
        scheduleTimerAlarm()
        publishStatus()
    }

    fun stopwatchStart() = runStopwatchIf {
        StopwatchRules.resumed(it, durations)
    }

    fun stopwatchPause() {
        val wasRunning = _stopwatch.value.running
        _stopwatch.update { if (it.running) StopwatchRules.paused(it, stopwatchNow(it)) else it }
        if (wasRunning) persistStopwatch()
        recomputeRunning()
        triggerTick()
    }

    fun stopwatchResume() = stopwatchStart()

    fun stopwatchLap() {
        val wasRunning = _stopwatch.value.running
        _stopwatch.update { if (it.running) StopwatchRules.lapped(it, stopwatchNow(it)) else it }
        if (wasRunning) persistStopwatch()
    }

    fun stopwatchReset() {
        _stopwatch.update { StopwatchRules.reset(it) }
        persistStopwatch()
        recomputeRunning()
        triggerTick()
    }

    private inline fun runStopwatchIf(transform: (StopwatchState) -> StopwatchState) {
        val wasRunning = _stopwatch.value.running
        _stopwatch.update { current -> if (current.running) current else transform(current) }
        if (!wasRunning) persistStopwatch()
        recomputeRunning()
        triggerTick()
    }

    fun dismissRinging() {
        val ringing = _ringing.value ?: return
        if (ringing.isAlarm) {
            scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                withRestoredRingMutex {
                    completeAlarmRinging()
                }
            }
        } else {
            expireTimers(ringing.id)
        }
        triggerTick()
    }

    fun snoozeRinging() {
        if (_ringing.value?.isAlarm != true) return
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            withRestoredRingMutex {
                val fireAt = AlarmRules.snooze(0L, _snoozeMinutes.value, ZonedDateTime.now(clock))
                completeAlarmRinging(snoozeAt = fireAt)
            }
        }
        triggerTick()
    }

    /** Callers use [withRestoredRingMutex], which is also safe for fault injection. */
    internal suspend fun completeAlarmRinging(snoozeAt: Long? = null, expiredOnly: Boolean = false) {
        val visible = _ringing.value?.takeIf { it.isAlarm } ?: return
        val current = recovery.active?.takeIf { it.id == visible.id } ?: return
        fun live(fire: AlarmFire) = fire.autoStopAtEpochMs?.let { it > clock.millis() } ?: true
        if (expiredOnly && live(current)) return
        ensureSnoozesLoaded()
        // Timeout consumes every expired active/pending fire, not just the
        // visible one: a removed one-shot still needs its durable disable.
        val expired = if (expiredOnly) {
            (listOf(current) + recovery.pending).filterNot(::live)
        } else listOf(current)
        // Completing disable/rearm is idempotent. Never leave a one-shot pending
        // merely because its user action raced its initial activation callback.
        finishFireTransitionsLocked(expired)
        val nextSnoozes = _snoozeUntil.toMutableMap().apply {
            if (snoozeAt == null) remove(current.id) else this[current.id] = snoozeAt
        }
        val pending = if (expiredOnly) recovery.pending.filter(::live) else recovery.pending
        val next = recovery.copy(active = pending.firstOrNull(), pending = pending.drop(1))
        // The target snooze record and active/FIFO recovery are ONE edit. Before
        // this edit, recovery intentionally replays the old user-visible ring.
        // After it, a crashed process can only recover the new active fire.
        if (!persistRinging(next, nextSnoozes)) return
        _snoozeUntil.clear()
        _snoozeUntil.putAll(nextSnoozes)
        if (snoozeAt == null) _clearedSnoozeIds.add(current.id) else _clearedSnoozeIds.remove(current.id)
        recovery = next
        reconcileAlarms()
        ringer.stop()
        next.active?.let(::activate) ?: run {
            _ringing.value = null
            recomputeRunning()
        }
        publishStatus()
        triggerTick()
    }

    private fun expireTimers(id: String) {
        _timers.update { current ->
            current.filterNot { it.id == id || TimerRules.isRinging(it, timerNow(it)) }
        }
        advanceAfterTimerRing(id)
        recomputeRunning()
        persistTimers()
        scheduleTimerAlarm()
        publishStatus()
    }

    /** A timer never ends the sound/recovery of a queued alarm before its durable promotion. */
    private fun advanceAfterTimerRing(timerId: String) {
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            withRestoredRingMutex {
                val visible = _ringing.value
                if (visible == null || visible.isAlarm || visible.id != timerId) return@withRestoredRingMutex
                val now = clock.millis()
                fun live(fire: AlarmFire) = fire.autoStopAtEpochMs?.let { it > now } ?: true
                // recovery.active is only the first queued alarm while a timer
                // owns the visible ring; it was never activated as an alarm.
                val queued = listOfNotNull(recovery.active) + recovery.pending
                finishFireTransitionsLocked(queued.filterNot(::live))
                val pending = queued.filter(::live)
                val next = pending.firstOrNull()
                val advanced = RingingRecovery(next, pending.drop(1))
                if (!persistRinging(advanced)) return@withRestoredRingMutex
                ringer.stop()
                recovery = advanced
                if (next != null) activate(next) else {
                    _ringing.value = null
                    recomputeRunning()
                }
            }
        }
    }

    /**
     * Startup restoration itself takes [ringMutex]. Wait before taking it, never
     * across it, so no early timer, timeout or user action can overwrite recovery.
     */
    private suspend inline fun <T> withRestoredRingMutex(block: () -> T): T {
        restored.await()
        return ringMutex.withLock { block() }
    }

    /** Persistence precedes sound for both the initial ring and every promotion. */
    fun ring(alarmId: String, autoStopAtEpochMs: Long? = null) {
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            withRestoredRingMutex {
                ensureSnoozesLoaded()
                if (recovery.active?.id == alarmId || recovery.pending.any { it.id == alarmId }) return@withRestoredRingMutex
                val alarm = alarmRepository?.findById(alarmId)
                if (alarmRepository != null && alarm == null) return@withRestoredRingMutex
                val wasSnoozed = _snoozeUntil.containsKey(alarmId)
                val fire = AlarmFire(
                    id = alarmId,
                    firedAtEpochMs = clock.millis(),
                    // Platform integrations may carry an explicit ring timeout.
                    autoStopAtEpochMs = autoStopAtEpochMs,
                    isOneShot = alarm?.repeat == Repeat.ONCE.name,
                    wasEnabled = alarm?.enabled ?: false,
                    wasSnoozed = wasSnoozed,
                )
                val next = if (recovery.active == null) recovery.copy(active = fire)
                else recovery.copy(pending = recovery.pending + fire)
                val snoozes = _snoozeUntilSnapshot().minus(alarmId)
                // Consuming a snooze and adding its ring is also a single write.
                // On failure the old active, sound and snooze remain recoverable.
                if (!persistRinging(next, snoozes)) return@withRestoredRingMutex
                _snoozeUntil.remove(alarmId)
                if (wasSnoozed) _clearedSnoozeIds.add(alarmId)
                recovery = next
                if (_ringing.value == null) activate(fire)
                publishStatus()
            }
        }
    }

    private suspend fun restoreRinging(saved: RingingRecovery) = ringMutex.withLock {
        val now = clock.millis()
        fun live(fire: AlarmFire) = fire.autoStopAtEpochMs?.let { it > now } ?: true
        val pending = saved.pending.filter(::live)
        val originalActive = saved.active?.takeIf(::live)
        val promoted = originalActive == null && pending.isNotEmpty()
        val active = originalActive ?: pending.firstOrNull()
        val next = RingingRecovery(active, if (promoted) pending.drop(1) else pending)
        finishFireTransitionsLocked((listOfNotNull(saved.active) + saved.pending).filterNot(::live))
        if (!persistRinging(next)) {
            _ringing.value = null
            return@withLock
        }
        recovery = next
        if (_ringing.value == null) active?.let(::activate)
    }

    private fun activate(fire: AlarmFire) {
        val alarm = _alarms.value.firstOrNull { it.id == fire.id }
        ringer.start() // Recovery was persisted by ring()/restoreRinging().
        _ringing.value = RingingState(
            id = fire.id,
            isAlarm = true,
            detail = alarm?.let { AlarmRules.display(it.hour, it.minute) }.orEmpty(),
        )
        triggerTick()
        finishFireTransitions()
    }

    /** Consumed one-shots disable once; repeat/driver reconciliation is idempotent. */
    private fun finishFireTransitions() {
        scope.launch {
            withRestoredRingMutex { finishFireTransitionsLocked(listOfNotNull(recovery.active)) }
        }
    }

    private suspend fun finishFireTransitionsLocked(fires: List<AlarmFire>) {
        val repo = alarmRepository ?: return
        if (scheduler == null && reconciler == null) return
        val incomplete = fires.filterNot { it.transitionComplete }
        if (incomplete.isEmpty()) return
        for (fire in incomplete) {
            if (fire.wasEnabled && fire.isOneShot) {
                reconciler?.markDirty(fire.id)
                if (repo.findById(fire.id)?.enabled == true) repo.setEnabled(fire.id, false)
            }
        }
        reconcileAlarms()
        for (fire in incomplete) {
            fun completed(candidate: AlarmFire) =
                if (candidate.id == fire.id && candidate.firedAtEpochMs == fire.firedAtEpochMs) {
                    candidate.copy(transitionComplete = true)
                } else candidate
            val next = recovery.copy(
                active = recovery.active?.let(::completed),
                pending = recovery.pending.map(::completed),
            )
            if (!persistRinging(next)) return
            recovery = next
        }
    }

    private fun expireTimedOutRinging() {
        val active = recovery.active ?: return
        if (active.autoStopAtEpochMs?.let { it > clock.millis() } != false) return
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            withRestoredRingMutex { completeAlarmRinging(expiredOnly = true) }
        }
    }

    private suspend fun persistRinging(next: RingingRecovery, snoozes: Map<String, Long>? = null): Boolean {
        return try {
            timerStore?.saveRinging(next, snoozes)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // Do not stop/reframe the old ring or claim success after a failed write.
            Log.w("ClockStateMachine", "Cannot persist ringing transition; keeping recoverable state", failure)
            false
        }
    }

    private fun tick() {
        expireTimedOutRinging()
        if (_ringing.value == null) {
            _timers.value.firstOrNull { TimerRules.isRinging(it, timerNow(it)) }?.let { expired ->
                ringer.start()
                _ringing.value = RingingState(
                    id = expired.id, isAlarm = false, detail = DurationEntry.display(expired.durationMs),
                )
                scheduleTimerAlarm()
                publishStatus()
            }
        }
        recomputeRunning()
    }

    private fun timerNow(timer: TimerState): Long =
        if (timer.endsAtElapsed == null) durations.wallMillis() else durations.elapsedMillis()

    private fun stopwatchNow(stopwatch: StopwatchState): Long =
        if (stopwatch.startedAtElapsed == null) durations.wallMillis() else durations.elapsedMillis()

    private suspend fun _snoozeUntilSnapshot(): Map<String, Long> {
        ensureSnoozesLoaded()
        return _snoozeUntil.toMap()
    }

    private suspend fun ensureSnoozesLoaded() {
        if (snoozesRestored) return
        val store = timerStore ?: run { snoozesRestored = true; return }
        val persisted = store.loadSnoozes()
        val now = clock.millis()
        var pruned = false
        for ((id, fireAt) in persisted) {
            if (fireAt <= now) pruned = true
            else if (id !in _clearedSnoozeIds && id !in _snoozeUntil) _snoozeUntil[id] = fireAt
        }
        snoozesRestored = true
        if (pruned || _clearedSnoozeIds.isNotEmpty()) {
            _clearedSnoozeIds.clear()
            store.saveSnoozes(_snoozeUntil.toMap())
        }
    }

    private suspend fun persistSnoozes() {
        val store = timerStore ?: return
        ensureSnoozesLoaded()
        _snoozeUntil.entries.removeIf { it.value <= clock.millis() }
        store.saveSnoozes(_snoozeUntil.toMap())
    }

    private suspend fun reconcileAlarms(zone: ZoneId = clock.zone) {
        val snoozes = _snoozeUntilSnapshot()
        if (reconciler != null) reconciler.reconcileAll(snoozes, zone)
        else scheduler?.scheduleAll(snoozes, zone)
    }

    private fun restoreDurations() {
        _timers.update { timers -> timers.map { TimerRules.restored(it, durations) } }
        _stopwatch.update { StopwatchRules.restored(it, durations) }
        persistTimers()
        persistStopwatchIfRunning()
    }

    private fun persistTimers() {
        val store = timerStore ?: return
        if (!timersRestored) return
        val timers = _timers.value
        scope.launch { store.save(timers) }
    }

    private fun persistStopwatchIfRunning() {
        if (_stopwatch.value.running) persistStopwatch()
    }

    private fun persistStopwatch() {
        val store = timerStore ?: return
        if (!stopwatchRestored) {
            stopwatchMutatedBeforeRestore = true
            return
        }
        val state = _stopwatch.value
        scope.launch { store.saveStopwatch(state) }
    }

    private fun rescheduleTimers() {
        scheduleTimerAlarm()
        triggerTick()
    }

    private fun scheduleTimerAlarm() {
        val scheduler = scheduler ?: return
        scheduler.scheduleTimer(_timers.value.filterNot { timer ->
            TimerRules.isRinging(timer, timerNow(timer))
        }.minByOrNull { timer -> TimerRules.remaining(timer, timerNow(timer)) })
    }

    private fun recomputeRunning() {
        val active = _timers.value.filter { !TimerRules.isRinging(it, timerNow(it)) }
        val stopwatchElapsed = _stopwatch.value.takeIf { it.running }?.let { StopwatchRules.elapsed(it, stopwatchNow(it)) }
        _running.value = if (active.isEmpty() && stopwatchElapsed == null) null
        else RunningInfo(active.firstOrNull()?.let { TimerRules.remaining(it, timerNow(it)) }, active.size, stopwatchElapsed)
    }

    private fun publishStatus(zone: ZoneId = clock.zone) {
        val store = statusStore ?: return
        store.update(
            ClockStatusFormatter.format(
                timers = _timers.value,
                alarms = _alarms.value,
                snoozeUntil = _snoozeUntil.toMap(),
                nowEpochMs = clock.millis(),
                zone = zone,
                nowElapsedMs = durations.elapsedMillis(),
            ),
        )
    }

}
