package com.crowleysimon.clock.service

import android.app.AlarmManager
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.timer.DurationClock
import com.crowleysimon.clock.timer.TimerState
import com.crowleysimon.clock.timer.TimerStore
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ScheduleReconciliationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(AlarmManager::class.java)
    private val clock = MutableClock(5_000)
    private val scopes = mutableListOf<CoroutineScope>()

    @Before fun setUp() { org.robolectric.shadows.ShadowAlarmManager.reset() }
    @After fun tearDown() { scopes.forEach { it.cancel() } }

    private fun store(): ScheduleStore {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also(scopes::add)
        return PreferenceDataStoreFactory.create(scope = scope) {
            context.cacheDir.resolve("reconciliation-${UUID.randomUUID()}.preferences_pb")
        }.let(::ScheduleStore)
    }

    private fun harness(
        schedules: ScheduleStore,
        gateway: RecordingGateway,
        dao: FakeAlarmDao = FakeAlarmDao(),
        timers: TimerStore? = null,
    ): ClockStateMachine {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also(scopes::add)
        val repository = AlarmRepository(dao, clock)
        val scheduler = AlarmScheduler(context, manager, repository, clock, gateway)
        val reconciler = ScheduleReconciler(scheduler, repository, schedules, scope)
        return ClockStateMachine(
            scope = scope, clock = clock, ringer = FakeRinger(), tickIntervalMs = 5,
            alarmRepository = repository, scheduler = scheduler, timerStore = timers,
            reconciler = reconciler,
        )
    }

    @Test
    fun `failed mutation remains dirty and retry installs it`() = runBlocking {
        val schedules = store()
        val gateway = RecordingGateway().apply { failScheduleContaining = "fail" }
        val machine = harness(schedules, gateway)
        val alarm = machine.newAlarm()

        machine.saveAlarm(alarm)
        await { machine.scheduleHealth.value.failed && alarm.id in schedules.pending() }
        assertTrue(machine.scheduleHealth.value.failed)
        assertTrue(alarm.id in schedules.pending())
        assertEquals(0, gateway.scheduled.size)

        gateway.failScheduleContaining = null
        machine.retryScheduling()
        await(diagnostic = { "health=${machine.scheduleHealth.value}, pending=${schedules.pending()}, scheduled=${gateway.scheduled.size}" }) {
            schedules.pending().isEmpty() && gateway.scheduled.size == 1 && !machine.scheduleHealth.value.failed
        }
        assertFalse(machine.scheduleHealth.value.failed)
        assertEquals(1, gateway.scheduled.size)
    }

    @Test
    fun `mid reconciliation failure preserves remaining work and retry repairs all`() = runBlocking {
        val schedules = store()
        val dao = FakeAlarmDao().apply {
            rows.value = listOf(AlarmEntity("a", 8, 0, "DAILY", true, 0, 0), AlarmEntity("b", 9, 0, "DAILY", true, 0, 0))
        }
        val gateway = RecordingGateway()
        val machine = harness(schedules, gateway, dao)
        schedules.markDirty("a")
        schedules.markDirty("b")
        gateway.failAtScheduleCall = 1
        machine.reconcileAfterRestore()
        await(
            condition = { "a" in schedules.pending() && machine.scheduleHealth.value.failed && gateway.scheduled.size == 1 },
            diagnostic = { "health=${machine.scheduleHealth.value}, pending=${schedules.pending()}, scheduled=${gateway.scheduled.size}" },
        )

        assertTrue(schedules.pending().isNotEmpty())
        gateway.failAtScheduleCall = null
        machine.retryScheduling()
        await { schedules.pending().isEmpty() && gateway.scheduled.size >= 2 }

        assertTrue(schedules.pending().isEmpty())
        assertEquals(setOf("a", "b"), gateway.scheduled.map {
            shadowOf(it.operation).savedIntent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID)
        }.toSet())
    }

    @Test
    fun `interruption retains every outstanding alarm for retry`() = runBlocking {
        val schedules = store()
        val dao = FakeAlarmDao().apply {
            rows.value = listOf(
                AlarmEntity("a", 8, 0, "DAILY", true, 0, 0),
                AlarmEntity("b", 9, 0, "DAILY", true, 0, 0),
            )
        }
        val gateway = RecordingGateway()
        val machine = harness(schedules, gateway, dao)
        schedules.markDirty("a")
        schedules.markDirty("b")
        gateway.cancelAtScheduleCall = 1
        machine.recoverAfterServiceRestart()
        await { machine.scheduleHealth.value.failed }
        assertEquals(setOf("a", "b"), schedules.pending().keys)
        assertTrue(gateway.scheduled.isEmpty())

        gateway.cancelAtScheduleCall = null
        machine.retryScheduling()
        await { schedules.pending().isEmpty() && gateway.scheduled.size >= 2 }
        assertEquals(setOf("a", "b"), gateway.scheduled.map {
            shadowOf(it.operation).savedIntent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID)
        }.toSet())
    }

    @Test
    fun `fresh startup repairs matching persisted state and rings expired timer once`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also(scopes::add)
        val timers = PreferenceDataStoreFactory.create(scope = scope) {
            context.cacheDir.resolve("startup-${UUID.randomUUID()}.preferences_pb")
        }.let(::TimerStore)
        timers.save(listOf(TimerState(id = "late", durationMs = 1_000, endsAt = 2_000)))
        val schedules = store()
        val gateway = RecordingGateway()
        val dao = FakeAlarmDao().apply {
            rows.value = listOf(AlarmEntity("missing", 10, 0, "DAILY", true, 0, 0))
        }
        val machine = harness(schedules, gateway, dao, timers)

        machine.reconcileAfterRestore()

        assertNotNull(machine.ringing.value)
        assertEquals("late", machine.ringing.value?.id)
        machine.dismissRinging()
        assertFalse(machine.timers.value.any { it.id == "late" })
        machine.reconcileAfterRestore()
        val initialSchedules = gateway.scheduled.size
        machine.reconcileAfterRestore()
        assertEquals("no duplicate ringing on another startup reconciliation", initialSchedules + 1, gateway.scheduled.size)
    }

    @Test
    fun `completion cannot clear a newer editing revision`() = runBlocking {
        val schedules = store()
        val old = schedules.markDirty("alarm")
        schedules.markDirty("alarm")
        schedules.completed("alarm", old)
        assertEquals(setOf("alarm"), schedules.pending().keys)
        schedules.completed("alarm", checkNotNull(schedules.pending()["alarm"]))
        assertTrue(schedules.pending().isEmpty())
    }

    @Test
    fun `direct room writes reconcile changes but unchanged snapshots do not reschedule`() = runBlocking {
        // Keep repository timestamps stable so the final save is a genuine no-op,
        // not an updatedAt change that must be reconciled.
        clock.nowMillis = 0L
        val schedules = store()
        val dao = FakeAlarmDao().apply {
            rows.value = listOf(
                AlarmEntity("direct", 8, 0, "DAILY", false, 0, 0),
                AlarmEntity("peer", 9, 0, "DAILY", true, 0, 0),
            )
        }
        val gateway = RecordingGateway()
        val machine = harness(schedules, gateway, dao)
        machine.reconcileAfterRestore()
        await { machine.alarms.value.size == 2 }
        gateway.scheduled.clear()
        gateway.cancelled.clear()
        fun id(operation: android.app.PendingIntent) =
            shadowOf(operation).savedIntent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID)

        dao.upsert(dao.rows.value.first { it.id == "direct" }.copy(enabled = true))
        await { gateway.scheduled.any { id(it.operation) == "direct" } }
        await { schedules.pending().isEmpty() }
        val afterEnable = gateway.scheduled.size

        dao.upsert(dao.rows.value.first { it.id == "direct" }.copy(hour = 10))
        await { gateway.scheduled.size > afterEnable }
        await { schedules.pending().isEmpty() }
        val afterUpdate = gateway.scheduled.size

        val cancellationsBeforeDelete = gateway.cancelled.size
        dao.deleteById("direct")
        await(diagnostic = {
            "pending=${schedules.pending()}, health=${machine.scheduleHealth.value}, " +
                "cancelled=${gateway.cancelled.map(::id)}"
        }) {
            // A deleted alarm cancels both its ID-scoped and legacy identities.
            gateway.cancelled.size == cancellationsBeforeDelete + 2 &&
                gateway.cancelled.drop(cancellationsBeforeDelete).all { id(it) == "direct" } &&
                schedules.pending().isEmpty()
        }
        val afterDelete = gateway.scheduled.size
        val cancellations = gateway.cancelled.size

        // Deliver an equivalent snapshot, not just a fresh local read.
        dao.rows.value = dao.rows.value.map { it.copy() }
        delay(50)
        machine.saveAlarm(dao.rows.value.first { it.id == "peer" })
        await { schedules.pending().isEmpty() }
        assertEquals("unchanged snapshots and saves avoid OS writes: ${gateway.scheduled.map { id(it.operation) }}", afterDelete, gateway.scheduled.size)
        assertFalse("only the changed/direct ID is cancelled: ${gateway.cancelled.map(::id)}", gateway.cancelled.any { id(it) == "peer" })
        assertTrue(afterUpdate > afterEnable)
        assertEquals(cancellations, gateway.cancelled.size)

        machine.setAlarmEnabled("peer", true)
        await { schedules.pending().isEmpty() }
        // Deleting an absent row is likewise an unchanged durable mutation.
        machine.deleteAlarm("missing")
        await { schedules.pending().isEmpty() }
        assertEquals("unchanged enable and delete avoid OS writes", afterDelete, gateway.scheduled.size)
        assertEquals(cancellations, gateway.cancelled.size)
    }

    private suspend fun await(diagnostic: suspend () -> String = { "" }, condition: suspend () -> Boolean) {
        try {
            withTimeout(5_000) {
                while (!condition()) delay(10)
            }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Timed out: ${diagnostic()}", timeout)
        }
    }
}
