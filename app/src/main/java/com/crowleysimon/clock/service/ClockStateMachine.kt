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
import com.crowleysimon.clock.timer.DurationEntry
import com.crowleysimon.clock.timer.TimerRules
import com.crowleysimon.clock.timer.TimerState
import com.crowleysimon.clock.timer.TimerStore
import java.time.Clock
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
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

/**
 * The countdown notification's content: the first line is the first timer's
 * remaining or the stopwatch elapsed (whichever runs); the count/label line
 * explains what is running.
 */
data class RunningInfo(
    val timerRemainingMs: Long? = null,
    val timerCount: Int = 0,
    val stopwatchElapsedMs: Long? = null,
)

/**
 * The clock's state machine, owning timers as timestamps only — no 1 Hz state
 * mutation. A ticker promotes expired timers to ringing (staying listed until
 * dismissed) and derives the foreground-notification signal (timers or the
 * running stopwatch). UI and ClockService observe the same StateFlows;
 * actions come from either side. The alarm store rides along as the third
 * state source: the machine caches the room list, applies the alarm actions
 * (save/toggle/delete re-arm the scheduler), and drives the ringing side
 * effects — one owner, no duplicate logic. Running timers are written to the
 * timer store and rehydrated here, with the earliest end armed in
 * AlarmManager so expiry survives the process.
 */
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
) {
    private val _timers = MutableStateFlow<List<TimerState>>(emptyList())
    val timers: StateFlow<List<TimerState>> = _timers

    private val _stopwatch = MutableStateFlow(StopwatchState())
    val stopwatch: StateFlow<StopwatchState> = _stopwatch

    private val _ringing = MutableStateFlow<RingingState?>(null)
    val ringing: StateFlow<RingingState?> = _ringing

    /** The room alarm list, cached for the UI (ordered by hour, minute). */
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

    /** Pending snoozes (alarmId → fire epoch) armed by [scheduleAll]-side calls. */
    private val _snoozeUntil = mutableMapOf<String, Long>()
    private val _clearedSnoozeIds = mutableSetOf<String>()
    private var snoozesRestored = false

    /** Alarms that fired while the single ringing slot was busy, in fire order. */
    private val _pendingAlarmIds = ArrayDeque<String>()

    private suspend fun _snoozeUntilSnapshot(): Map<String, Long> {
        ensureSnoozesLoaded()
        return _snoozeUntil.toMap()
    }

    private suspend fun ensureSnoozesLoaded() {
        if (snoozesRestored) return
        val store = timerStore ?: run {
            snoozesRestored = true
            return
        }
        val persisted = store.loadSnoozes()
        val now = clock.millis()
        var pruned = false
        for ((id, fireAt) in persisted) {
            if (fireAt <= now) {
                pruned = true
            } else if (id !in _clearedSnoozeIds && id !in _snoozeUntil) {
                _snoozeUntil[id] = fireAt
            }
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
        val now = clock.millis()
        _snoozeUntil.entries.removeIf { it.value <= now }
        store.saveSnoozes(_snoozeUntil.toMap())
    }

    /** Non-null while a timer counts down or the stopwatch runs — start/stop foreground. */
    private val _running = MutableStateFlow<RunningInfo?>(null)
    val running: StateFlow<RunningInfo?> = _running

    private val tickTrigger = Channel<Unit>(Channel.CONFLATED)

    /** False until the init load has merged the persisted timers. */
    private var timersRestored = false

    /** False until the init load has merged the persisted stopwatch. */
    private var stopwatchRestored = false

    /** True if the user mutated the stopwatch before the async restore finished. */
    private var stopwatchMutatedBeforeRestore = false

    private fun triggerTick() {
        tickTrigger.trySend(Unit)
    }

    init {
        // Tick parking: 1 Hz only while something runs/rings; a parked 5 s
        // poll covers the idle case (mutating actions recompute running
        // synchronously, so notification start is event-driven, not ticked).
        scope.launch {
            while (isActive) {
                tick()
                val idle = _timers.value.isEmpty() && !_stopwatch.value.running && _ringing.value == null
                val delayMs = if (idle) 5_000L else tickIntervalMs
                withTimeoutOrNull(delayMs) {
                    tickTrigger.receive()
                }
            }
        }
        alarmRepository?.let { repo ->
            scope.launch {
                repo.observeAll().collect { rows ->
                    _alarms.value = rows
                    publishStatus()
                }
            }
        }
        settings?.let { store ->
            scope.launch {
                store.snoozeMinutes.collect { minutes -> _snoozeMinutes.value = minutes }
            }
            scope.launch {
                store.hintBarStyle.collect { style -> _hintBarStyle.value = style }
            }
            scope.launch {
                store.themeMode.collect { mode -> _themeMode.value = mode }
            }
            scope.launch {
                combine(store.themeModeOverride, store.hintBarStyleOverride) { theme, hint ->
                    theme != null || hint != null
                }.collect { overridden -> _hasAppearanceOverride.value = overridden }
            }
        }
        timerStore?.let { store ->
            scope.launch {
                val restored = store.load()
                _timers.update { current ->
                    // A timer started before the load finished stays listed.
                    (restored + current).distinctBy { it.id }
                }
                val restoredStopwatch = store.loadStopwatch()
                if (restoredStopwatch != null && !stopwatchMutatedBeforeRestore) {
                    _stopwatch.value = restoredStopwatch
                }
                stopwatchRestored = true
                if (stopwatchMutatedBeforeRestore) {
                    persistStopwatch()
                }
                timersRestored = true
                persistTimers()
                recomputeRunning()
                triggerTick()
                scheduleTimerAlarm()
                publishStatus()
            }
        }
    }

    /** A fresh enabled alarm (new uuid — alarms are unique entities, not values). */
    fun newAlarm(): AlarmEntity = AlarmEntity(
        id = UUID.randomUUID().toString(),
        hour = AlarmRules.DEFAULT_HOUR,
        minute = AlarmRules.DEFAULT_MINUTE,
        repeat = Repeat.ONCE.name,
        enabled = true,
        createdAt = 0L,
        updatedAt = 0L,
    )

    /** Saves and re-arms the scheduler (every mutation re-schedules wholesale). */
    fun saveAlarm(alarm: AlarmEntity) {
        val repo = alarmRepository ?: return
        scope.launch {
            repo.save(alarm)
            scheduler?.scheduleAll(_snoozeUntilSnapshot())
        }
    }

    fun setAlarmEnabled(alarmId: String, enabled: Boolean) {
        val repo = alarmRepository ?: return
        scope.launch {
            repo.setEnabled(alarmId, enabled)
            scheduler?.scheduleAll(_snoozeUntilSnapshot())
        }
    }

    fun deleteAlarm(alarmId: String) {
        val repo = alarmRepository ?: return
        _snoozeUntil.remove(alarmId)
        _clearedSnoozeIds.add(alarmId)
        scope.launch {
            persistSnoozes()
            scheduler?.cancel(alarmId)
            repo.delete(alarmId)
        }
    }

    /**
     * Re-arms every pending fire after the wall clock or time zone moved.
     * [zone] comes from the caller because the injected [clock] keeps the zone
     * it was created with. Routing the re-arm through the machine carries the
     * pending-snooze snapshot: a bare [AlarmScheduler.scheduleAll] cancels all
     * pending fires first, which would delete a snooze (leaving a disabled
     * ONCE alarm silent and a repeating one at its next ordinary fire).
     */
    suspend fun rearmForTimeChange(zone: ZoneId) {
        val sched = scheduler ?: return
        scope.async {
            sched.scheduleAll(_snoozeUntilSnapshot(), zone)
            publishStatus(zone)
        }.await()
    }

    fun setSnoozeMinutes(minutes: Long) {
        scope.launch { settings?.setSnoozeMinutes(minutes) }
    }

    fun setHintBarStyle(style: HintBarStyle) {
        scope.launch { settings?.setHintBarStyle(style) }
    }

    fun setThemeMode(mode: ThemeMode) {
        scope.launch { settings?.setThemeMode(mode) }
    }

    fun clearAppearanceOverrides() {
        scope.launch { settings?.clearAppearanceOverrides() }
    }

    fun canScheduleExactAlarms(): Boolean = scheduler?.canScheduleExactAlarms() ?: false

    fun startTimer(durationMs: Long): String {
        val id = UUID.randomUUID().toString()
        val timer = TimerState(
            id = id,
            durationMs = durationMs,
            endsAt = clock.millis() + durationMs,
        )
        _timers.update { current -> current + timer }
        recomputeRunning()
        triggerTick()
        persistTimers()
        scheduleTimerAlarm()
        publishStatus()
        return id
    }

    /**
     * A timer-expiry pending intent arrived: check the restored timers now.
     * An inexact window may fire early, so re-arm in case the end is still
     * ahead; once the timer has expired this keeps the next one armed.
     */
    fun timerAlarmFired() {
        triggerTick()
        scheduleTimerAlarm()
    }

    fun cancelTimer(id: String) {
        _timers.update { current -> current.filterNot { it.id == id } }
        // Cancelling a ringing timer must not leave the loop stuck: clear the
        // ring and stop the sound.
        val ringing = _ringing.value
        if (ringing != null && !ringing.isAlarm && ringing.id == id) {
            ringer.stop()
            clearOrPromoteRinging()
        }
        recomputeRunning()
        triggerTick()
        persistTimers()
        scheduleTimerAlarm()
        publishStatus()
    }

    /** Starts a fresh run; ignored while the stopwatch already runs. */
    fun stopwatchStart() {
        runStopwatchIf { StopwatchRules.resumed(it, clock.millis()) }
        triggerTick()
    }

    /** Freezes the current run into the base; ignored while paused. */
    fun stopwatchPause() {
        val wasRunning = _stopwatch.value.running
        _stopwatch.update { current ->
            if (current.running) StopwatchRules.paused(current, clock.millis()) else current
        }
        if (wasRunning) persistStopwatch()
        recomputeRunning()
        triggerTick()
    }

    /** Continues from the frozen base; ignored while already running. */
    fun stopwatchResume() {
        runStopwatchIf { StopwatchRules.resumed(it, clock.millis()) }
        triggerTick()
    }

    /** Appends the total elapsed as a lap; ignored while paused. */
    fun stopwatchLap() {
        val wasRunning = _stopwatch.value.running
        _stopwatch.update { current ->
            if (current.running) StopwatchRules.lapped(current, clock.millis()) else current
        }
        if (wasRunning) persistStopwatch()
    }

    /** Zeroes the elapsed time and clears the laps. */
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
    }

    /** Removes the ringing timer (any key dismisses a timer; Wave 3 wires keys). */
    fun dismissRinging() {
        val ringing = _ringing.value ?: return
        ringer.stop()
        if (ringing.isAlarm) {
            // Dismissal side effects (Review Focus 6: ONCE alarms auto-disable
            // so they don't re-fire) ride on the room store + scheduler.
            val repo = alarmRepository
            if (repo != null) {
                scope.launch {
                    repo.findById(ringing.id)?.let { alarm ->
                        if (alarm.enabled && alarm.repeat == Repeat.ONCE.name) {
                            repo.setEnabled(alarm.id, enabled = false)
                        }
                    }
                    scheduler?.scheduleAll(_snoozeUntilSnapshot())
                }
            }
        } else {
            _timers.update { current -> current.filterNot { it.id == ringing.id } }
            persistTimers()
            scheduleTimerAlarm()
        }
        clearOrPromoteRinging()
        recomputeRunning()
        publishStatus()
        triggerTick()
    }

    /**
     * Snoozes the ringing alarm: the ring clears immediately and the alarm is
     * re-armed at NOW + the snooze length setting (never the alarm's own fire
     * time). Timers have no snooze — callers map timer keys to dismiss.
     */
    fun snoozeRinging() {
        val ringing = _ringing.value ?: return
        if (!ringing.isAlarm) return
        ringer.stop()
        val sched = scheduler
        if (sched != null) {
            scope.launch {
                val minutes = _snoozeMinutes.value
                val fireAt = AlarmRules.snooze(
                    fireAtEpoch = 0L,
                    minutes = minutes,
                    now = ZonedDateTime.now(clock),
                )
                _snoozeUntil[ringing.id] = fireAt
                _clearedSnoozeIds.remove(ringing.id)
                sched.scheduleSnooze(ringing.id, fireAt)
                persistSnoozes()
                publishStatus()
            }
        }
        clearOrPromoteRinging()
        triggerTick()
    }

    /**
     * A scheduled alarm fired. The ringing slot is single: a second alarm's
     * fire while one is up joins a FIFO and takes the slot once the current
     * ring is dismissed or snoozed. A ONCE alarm is disabled only when it
     * actually starts ringing, not when its fire waits behind another.
     *
     * Threading contract: ALL mutations land on the machine scope, which the
     * production wiring binds to Dispatchers.Main.immediate — ring() is called
     * from ClockService.onStartCommand (Main), UI actions from Compose (Main),
     * tick() from this scope. One thread owns every transition.
     */
    fun ring(alarmId: String) {
        _snoozeUntil.remove(alarmId) // the snoozed fire arrived: clear it
        _clearedSnoozeIds.add(alarmId)
        scope.launch { persistSnoozes() }
        publishStatus()
        val current = _ringing.value
        if (current != null) {
            if ((!current.isAlarm || current.id != alarmId) && alarmId !in _pendingAlarmIds) {
                _pendingAlarmIds.addLast(alarmId)
            }
            return
        }
        startRingingAlarm(alarmId)
    }

    /** Fills the empty ringing slot with [alarmId] and applies its fire side effects. */
    private fun startRingingAlarm(alarmId: String) {
        ringer.start()
        val cached = _alarms.value.firstOrNull { it.id == alarmId }
        _ringing.value = RingingState(
            id = alarmId,
            isAlarm = true,
            detail = cached?.let { AlarmRules.display(it.hour, it.minute) }.orEmpty(),
        )
        triggerTick()
        val sched = scheduler ?: return
        val repo = alarmRepository ?: return
        scope.launch {
            val alarm = repo.findById(alarmId)
            if (alarm != null) {
                _ringing.update { current ->
                    if (current?.isAlarm == true && current.id == alarmId) {
                        current.copy(detail = AlarmRules.display(alarm.hour, alarm.minute))
                    } else {
                        current
                    }
                }
            }
            if (alarm?.enabled == true) {
                if (alarm.repeat == Repeat.ONCE.name) {
                    // ONCE auto-disables when it starts ringing (never re-fires
                    // daily); a snooze still re-arms it below.
                    repo.setEnabled(alarm.id, enabled = false)
                }
                sched.scheduleAll(_snoozeUntilSnapshot())
            }
        }
    }

    /**
     * Promotes the earliest queued alarm directly into the ringing slot, or
     * clears the slot to null when the queue is empty. Replacing the slot in
     * one transition avoids transiently emitting null, which would make
     * RingingActivity finish() and ClockService drop the ringing notification
     * while the queued alarm still needs to ring.
     */
    private fun clearOrPromoteRinging() {
        val next = _pendingAlarmIds.removeFirstOrNull()
        if (next != null) {
            startRingingAlarm(next)
        } else {
            _ringing.value = null
        }
    }

    private fun tick() {
        if (_ringing.value == null) {
            val now = clock.millis()
            _timers.value.firstOrNull { TimerRules.isRinging(it, now) }?.let { expired ->
                ringer.start()
                _ringing.value = RingingState(
                    id = expired.id,
                    isAlarm = false,
                    detail = DurationEntry.display(expired.durationMs),
                )
                // The earliest fire has just been consumed; arm the next one.
                scheduleTimerAlarm()
                publishStatus()
            }
        }
        recomputeRunning()
    }

    /**
     * Persists the whole ordered list after a start, cancel or dismiss. A
     * mutation made before the init load returns waits for the merge, so it
     * cannot overwrite timers that were still on disk.
     */
    private fun persistTimers() {
        val store = timerStore ?: return
        if (!timersRestored) return
        val timers = _timers.value
        scope.launch { store.save(timers) }
    }

    /**
     * Persists the stopwatch state after a start, pause, resume, lap, or reset.
     * A mutation made before the init load returns waits for restore so it
     * cannot be overwritten by stale disk state.
     */
    private fun persistStopwatch() {
        val store = timerStore ?: return
        if (!stopwatchRestored) {
            stopwatchMutatedBeforeRestore = true
            return
        }
        val state = _stopwatch.value
        scope.launch { store.saveStopwatch(state) }
    }

    /** Arms the single AlarmManager fire at the earliest timer still counting down. */
    private fun scheduleTimerAlarm() {
        val scheduler = scheduler ?: return
        val now = clock.millis()
        val next = _timers.value
            .filterNot { TimerRules.isRinging(it, now) }
            .minByOrNull { it.endsAt }
        scheduler.scheduleTimer(next)
    }

    private fun recomputeRunning() {
        val now = clock.millis()
        val active = _timers.value.filter { !TimerRules.isRinging(it, now) }
        val stopwatchElapsed = _stopwatch.value
            .takeIf { it.running }
            ?.let { StopwatchRules.elapsed(it, now) }
        _running.value = if (active.isEmpty() && stopwatchElapsed == null) {
            null
        } else {
            RunningInfo(
                timerRemainingMs = active.firstOrNull()?.let { TimerRules.remaining(it, now) },
                timerCount = active.size,
                stopwatchElapsedMs = stopwatchElapsed,
            )
        }
    }

    /** Refreshes the glanceable status snapshot exposed by [ClockStatusProvider]. */
    private fun publishStatus(zone: ZoneId = clock.zone) {
        val store = statusStore ?: return
        val snapshot = ClockStatusFormatter.format(
            timers = _timers.value,
            alarms = _alarms.value,
            snoozeUntil = _snoozeUntil.toMap(),
            nowEpochMs = clock.millis(),
            zone = zone,
        )
        store.update(snapshot)
    }
}
