package com.crowleysimon.clock.service

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.timer.TimerStore
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/** Deterministic crash/failure windows for durable alarm user actions. */
@RunWith(RobolectricTestRunner::class)
class RecoveryReviewRegressionTest {
    private enum class Failure { NONE, BEFORE_EDIT, AFTER_EDIT }

    /** A completed edit followed by an exception identifies the before-stop fatal point. */
    private class FaultyStore(
        private val delegate: DataStore<Preferences>,
    ) : DataStore<Preferences> {
        var failure = Failure.NONE
        var failedWrites = 0
        override val data = delegate.data
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            if (failure == Failure.BEFORE_EDIT) {
                failure = Failure.NONE
                failedWrites++
                throw IOException("process died before durable edit")
            }
            return delegate.updateData(transform).also {
                if (failure == Failure.AFTER_EDIT) {
                    failure = Failure.NONE
                    failedWrites++
                    throw IOException("process died after durable edit")
                }
            }
        }
    }

    /** Holds the first persisted recovery read while an external ring arrives. */
    private class RecoveryReadGate(private val delegate: DataStore<Preferences>) : DataStore<Preferences> {
        val readingRecovery = CompletableDeferred<Unit>()
        val continueRecovery = CompletableDeferred<Unit>()
        override val data: Flow<Preferences> = delegate.data.onEach { preferences ->
            if (preferences.contains(stringPreferencesKey("ringing")) && !readingRecovery.isCompleted) {
                readingRecovery.complete(Unit)
                continueRecovery.await()
            }
        }
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            delegate.updateData(transform)
    }

    /** Keeps Room's initial snapshot unavailable until ordered alarm recovery is exercised. */
    private class AlarmReadGate(private val delegate: AlarmDao) : AlarmDao by delegate {
        val readingAlarms = CompletableDeferred<Unit>()
        val continueAlarms = CompletableDeferred<Unit>()
        override fun observeAll(): Flow<List<AlarmEntity>> = delegate.observeAll().onEach {
            if (!readingAlarms.isCompleted) {
                readingAlarms.complete(Unit)
                continueAlarms.await()
            }
        }
    }

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = MutableClock(1_000_000)
    private val dao = FakeAlarmDao()
    private val scopes = mutableListOf<CoroutineScope>()
    private lateinit var store: TimerStore
    private lateinit var faults: FaultyStore
    private lateinit var repository: AlarmRepository
    private val now get() = clock.nowMillis

    @Before fun setUp() {
        val backing = PreferenceDataStoreFactory.create(scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
            context.cacheDir.resolve("review-${UUID.randomUUID()}.preferences_pb")
        }
        faults = FaultyStore(backing)
        store = TimerStore(faults)
        repository = AlarmRepository(dao, clock)
        dao.rows.value = listOf("once", "daily", "second", "last", "5000").mapIndexed { index, id ->
            AlarmEntity(id, 7 + index, 0, if (id == "once") Repeat.ONCE.name else Repeat.DAILY.name, true, 0, 0)
        }
    }

    @After fun tearDown() { scopes.forEach(CoroutineScope::cancel) }

    private fun machine(
        ringer: FakeRinger,
        alarmRepository: AlarmRepository = repository,
    ): ClockStateMachine {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also(scopes::add)
        val schedules = PreferenceDataStoreFactory.create(scope = scope) {
            context.cacheDir.resolve("schedule-${UUID.randomUUID()}.preferences_pb")
        }.let(::ScheduleStore)
        val scheduler = AlarmScheduler(context, context.getSystemService(android.app.AlarmManager::class.java), alarmRepository, clock, RecordingGateway())
        val reconciler = ScheduleReconciler(scheduler, alarmRepository, schedules, scope)
        return ClockStateMachine(scope, clock, ringer, 10, alarmRepository, scheduler, timerStore = store, reconciler = reconciler)
    }

    private fun pumpUntil(condition: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < until) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        return condition()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun awaitRestore(machine: ClockStateMachine) {
        val complete = CompletableDeferred<Result<Unit>>()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).also(scopes::add).launch {
            complete.complete(runCatching { machine.reconcileAfterRestore() })
        }
        assertTrue("restore must not block the Robolectric main looper", pumpUntil { complete.isCompleted })
        runBlocking { complete.await() }.getOrThrow()
    }

    private fun seed(snapshot: RingingRecovery, snoozes: Map<String, Long> = emptyMap()) {
        runBlocking { store.saveRinging(snapshot, snoozes) }
    }

    @Test fun `incoming alarm cannot hold ring mutex across startup readiness wait`() {
        val ringFile = context.cacheDir.resolve("incoming-${UUID.randomUUID()}.preferences_pb")
        val backing = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also(scopes::add),
        ) { ringFile }
        val gate = RecoveryReadGate(backing)
        store = TimerStore(gate)
        val restoredDaily = AlarmFire("daily", now - 1, transitionComplete = true)
        seed(RingingRecovery(restoredDaily))
        val ringer = FakeRinger()
        val machine = machine(ringer)
        assertTrue("the startup recovery read must be held", pumpUntil { gate.readingRecovery.isCompleted })

        // The old ordering acquired ringMutex here, awaited restored, and deadlocked
        // restoreRinging when the gate released it to acquire that very mutex.
        machine.ring("once")
        gate.continueRecovery.complete(Unit)
        awaitRestore(machine)
        assertEquals("daily", machine.ringing.value?.id)
        assertTrue("the early fire must be durably queued", pumpUntil {
            runBlocking { store.loadRinging().pending.map { it.id } } == listOf("once")
        })
        assertEquals(1, ringer.starts)

        machine.dismissRinging()
        assertTrue("the queued fire must start only after dismissal", pumpUntil {
            machine.ringing.value?.id == "once"
        })
        assertEquals(2, ringer.starts)
        val once = checkNotNull(runBlocking { store.loadRinging() }.active)
        assertEquals("once", once.id)
        assertTrue(once.isOneShot)
        assertTrue(once.wasEnabled)
        assertTrue(runBlocking { store.loadRinging() }.pending.isEmpty())
    }

    @Test fun `failed dismiss and snooze writes keep old sound and recovery`() {
        val original = RingingRecovery(
            AlarmFire("once", now - 10, isOneShot = true, transitionComplete = true),
            listOf(AlarmFire("daily", now - 5, transitionComplete = true)),
        )
        seed(original)
        val ringer = FakeRinger()
        val machine = machine(ringer)
        assertTrue(pumpUntil { machine.ringing.value?.id == "once" })
        val priorFailures = faults.failedWrites

        faults.failure = Failure.BEFORE_EDIT
        machine.dismissRinging()
        assertTrue(pumpUntil { faults.failedWrites > priorFailures })
        assertEquals(original, runBlocking { store.loadRinging() })
        assertEquals("once", machine.ringing.value?.id)
        assertEquals(0, ringer.stops)
        assertTrue(dao.rows.value.first { it.id == "once" }.enabled)

        faults.failure = Failure.BEFORE_EDIT
        machine.snoozeRinging()
        assertTrue(pumpUntil { faults.failedWrites > priorFailures + 1 })
        assertEquals(original, runBlocking { store.loadRinging() })
        assertTrue(runBlocking { store.loadSnoozes() }.isEmpty())
        assertEquals("once", machine.ringing.value?.id)
        assertEquals(0, ringer.stops)
        assertTrue(dao.rows.value.first { it.id == "once" }.enabled)
        assertEquals(1, ringer.starts)
    }

    @Test fun `crash after dismissal write recovers next fire without replay`() {
        val original = RingingRecovery(
            AlarmFire("once", now - 10, isOneShot = true),
            listOf(AlarmFire("daily", now - 5, transitionComplete = true)),
        )
        seed(original)
        val oldRinger = FakeRinger()
        val old = machine(oldRinger)
        assertTrue(pumpUntil { old.ringing.value?.id == "once" })
        faults.failure = Failure.AFTER_EDIT
        old.dismissRinging()
        assertTrue(pumpUntil { faults.failedWrites == 1 && runBlocking { store.loadRinging().active?.id } == "daily" })
        assertEquals(0, oldRinger.stops)
        assertEquals("once", old.ringing.value?.id) // process-died view, never a false success

        val ringer = FakeRinger()
        val restored = machine(ringer)
        assertTrue(pumpUntil { restored.ringing.value?.id == "daily" })
        assertEquals(RingingRecovery(AlarmFire("daily", now - 5, transitionComplete = true)), runBlocking { store.loadRinging() })
        assertEquals(1, ringer.starts)
        assertFalse(dao.rows.value.first { it.id == "once" }.enabled)

        restored.dismissRinging()
        assertTrue(pumpUntil { restored.ringing.value == null && runBlocking { store.loadRinging().active == null } })
        assertEquals(1, ringer.starts) // no old plus new immediate replay
    }

    @Test fun `snooze edit and incoming timeout leave one FIFO fire`() {
        val original = RingingRecovery(
            AlarmFire("once", now - 10, isOneShot = true, transitionComplete = true),
            listOf(AlarmFire("daily", now - 5, transitionComplete = true)),
        )
        seed(original)
        val oldRinger = FakeRinger()
        val old = machine(oldRinger)
        assertTrue(pumpUntil { old.ringing.value?.id == "once" })
        faults.failure = Failure.AFTER_EDIT
        old.snoozeRinging()
        val snoozeAt = now + 5 * 60_000
        assertTrue(pumpUntil {
            runBlocking { store.loadRinging().active?.id == "daily" && store.loadSnoozes() == mapOf("once" to snoozeAt) }
        })
        assertEquals(0, oldRinger.stops)

        val restored = machine(FakeRinger())
        assertTrue(pumpUntil { restored.ringing.value?.id == "daily" })
        clock.nowMillis = snoozeAt + 1 // timeout/platform delivery may race another active ring
        assertTrue(pumpUntil { runBlocking { store.loadSnoozes() }.isNotEmpty() })
        restored.ring("once")
        assertTrue(pumpUntil { runBlocking { store.loadRinging().pending.map { it.id } == listOf("once") } })
        assertEquals("daily", restored.ringing.value?.id)
        assertTrue(runBlocking { store.loadSnoozes() }.isEmpty())

        restored.dismissRinging()
        assertTrue(pumpUntil { restored.ringing.value?.id == "once" })
        restored.dismissRinging()
        assertTrue(pumpUntil { restored.ringing.value == null })
        val recovered = runBlocking { store.loadRinging() }
        assertTrue(recovered.active == null && recovered.pending.isEmpty())
        assertFalse(dao.rows.value.first { it.id == "once" }.enabled)
    }

    @Test fun `expired active promotes first live pending and preserves survivors`() {
        seed(RingingRecovery(
            AlarmFire("once", now - 30, autoStopAtEpochMs = now - 1, isOneShot = true, wasEnabled = true),
            listOf(
                AlarmFire("daily", now - 20, autoStopAtEpochMs = now),
                AlarmFire("second", now - 10, autoStopAtEpochMs = now + 10),
                AlarmFire("last", now - 5, autoStopAtEpochMs = now + 20),
            ),
        ))
        val ringer = FakeRinger()
        val restored = machine(ringer)
        assertTrue(pumpUntil { restored.ringing.value?.id == "second" })
        val persistent = runBlocking { store.loadRinging() }
        assertEquals(listOf("second", "last"), listOfNotNull(persistent.active) .let { it + persistent.pending }.map { it.id })
        assertEquals(1, ringer.starts)
        assertFalse(dao.rows.value.first { it.id == "once" }.enabled)
        assertTrue(dao.rows.value.first { it.id == "daily" }.enabled)
    }

    @Test fun `timer completion promotes only live pending alarms`() {
        for (cancel in listOf(false, true)) {
            val ringer = FakeRinger()
            val machine = machine(ringer)
            awaitRestore(machine)
            val timer = machine.startTimer(50)
            clock.nowMillis += 100
            machine.timerAlarmFired()
            assertTrue(
                "timer did not become visible: timers=${machine.timers.value}, " +
                    "ringing=${machine.ringing.value}, running=${machine.running.value}, starts=${ringer.starts}",
                pumpUntil { machine.ringing.value?.let { it.id == timer && !it.isAlarm } == true },
            )

            // Queue timed fire records through the real ring path while the
            // visible timer is active; production alarms default to no timeout.
            machine.ring("once", now)
            machine.ring("daily", now)
            val liveDeadline = now + 10_000
            machine.ring("second", liveDeadline)
            assertTrue(pumpUntil {
                runBlocking {
                    val queued = store.loadRinging().let { listOfNotNull(it.active) + it.pending }
                    queued.map { it.id } == listOf("once", "daily", "second")
                }
            })
            clock.nowMillis += 1
            if (cancel) machine.cancelTimer(timer) else machine.dismissRinging()

            assertTrue("live survivor promoted after cancel=$cancel; visible=${machine.ringing.value}, loaded=${runBlocking { store.loadRinging() }}, starts=${ringer.starts}", pumpUntil { machine.ringing.value?.id == "second" })
            val loaded = runBlocking { store.loadRinging() }
            // The live survivor's transition can complete asynchronously; its
            // timeout and exact FIFO membership are stable at activation.
            assertEquals(listOf("second"), (listOfNotNull(loaded.active) + loaded.pending).map { it.id })
            assertEquals(liveDeadline, loaded.active?.autoStopAtEpochMs)
            assertFalse("expired one-shot completed after cancel=$cancel", dao.rows.value.first { it.id == "once" }.enabled)
            assertTrue("repeat transition leaves alarm enabled after cancel=$cancel", dao.rows.value.first { it.id == "daily" }.enabled)
            assertTrue(dao.rows.value.first { it.id == "second" }.enabled)
            assertEquals("09:00", machine.ringing.value?.detail)
            assertEquals("exactly one promotion after cancel=$cancel", 2, ringer.starts)
            assertEquals(1, ringer.stops)
            machine.dismissRinging()
            assertTrue(pumpUntil { machine.ringing.value == null })
        }
    }

    @Test fun `early expired timer dismissal and cancellation cannot overwrite recovery before Room is ready`() {
        for (cancel in listOf(false, true)) {
            val saved = RingingRecovery(AlarmFire("daily", now - 1, transitionComplete = true))
            seed(saved)
            val gate = AlarmReadGate(dao)
            val ringer = FakeRinger()
            val machine = machine(ringer, AlarmRepository(gate, clock))
            val timer = machine.startTimer(10)
            clock.nowMillis += 100
            machine.timerAlarmFired()
            assertTrue("expired timer must start before restore for cancel=$cancel", pumpUntil {
                gate.readingAlarms.isCompleted && machine.ringing.value?.id == timer
            })

            try {
                if (cancel) machine.cancelTimer(timer) else machine.dismissRinging()
                assertEquals("must not overwrite the saved FIFO before Room is ready for cancel=$cancel", saved, runBlocking { store.loadRinging() })
            } finally {
                gate.continueAlarms.complete(Unit)
            }
            // Releasing Room must let restore own ringMutex and expose its saved
            // alarm; an early waiter holding that mutex would deadlock here.
            awaitRestore(machine)
            assertTrue("the deferred timer operation must promote the saved alarm after restore for cancel=$cancel: " +
                "visible=${machine.ringing.value}, persisted=${runBlocking { store.loadRinging() }}, starts=${ringer.starts}",
                pumpUntil { machine.ringing.value?.id == "daily" },
            )
            assertEquals("daily", machine.ringing.value?.id)
            assertEquals(saved, runBlocking { store.loadRinging() })
            assertEquals(2, ringer.starts)
        }
    }

    @Test fun `active timeout disables expired pending one shot before promoting live FIFO`() {
        seed(RingingRecovery(
            AlarmFire("daily", now, autoStopAtEpochMs = now + 100, transitionComplete = true),
            listOf(
                AlarmFire("once", now, autoStopAtEpochMs = now + 50, isOneShot = true, wasEnabled = true),
                AlarmFire("second", now, autoStopAtEpochMs = now + 1_000),
            ),
        ))
        val ringer = FakeRinger()
        val machine = machine(ringer)
        assertTrue(pumpUntil { machine.ringing.value?.id == "daily" })
        clock.nowMillis += 101

        // Exercise the same real null-intent restart tick as the platform
        // driver, not an internal completion helper.
        val service = Robolectric.buildService(ClockService::class.java).create().get().also { it.machine = machine }
        service.onCreate()
        service.onStartCommand(null, android.app.Service.START_FLAG_REDELIVERY, 1)
        service.onDestroy()
        assertTrue(pumpUntil { machine.ringing.value?.id == "second" })

        val recovered = runBlocking { store.loadRinging() }
        assertEquals("second", recovered.active?.id)
        assertTrue(recovered.pending.isEmpty())
        assertFalse("the expired pending one-shot must be disabled", dao.rows.value.first { it.id == "once" }.enabled)
        assertTrue("expiring a repeating active alarm must leave it enabled", dao.rows.value.first { it.id == "daily" }.enabled)
        assertTrue(dao.rows.value.first { it.id == "second" }.enabled)
        assertEquals(2, ringer.starts)
    }

    @Test fun `active timeout expires during null intent restart without losing queue`() {
        seed(RingingRecovery(
            AlarmFire("daily", now, autoStopAtEpochMs = now + 100, transitionComplete = true),
            listOf(
                AlarmFire("second", now, autoStopAtEpochMs = now + 99),
                AlarmFire("last", now, autoStopAtEpochMs = now + 200),
            ),
        ))
        val ringer = FakeRinger()
        val machine = machine(ringer)
        assertTrue(pumpUntil { machine.ringing.value?.id == "daily" })
        clock.nowMillis = now + 101
        val service = Robolectric.buildService(ClockService::class.java).create().get().also { it.machine = machine }
        service.onCreate()
        service.onStartCommand(null, android.app.Service.START_FLAG_REDELIVERY, 1)
        service.onDestroy()
        assertTrue(pumpUntil { machine.ringing.value?.id == "last" })
        val loaded = runBlocking { store.loadRinging() }
        assertEquals("last", loaded.active?.id)
        assertTrue(loaded.pending.isEmpty())
        assertEquals(1, ringer.stops)
        assertEquals(2, ringer.starts)
    }

    @Test fun `unexpired active discards only expired pending members`() {
        seed(RingingRecovery(
            AlarmFire("daily", now, autoStopAtEpochMs = now + 100, transitionComplete = true),
            listOf(
                AlarmFire("once", now, autoStopAtEpochMs = now - 1),
                AlarmFire("second", now, autoStopAtEpochMs = now + 100),
            ),
        ))
        val ringer = FakeRinger()
        val machine = machine(ringer)
        assertTrue(pumpUntil { machine.ringing.value?.id == "daily" })
        val recovered = runBlocking { store.loadRinging() }
        assertEquals("daily", recovered.active?.id)
        assertEquals(listOf("second"), recovered.pending.map { it.id })
        assertEquals(1, ringer.starts)
    }
}
