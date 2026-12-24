package com.crowleysimon.clock.service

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
            reconciler?.markDirty(alarm.id)
            repo.save(alarm)
            reconcileAlarms()
        }
    }

    fun setAlarmEnabled(alarmId: String, enabled: Boolean) {
        val repo = alarmRepository ?: return
        scope.launch {
            reconciler?.markDirty(alarmId)
            repo.setEnabled(alarmId, enabled)
            reconcileAlarms()
        }
    }

    fun deleteAlarm(alarmId: String) {
        val repo = alarmRepository ?: return
        _snoozeUntil.remove(alarmId)
        _clearedSnoozeIds.add(alarmId)
        scope.launch {
            reconciler?.markDirty(alarmId)
            persistSnoozes()
            if (reconciler == null) scheduler?.cancel(alarmId)
            repo.delete(alarmId)
            reconcileAlarms()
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
            ringer.stop()
            advanceRinging()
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
        ringer.stop()
        if (ringing.isAlarm) {
            _snoozeUntil.remove(ringing.id)
            _clearedSnoozeIds.add(ringing.id)
        } else {
            _timers.update { current -> current.filterNot { it.id == ringing.id } }
            persistTimers()
            scheduleTimerAlarm()
        }
        scope.launch {
            if (ringing.isAlarm) {
                persistSnoozes()
                reconcileAlarms()
            } else {
                // Expired peers were coalesced into this one ring. Dismiss them
                // with it rather than waiting forever for a replaced AlarmManager fire.
                val expired = _timers.value.filter { TimerRules.isRinging(it, timerNow(it)) }.map { it.id }.toSet()
                _timers.update { current -> current.filterNot { it.id in expired } }
                persistTimers()
                scheduleTimerAlarm()
            }
            advanceRinging()
        }
        recomputeRunning()
        publishStatus()
        triggerTick()
    }

    fun snoozeRinging() {
        val ringing = _ringing.value ?: return
        if (!ringing.isAlarm) return
        ringer.stop()
        scope.launch {
            restored.await()
            ensureSnoozesLoaded()
            val fireAt = AlarmRules.snooze(0L, _snoozeMinutes.value, ZonedDateTime.now(clock))
            _snoozeUntil[ringing.id] = fireAt
            _clearedSnoozeIds.remove(ringing.id)
            persistSnoozes()
            reconciler?.markDirty(ringing.id)
            if (reconciler == null) scheduler?.scheduleSnooze(ringing.id, fireAt)
            reconcileAlarms()
            publishStatus()
            advanceRinging()
        }
        triggerTick()
    }

    /** Persistence precedes sound for both the initial ring and every promotion. */
    fun ring(alarmId: String) {
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            ringMutex.lock()
            try {
                restored.await()
                ensureSnoozesLoaded()
                val alarm = alarmRepository?.findById(alarmId)
                if (alarmRepository != null && alarm == null) return@launch
                val wasSnoozed = _snoozeUntil.containsKey(alarmId)
                if (wasSnoozed) {
                    _snoozeUntil.remove(alarmId)
                    _clearedSnoozeIds.add(alarmId)
                    persistSnoozes()
                }
                if (recovery.active?.id == alarmId || recovery.pending.any { it.id == alarmId }) return@launch
                val fire = AlarmFire(
                    id = alarmId,
                    firedAtEpochMs = clock.millis(),
                    autoStopAtEpochMs = null, // Current product intentionally rings until dismissal.
                    isOneShot = alarm?.repeat == Repeat.ONCE.name,
                    wasEnabled = alarm?.enabled ?: false,
                    wasSnoozed = wasSnoozed,
                )
                val next = if (recovery.active == null) recovery.copy(active = fire)
                else recovery.copy(pending = recovery.pending + fire)
                timerStore?.saveRinging(next)
                recovery = next
                if (_ringing.value == null) activate(fire)
                publishStatus()
            } finally {
                ringMutex.unlock()
            }
        }
    }

    private fun restoreRinging(saved: RingingRecovery) {
        val active = saved.active?.takeIf { it.autoStopAtEpochMs?.let { end -> end > clock.millis() } != false }
        recovery = RingingRecovery(active, saved.pending)
        if (_ringing.value == null) active?.let { activate(it) }
        scope.launch { timerStore?.saveRinging(recovery) }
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
        val repo = alarmRepository ?: return
        if (scheduler == null && reconciler == null) return
        scope.launch {
            val incomplete = listOfNotNull(recovery.active).filterNot { it.transitionComplete }
            for (fire in incomplete) {
                if (fire.wasEnabled && fire.isOneShot) {
                    reconciler?.markDirty(fire.id)
                    if (repo.findById(fire.id)?.enabled == true) repo.setEnabled(fire.id, false)
                }
            }
            if (incomplete.isNotEmpty()) reconcileAlarms()
            for (fire in incomplete) {
                val update: (AlarmFire) -> AlarmFire = {
                    if (it.id == fire.id && it.firedAtEpochMs == fire.firedAtEpochMs) it.copy(transitionComplete = true) else it
                }
                recovery = recovery.copy(
                    active = recovery.active?.let { current ->
                        update(current)
                    },
                )
                timerStore?.saveRinging(recovery)
            }
        }
    }

    private fun advanceRinging() {
        val current = _ringing.value
        val next = recovery.active
            ?.takeUnless { current?.isAlarm == true && it.id == current.id }
            ?: recovery.pending.firstOrNull()
        recovery = recovery.copy(
            active = next,
            pending = if (next != null && recovery.active?.id == next.id) {
                recovery.pending
            } else {
                recovery.pending.drop(1)
            },
        )
        scope.launch {
            timerStore?.saveRinging(recovery)
            if (next != null) activate(next)
            else {
                _ringing.value = null
                recomputeRunning()
            }
        }
    }

    private fun tick() {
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
        scheduler.scheduleTimer(_timers.value.filterNot { TimerRules.isRinging(it, timerNow(it)) }.minByOrNull { timer ->
            if (timer.endsAtElapsed != null) timer.endsAtElapsed else timer.endsAt
        })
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
