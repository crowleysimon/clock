package com.crowleysimon.clock.status

import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.family.ui.status.FamilyStatusContract
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ClockStatusProviderTest {

    private lateinit var context: Context
    private lateinit var provider: ClockStatusProvider

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        provider = Robolectric.buildContentProvider(ClockStatusProvider::class.java)
            .create(FamilyStatusContract.Clock.AUTHORITY)
            .get()
        ClockStatusStore(context).update(null)
    }

    @Test
    fun `query returns empty cursor when no timer or alarm snapshot is stored`() {
        context.contentResolver.query(
            FamilyStatusContract.Clock.CONTENT_URI,
            FamilyStatusContract.Clock.PROJECTION,
            null,
            null,
            null,
        )!!.use { cursor ->
            assertEquals(0, cursor.count)
            assertFalse(cursor.moveToFirst())
        }
    }

    @Test
    fun `state machine updates provider with active timer over alarm then falls back then clears`() {
        val zone = ZoneId.of("UTC")
        val startEpoch = ZonedDateTime.of(2026, 6, 15, 6, 0, 0, 0, zone).toInstant().toEpochMilli()
        val clock = MutableClock(nowMillis = startEpoch, zone = zone)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val dao = FakeAlarmDao()
        val repo = AlarmRepository(dao, clock)
        val statusStore = ClockStatusStore(context)
        val machine = ClockStateMachine(
            scope = scope,
            clock = clock,
            ringer = FakeRinger(),
            tickIntervalMs = 60_000,
            alarmRepository = repo,
            statusStore = statusStore,
        )

        val notifications = AtomicInteger(0)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                notifications.incrementAndGet()
            }
        }
        context.contentResolver.registerContentObserver(
            FamilyStatusContract.Clock.CONTENT_URI,
            true,
            observer,
        )

        try {
            // Save an enabled 07:00 alarm.
            val alarm = AlarmEntity(
                id = "a1",
                hour = 7,
                minute = 0,
                repeat = Repeat.ONCE.name,
                enabled = true,
                createdAt = startEpoch,
                updatedAt = startEpoch,
            )
            machine.saveAlarm(alarm)
            shadowOf(Looper.getMainLooper()).idle()

            queryRow().let { row ->
                assertEquals("Alarm 07:00", row?.text)
                assertEquals(FamilyStatusContract.Clock.KIND_ALARM, row?.kind)
                assertEquals(
                    ZonedDateTime.of(2026, 6, 15, 7, 0, 0, 0, zone).toInstant().toEpochMilli(),
                    row?.targetEpochMs,
                )
            }

            // Start a 04:30 timer: timer takes priority over alarm.
            val timerId = machine.startTimer(4 * 60_000L + 30_000L)
            shadowOf(Looper.getMainLooper()).idle()

            queryRow().let { row ->
                assertEquals("Timer 04:30", row?.text)
                assertEquals(FamilyStatusContract.Clock.KIND_TIMER, row?.kind)
                assertEquals(startEpoch + 4 * 60_000L + 30_000L, row?.targetEpochMs)
            }

            // Cancel timer: falls back to the enabled 07:00 alarm.
            machine.cancelTimer(timerId)
            shadowOf(Looper.getMainLooper()).idle()

            queryRow().let { row ->
                assertEquals("Alarm 07:00", row?.text)
                assertEquals(FamilyStatusContract.Clock.KIND_ALARM, row?.kind)
            }

            // Delete alarm: snapshot clears and cursor is empty.
            machine.deleteAlarm(alarm.id)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(null, queryRow())
            assertTrue("Expected ContentObserver notifications", notifications.get() >= 4)
        } finally {
            context.contentResolver.unregisterContentObserver(observer)
            scope.cancel()
        }
    }

    @Test
    fun `provider is strictly read-only`() {
        assertThrowsUnsupported {
            provider.insert(FamilyStatusContract.Clock.CONTENT_URI, ContentValues())
        }
        assertThrowsUnsupported {
            provider.update(FamilyStatusContract.Clock.CONTENT_URI, ContentValues(), null, null)
        }
        assertThrowsUnsupported {
            provider.delete(FamilyStatusContract.Clock.CONTENT_URI, null, null)
        }
    }

    private fun queryRow(): ClockStatusSnapshot? =
        context.contentResolver.query(
            FamilyStatusContract.Clock.CONTENT_URI,
            FamilyStatusContract.Clock.PROJECTION,
            null,
            null,
            null,
        )!!.use { cursor ->
            if (!cursor.moveToFirst()) return null
            ClockStatusSnapshot(
                text = cursor.getString(cursor.getColumnIndexOrThrow(FamilyStatusContract.COL_TEXT)),
                kind = cursor.getString(cursor.getColumnIndexOrThrow(FamilyStatusContract.Clock.COL_KIND)),
                targetEpochMs = cursor.getLong(
                    cursor.getColumnIndexOrThrow(FamilyStatusContract.Clock.COL_TARGET_EPOCH_MS),
                ),
                label = cursor.getString(cursor.getColumnIndexOrThrow(FamilyStatusContract.Clock.COL_LABEL)),
            )
        }

    private fun assertThrowsUnsupported(block: () -> Unit) {
        try {
            block()
            fail("Expected UnsupportedOperationException")
        } catch (_: UnsupportedOperationException) {
            // expected
        }
    }
}
