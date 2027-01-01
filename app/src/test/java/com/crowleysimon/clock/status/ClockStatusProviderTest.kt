package com.crowleysimon.clock.status

import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.content.pm.ProviderInfo
import android.database.ContentObserver
import android.net.Uri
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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ClockStatusProviderTest {

    private lateinit var context: Context
    private lateinit var provider: ClockStatusProvider

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        assertEquals("com.crowleysimon.clock.debug", context.packageName)
        println("S1_RUNTIME_PACKAGE_CONTROL=${context.packageName}")
        assertEquals("com.crowleysimon.clock.debug.status", debugAuthority())
        provider = Robolectric.buildContentProvider(ClockStatusProvider::class.java)
            .create(debugAuthority())
            .get()
        assertEquals("com.crowleysimon.clock.debug", provider.context?.packageName)
        ClockStatusStore(context).update(null)
    }

    @Test
    fun `debug identity is registered and queried through the real content resolver`() {
        val snapshot = knownSnapshot()
        ClockStatusStore(context).update(snapshot)
        val uri = debugContentUri()
        assertEquals("content://com.crowleysimon.clock.debug.status/summary", uri.toString())

        context.contentResolver.query(uri, FamilyStatusContract.Clock.PROJECTION, null, null, null)!!.use {
            val first = it.moveToFirst()
            println("S1_DEBUG_RESOLVER_QUERY uri=$uri count=${it.count} moveToFirst=$first")
            assertArrayEquals(FamilyStatusContract.Clock.PROJECTION, it.columnNames)
            assertEquals(1, it.count)
            assertTrue(first)
            assertEquals(snapshot.text, it.getString(0))
            assertEquals(snapshot.kind, it.getString(1))
            assertEquals(snapshot.targetEpochMs, it.getLong(2))
            assertEquals(snapshot.label, it.getString(3))
        }
    }

    @Test
    fun `release summary URI returns an empty cursor through the debug attached provider`() {
        ClockStatusStore(context).update(knownSnapshot())
        assertEquals("com.crowleysimon.clock.debug", provider.context?.packageName)

        provider.query(
            FamilyStatusContract.Clock.CONTENT_URI,
            FamilyStatusContract.Clock.PROJECTION,
            null,
            null,
            null,
        ).use {
            val first = it.moveToFirst()
            println(
                "S1_RELEASE_URI_THROUGH_DEBUG_PROVIDER " +
                    "uri=${FamilyStatusContract.Clock.CONTENT_URI} count=${it.count} moveToFirst=$first",
            )
            assertEquals("release authority must not match the debug provider", 0, it.count)
            assertFalse("release authority must not return a debug row", first)
        }
    }

    @Test
    fun `real release attachment preserves summary projection snapshot null MIME and read only behavior`() {
        val releaseApplicationInfo = ApplicationInfo(context.applicationInfo).apply {
            packageName = "com.crowleysimon.clock"
        }
        val releaseContext = object : ContextWrapper(context) {
            override fun getPackageName(): String = "com.crowleysimon.clock"

            override fun getApplicationInfo(): ApplicationInfo = releaseApplicationInfo
        }
        val releaseAuthority = "${releaseContext.packageName}.status"
        val releaseUri = Uri.parse("content://$releaseAuthority/${FamilyStatusContract.PATH_SUMMARY}")
        val releaseProvider = ClockStatusProvider()
        val providerInfo = ProviderInfo().apply {
            authority = releaseAuthority
            applicationInfo = releaseApplicationInfo
            exported = true
        }

        assertEquals("com.crowleysimon.clock.status", releaseAuthority)
        assertEquals("content://com.crowleysimon.clock.status/summary", releaseUri.toString())
        assertEquals(FamilyStatusContract.Clock.CONTENT_URI, releaseUri)
        releaseProvider.attachInfo(releaseContext, providerInfo)
        assertSame(releaseContext, releaseProvider.context)
        ShadowContentResolver.registerProviderInternal(releaseAuthority, releaseProvider)
        assertSame(releaseProvider, ShadowContentResolver.getProvider(releaseUri))
        println("S2_REAL_RELEASE_ATTACH_PACKAGE=${releaseProvider.context?.packageName} uri=$releaseUri")

        val snapshot = knownSnapshot()
        ClockStatusStore(context).update(snapshot)
        releaseContext.contentResolver.query(releaseUri, null, null, null, null)!!.use {
            assertArrayEquals(FamilyStatusContract.Clock.PROJECTION, it.columnNames)
            assertEquals(1, it.count)
            assertTrue(it.moveToFirst())
            assertEquals(snapshot.text, it.getString(0))
            assertEquals(snapshot.kind, it.getString(1))
            assertEquals(snapshot.targetEpochMs, it.getLong(2))
            assertEquals(snapshot.label, it.getString(3))
        }
        releaseContext.contentResolver.query(
            releaseUri,
            arrayOf("unknown_column"),
            null,
            null,
            null,
        )!!.use {
            assertTrue(it.moveToFirst())
            assertNull(it.getString(0))
        }
        assertEquals(
            "vnd.android.cursor.item/vnd.com.crowleysimon.clock.status.summary",
            releaseProvider.getType(releaseUri),
        )
        ClockStatusStore(context).update(null)
        releaseContext.contentResolver.query(releaseUri, null, null, null, null)!!.use {
            assertEquals(0, it.count)
            assertFalse(it.moveToFirst())
        }
        assertThrowsUnsupported {
            releaseProvider.insert(releaseUri, ContentValues())
        }
        assertThrowsUnsupported {
            releaseProvider.update(releaseUri, ContentValues(), null, null)
        }
        assertThrowsUnsupported {
            releaseProvider.delete(releaseUri, null, null)
        }
    }

    @Test
    fun `query returns empty cursor when no timer or alarm snapshot is stored`() {
        context.contentResolver.query(
            debugContentUri(),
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

            assertTrue(
                "the alarm snapshot is published: ${queryRow()} (alarms=${machine.alarms.value})",
                pumpUntil {
                    queryRow()?.let {
                        it.text == "Alarm 07:00" &&
                            it.kind == FamilyStatusContract.Clock.KIND_ALARM &&
                            it.targetEpochMs == ZonedDateTime.of(2026, 6, 15, 7, 0, 0, 0, zone)
                                .toInstant().toEpochMilli()
                    } == true
                },
            )

            // Start a 04:30 timer: timer takes priority over alarm.
            val timerId = machine.startTimer(4 * 60_000L + 30_000L)
            shadowOf(Looper.getMainLooper()).idle()

            // The provider follows the state machine and observer asynchronously.
            assertTrue(
                "the timer snapshot is published: ${queryRow()} (store=${statusStore.read()}, timers=${machine.timers.value})",
                pumpUntil {
                    queryRow()?.let {
                        it.text == "Timer 04:30" && it.kind == FamilyStatusContract.Clock.KIND_TIMER &&
                            it.targetEpochMs == startEpoch + 4 * 60_000L + 30_000L
                    } == true
                },
            )

            // Cancel timer: falls back to the enabled 07:00 alarm.
            machine.cancelTimer(timerId)
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue(
                "the alarm snapshot returns after timer cancellation: ${queryRow()}",
                pumpUntil {
                    queryRow()?.let {
                        it.text == "Alarm 07:00" && it.kind == FamilyStatusContract.Clock.KIND_ALARM
                    } == true
                },
            )

            // Delete alarm: snapshot clears and cursor is empty.
            machine.deleteAlarm(alarm.id)
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue("the snapshot clears: ${queryRow()}", pumpUntil { queryRow() == null })
            assertTrue(
                "Expected ContentObserver notifications",
                pumpUntil { notifications.get() >= 4 },
            )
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

    private fun debugAuthority(): String = "${context.packageName}.status"

    private fun debugContentUri(): Uri =
        Uri.parse("content://${debugAuthority()}/${FamilyStatusContract.PATH_SUMMARY}")

    private fun knownSnapshot(): ClockStatusSnapshot =
        ClockStatusSnapshot(
            text = "Timer 02:00",
            kind = FamilyStatusContract.Clock.KIND_TIMER,
            targetEpochMs = 42_000L,
            label = "kitchen",
        )

    private fun queryRow(): ClockStatusSnapshot? =
        context.contentResolver.query(
            debugContentUri(),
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

    private fun pumpUntil(condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        return condition()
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
