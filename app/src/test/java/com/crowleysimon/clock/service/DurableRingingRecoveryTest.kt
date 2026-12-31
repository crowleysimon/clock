package com.crowleysimon.clock.service

import android.app.AlarmManager
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.timer.TimerStore
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class DurableRingingRecoveryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = MutableClock(nowMillis = 1_000_000)
    private val dao = FakeAlarmDao()
    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private lateinit var storeScope: CoroutineScope
    private lateinit var store: TimerStore
    private lateinit var scheduleStore: ScheduleStore
    private val machines = mutableListOf<CoroutineScope>()

    @Before
    fun setUp() {
        storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        store = PreferenceDataStoreFactory.create(scope = storeScope) {
            context.cacheDir.resolve("ring-${UUID.randomUUID()}.preferences_pb")
        }.let(::TimerStore)
        scheduleStore = PreferenceDataStoreFactory.create(scope = storeScope) {
            context.cacheDir.resolve("schedule-${UUID.randomUUID()}.preferences_pb")
        }.let(::ScheduleStore)
        dao.rows.value = listOf(
            AlarmEntity("once", 7, 30, Repeat.ONCE.name, true, 0, 0),
            AlarmEntity("daily", 8, 30, Repeat.DAILY.name, true, 0, 0),
        )
    }

    @After
    fun tearDown() {
        machines.forEach { it.cancel() }
        storeScope.cancel()
    }

    private fun newMachine(ringer: FakeRinger): ClockStateMachine {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        machines += scope
        val repository = AlarmRepository(dao, clock)
        val scheduler = AlarmScheduler(context, alarmManager, repository, clock)
        val reconciler = ScheduleReconciler(scheduler, repository, scheduleStore, scope)
        return ClockStateMachine(
            scope, clock, ringer, 10, repository, scheduler,
            timerStore = store, reconciler = reconciler,
        )
    }

    private fun pumpUntil(predicate: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + 5_000
        while (!predicate() && System.currentTimeMillis() < end) {
            ShadowLooper.idleMainLooper(10, TimeUnit.MILLISECONDS)
            Thread.sleep(10)
        }
        return predicate()
    }

    @Test
    fun `null intent restart recovers active and queue before async transitions complete`() {
        val recovery = RingingRecovery(
            active = AlarmFire("once", 999, wasEnabled = true, isOneShot = true),
            pending = listOf(AlarmFire("daily", 1_000, wasEnabled = true, transitionComplete = false)),
        )
        runBlocking { store.saveRinging(recovery) }
        val ringer = FakeRinger()
        val machine = newMachine(ringer)
        assertTrue(pumpUntil { machine.ringing.value?.id == "once" })
        assertEquals(recovery, runBlocking { store.loadRinging() }.let {
            // Transition completion is intentionally separate from ring identity.
            it.copy(active = it.active?.copy(transitionComplete = false))
        })

        val service = ClockService().also { it.machine = machine }
        assertEquals(
            android.app.Service.START_STICKY,
            service.onStartCommand(null, android.app.Service.START_FLAG_REDELIVERY, 7),
        )
        assertTrue(pumpUntil { !dao.rows.value.first { it.id == "once" }.enabled })
        assertEquals("once", machine.ringing.value?.id)
        assertEquals(1, ringer.starts)

        machine.dismissRinging()
        assertTrue(pumpUntil { machine.ringing.value?.id == "daily" })
        assertEquals(2, ringer.starts)
        assertTrue(pumpUntil { runBlocking { store.loadRinging() }.pending.isEmpty() })
    }

    @Test
    fun `fresh graph preserves FIFO and does not repeat a completed one shot transition`() {
        runBlocking {
            store.saveRinging(
                RingingRecovery(
                    AlarmFire("once", 100, isOneShot = true, transitionComplete = true),
                    listOf(AlarmFire("daily", 101, transitionComplete = true)),
                ),
            )
            dao.rows.update { rows -> rows.map { if (it.id == "once") it.copy(enabled = false) else it } }
        }
        val ringer = FakeRinger()
        val machine = newMachine(ringer)
        assertTrue(pumpUntil { machine.ringing.value?.id == "once" })
        assertFalse(dao.rows.value.first { it.id == "once" }.enabled)

        machine.dismissRinging()
        assertTrue(pumpUntil { machine.ringing.value?.id == "daily" })
        machine.dismissRinging()
        assertTrue(pumpUntil { machine.ringing.value == null })
        assertTrue(pumpUntil { runBlocking { store.loadRinging() }.active == null })
        assertEquals(2, ringer.starts)
    }
}
