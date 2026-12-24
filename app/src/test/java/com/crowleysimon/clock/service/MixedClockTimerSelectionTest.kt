package com.crowleysimon.clock.service

import android.app.AlarmManager
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.timer.DurationClock
import com.crowleysimon.clock.timer.TimerState
import com.crowleysimon.clock.timer.TimerStore
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class MixedClockTimerSelectionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val wall = MutableClock(10_000_000)
    private var elapsed = 50_000L
    private var boot: String? = "boot-1"
    private val durations = DurationClock(wall, { elapsed }, { boot })
    private val scopes = mutableListOf<CoroutineScope>()
    private lateinit var store: TimerStore
    private lateinit var gateway: RecordingGateway
    private lateinit var machine: ClockStateMachine

    @Before fun setUp() {
        gateway = RecordingGateway()
        store = PreferenceDataStoreFactory.create(scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also(scopes::add)) {
            context.cacheDir.resolve("mixed-${UUID.randomUUID()}.preferences_pb")
        }.let(::TimerStore)
    }

    private fun machine() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also(scopes::add)
        val repository = AlarmRepository(FakeAlarmDao(), wall)
        val scheduler = AlarmScheduler(context, context.getSystemService(AlarmManager::class.java), repository, wall, gateway)
        machine = ClockStateMachine(scope, wall, FakeRinger(), 10, repository, scheduler, timerStore = store, durations = durations)
    }

    @After fun tearDown() { scopes.forEach(CoroutineScope::cancel) }

    private fun pumpUntil(condition: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < until) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        return condition()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun reconcile(stage: String) {
        val complete = CompletableDeferred<Result<Unit>>()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).also(scopes::add).launch {
            complete.complete(runCatching { machine.reconcileAfterRestore() })
        }
        assertTrue(
            "reconciliation did not finish during $stage; ${diagnostics()}",
            pumpUntil { complete.isCompleted },
        )
        runBlocking { complete.await() }.getOrThrow()
    }

    private fun diagnostics(): String =
        "wall=${wall.nowMillis}, elapsed=$elapsed, boot=$boot, " +
            "persisted=${runBlocking { store.load() }}, timers=${machine.timers.value}, " +
            "scheduled=${gateway.scheduled.map { it.type to it.triggerAt }}, " +
            "cancelled=${gateway.cancelled.size}"

    private fun timerSchedule() = gateway.scheduled.last()

    @Test fun `earlier legacy epoch timer is not hidden by smaller elapsed deadline`() {
        runBlocking { store.save(listOf(TimerState("legacy", 2_000, wall.nowMillis + 2_000))) }
        assertEquals(1, runBlocking { store.load() }.size)
        machine()
        reconcile("seeded legacy timer")
        assertEquals("restored timer missing; schedules=${gateway.scheduled}, cancellations=${gateway.cancelled.size}", 1, machine.timers.value.size)
        gateway.scheduled.clear()

        machine.startTimer(60_000)

        assertTrue("the earlier legacy two-second timer stays first: ${diagnostics()}", pumpUntil { timerSchedule().type == AlarmManager.RTC_WAKEUP && timerSchedule().triggerAt == wall.nowMillis + 2_000 })
        assertEquals("legacy deadline is 2 seconds, monotonic deadline is 60 seconds", wall.nowMillis + 2_000, timerSchedule().triggerAt)
    }

    @Test fun `earlier monotonic timer wins over later epoch deadline`() {
        runBlocking { store.save(listOf(TimerState("legacy", 60_000, wall.nowMillis + 60_000))) }
        assertEquals(1, runBlocking { store.load() }.size)
        machine()
        reconcile("seeded legacy timer")
        assertEquals("restored timer missing; schedules=${gateway.scheduled}, cancellations=${gateway.cancelled.size}", 1, machine.timers.value.size)
        gateway.scheduled.clear()

        machine.startTimer(500)
        assertTrue(pumpUntil { timerSchedule().type == AlarmManager.ELAPSED_REALTIME_WAKEUP && timerSchedule().triggerAt == elapsed + 500 })
        assertEquals(elapsed + 500, timerSchedule().triggerAt)
    }

    @Test fun `same boot wall shift and reboot fallback preserve mixed ordering`() {
        runBlocking { store.save(listOf(TimerState("legacy", 3_000, wall.nowMillis + 3_000))) }
        assertEquals(1, runBlocking { store.load() }.size)
        machine()
        reconcile("seeded legacy timer")
        assertEquals("restored timer missing; schedules=${gateway.scheduled}, cancellations=${gateway.cancelled.size}", 1, machine.timers.value.size)
        val id = machine.startTimer(60_000)
        assertTrue(pumpUntil { machine.timers.value.size == 2 })
        val monotonic = machine.timers.value.single { it.id == id }
        assertEquals(elapsed + 60_000, monotonic.endsAtElapsed)

        wall.nowMillis += 1_000 // a same-boot wall adjustment cannot move the monotonic deadline
        reconcile("same-boot wall adjustment")
        assertTrue("same-boot wall adjustment keeps the legacy timer first: ${diagnostics()}", pumpUntil { timerSchedule().type == AlarmManager.RTC_WAKEUP && timerSchedule().triggerAt == wall.nowMillis + 2_000 })

        boot = "boot-2"
        elapsed = 10L
        wall.nowMillis += 1_000 // legacy first (1 second), new timer now 59 seconds
        reconcile("reboot fallback")
        val rebootSchedules = gateway.scheduled.map { it.type to it.triggerAt }
        assertTrue("reboot must keep the legacy timer first: ${diagnostics()}", pumpUntil { timerSchedule().type == AlarmManager.RTC_WAKEUP && timerSchedule().triggerAt == wall.nowMillis + 1_000 })
        val newTimer = machine.timers.value.single { it.id == id }
        assertEquals("reboot subtracts downtime once: schedules at reconcile=$rebootSchedules", 59_000L, newTimer.remainingAtSync)
        assertTrue(monotonic.endsAtElapsed != null)
    }
}
