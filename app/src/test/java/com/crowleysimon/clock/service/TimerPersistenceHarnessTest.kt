package com.crowleysimon.clock.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.stopwatch.StopwatchState
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.timer.TimerRules
import com.crowleysimon.clock.timer.TimerState
import com.crowleysimon.clock.timer.TimerStore
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLooper

/**
 * Process-death harness for timers: the machine persists its running rows in
 * a real DataStore, a fresh machine over the same store rehydrates them, and
 * the single AlarmManager timer fire always points at the earliest end.
 */
@RunWith(RobolectricTestRunner::class)
class TimerPersistenceHarnessTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = MutableClock(nowMillis = NOW)
    private val dao = FakeAlarmDao()
    private val alarmManager: AlarmManager = context.getSystemService(AlarmManager::class.java)
    private lateinit var storeScope: CoroutineScope
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var store: TimerStore
    private lateinit var scheduler: AlarmScheduler
    private lateinit var durationClock: com.crowleysimon.clock.timer.DurationClock
    private val machineScopes = mutableListOf<CoroutineScope>()

    @Before
    fun setUp() {
        ShadowAlarmManager.reset()
        storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dataStore = PreferenceDataStoreFactory.create(scope = storeScope) {
            context.cacheDir.resolve("timer-store-${UUID.randomUUID()}.preferences_pb")
        }
        durationClock = com.crowleysimon.clock.timer.DurationClock.forTestClock(clock)
        store = TimerStore(dataStore)
        scheduler = AlarmScheduler(
            context = context,
            alarmManager = alarmManager,
            repository = AlarmRepository(dao, clock),
            clock = clock,
        )
    }

    @After
    fun tearDown() {
        machineScopes.forEach { it.cancel() }
        storeScope.cancel()
    }

    private fun newMachine(): ClockStateMachine {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        machineScopes += scope
        return ClockStateMachine(
            scope = scope,
            clock = clock,
            ringer = FakeRinger(),
            tickIntervalMs = 10,
            scheduler = scheduler,
            timerStore = store,
            durations = durationClock,
        )
    }

    private fun killProcess() {
        machineScopes.forEach { it.cancel() }
        machineScopes.clear()
    }

    private fun pumpUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            // Await real DataStore work without advancing a timer to its deadline.
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        return condition()
    }

    private fun scheduled() = shadowOf(alarmManager).scheduledAlarms

    private fun timerFire() =
        scheduled().singleOrNull {
            savedIntent(it.operation).action == AlarmScheduler.ACTION_FIRE_TIMER
        }

    private fun savedIntent(operation: PendingIntent?): Intent =
        shadowOf(operation ?: throw AssertionError("no operation")).savedIntent

    @Test
    fun `a fresh machine restores both timers and the first end rings`() {
        val original = newMachine()
        // The second-started timer ends first: the armed fire must follow the
        // earliest end, not the first row.
        val longer = original.startTimer(durationMs = 60_000)
        val shorter = original.startTimer(durationMs = 10_000)
        val expected = listOf(
            TimerState(
                id = longer, durationMs = 60_000, endsAt = NOW + 60_000,
                endsAtElapsed = 60_000, bootId = "test-boot",
                syncedWallAt = NOW, remainingAtSync = 60_000,
            ),
            TimerState(
                id = shorter, durationMs = 10_000, endsAt = NOW + 10_000,
                endsAtElapsed = 10_000, bootId = "test-boot",
                syncedWallAt = NOW, remainingAtSync = 10_000,
            ),
        )
        assertTrue(
            "both starts reached the store: ${runBlocking { store.load() }} (expected $expected)",
            pumpUntil { runBlocking { store.load() } == expected },
        )
        assertTrue(
            "the earliest elapsed-realtime end is armed: ${scheduled().map { listOf(it.type, it.triggerAtTime, it.windowLengthMs) }}",
            pumpUntil { timerFire()?.triggerAtTime == 10_000L },
        )
        assertEquals(AlarmManager.ELAPSED_REALTIME_WAKEUP, timerFire()?.type)

        killProcess()
        val restored = newMachine()

        assertTrue("both rows come back", pumpUntil { restored.timers.value == expected })
        assertTrue("restoration has armed the earliest elapsed end", pumpUntil { timerFire()?.triggerAtTime == 10_000L })
        assertEquals(
            "both remaining values are derived from the restored ends",
            listOf(60_000L, 10_000L),
            restored.timers.value.map { TimerRules.remaining(it, durationClock.elapsedMillis()) },
        )
        assertTrue(
            "the running signal keeps the first row and the count",
            pumpUntil {
                restored.running.value == RunningInfo(timerRemainingMs = 60_000, timerCount = 2)
            },
        )
        assertTrue("the earliest end is re-armed", pumpUntil { timerFire()?.triggerAtTime == 10_000L })

        clock.nowMillis = NOW + 10_000
        restored.timerAlarmFired()

        assertTrue(
            "the earliest timer rings when the clock reaches its end",
            pumpUntil {
                val ringing = restored.ringing.value
                ringing != null && ringing.id == shorter && !ringing.isAlarm
            },
        )
        assertTrue(
            "with the earliest fire consumed, the next end is armed",
            pumpUntil { timerFire()?.triggerAtTime == 60_000L },
        )

        restored.dismissRinging()

        assertTrue(
            "dismissing the ringing timer removes its persisted row too",
            pumpUntil { runBlocking { store.load() }.map { it.id } == listOf(longer) },
        )
    }

    @Test
    fun `cancelling the restored earliest timer drops its fire and arms the next`() {
        val original = newMachine()
        val longer = original.startTimer(durationMs = 60_000)
        val shorter = original.startTimer(durationMs = 10_000)
        assertTrue(
            "both starts reached the store",
            pumpUntil { runBlocking { store.load() }.size == 2 },
        )

        killProcess()
        val restored = newMachine()
        assertTrue("both rows come back", pumpUntil { restored.timers.value.size == 2 })
        assertTrue(
            "the earliest end is armed",
            pumpUntil { timerFire()?.triggerAtTime == 10_000L },
        )

        restored.cancelTimer(shorter)

        assertTrue(
            "the cancelled row is gone from memory and the store",
            pumpUntil {
                restored.timers.value.map { it.id } == listOf(longer) &&
                    runBlocking { store.load() }.map { it.id } == listOf(longer)
            },
        )
        assertTrue(
            "the cancelled timer's fire is dropped and the next end armed",
            pumpUntil { timerFire()?.triggerAtTime == 60_000L },
        )
        assertTrue(
            "nothing remains armed at the cancelled end",
            scheduled().none {
                savedIntent(it.operation).action == AlarmScheduler.ACTION_FIRE_TIMER &&
                    it.triggerAtTime == 10_000L
            },
        )
    }

    @Test
    fun stopwatchSurvivesProcessDeath() {
        val original = newMachine()
        original.stopwatchStart()
        clock.nowMillis = NOW + 5_000
        original.stopwatchLap()
        val expectedRunning = StopwatchState(
            baseMs = 0L,
            startedAt = NOW,
            running = true,
            laps = listOf(5_000L), startedAtElapsed = 0L, bootId = "test-boot",
        )
        assertTrue(
            "running stopwatch and lap reached the store",
            pumpUntil {
                runBlocking { dataStore.data.first() }
                    .asMap()
                    .values
                    .any { it.toString().contains("5000") }
            },
        )

        killProcess()
        val restored = newMachine()

        assertTrue(
            "running stopwatch, startedAt, baseMs, and laps survive process death",
            pumpUntil { restored.stopwatch.value == expectedRunning },
        )
        assertTrue(
            "running signal reflects the restored stopwatch",
            pumpUntil { restored.running.value == RunningInfo(stopwatchElapsedMs = 5_000L) },
        )

        clock.nowMillis = NOW + 12_000
        restored.stopwatchPause()
        val expectedPaused = StopwatchState(
            baseMs = 12_000L,
            startedAt = null,
            running = false,
            laps = listOf(5_000L),
        )
        assertTrue(
            "paused stopwatch reached the store",
            pumpUntil {
                runBlocking { dataStore.data.first() }
                    .asMap()
                    .values
                    .any { it.toString().contains("12000") }
            },
        )

        killProcess()
        val afterPause = newMachine()

        assertTrue(
            "paused stopwatch and laps survive process death",
            pumpUntil { afterPause.stopwatch.value == expectedPaused },
        )
        assertNull("paused stopwatch is not running", afterPause.running.value)

        afterPause.stopwatchReset()
        assertTrue(
            "reset clears the persisted stopwatch from disk",
            pumpUntil { runBlocking { dataStore.data.first() }.asMap().isEmpty() },
        )

        killProcess()
        val afterReset = newMachine()
        val marker = afterReset.startTimer(durationMs = 30_000)
        assertTrue(
            "fresh machine completed its init load",
            pumpUntil { runBlocking { store.load() }.any { it.id == marker } },
        )
        assertEquals(
            "reset stopwatch stays zeroed after process death",
            StopwatchState(),
            afterReset.stopwatch.value,
        )
    }

    private companion object {
        const val NOW = 1_000L
    }
}
