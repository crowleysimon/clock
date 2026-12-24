package com.crowleysimon.clock.service

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.MutableClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class AlarmPendingIdentityTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(AlarmManager::class.java)
    private lateinit var scheduler: AlarmScheduler

    @Before fun setUp() {
        org.robolectric.shadows.ShadowAlarmManager.reset()
        scheduler = AlarmScheduler(
            context, manager, AlarmRepository(FakeAlarmDao(), MutableClock(100_000)), MutableClock(100_000),
        )
    }

    @Test
    fun `deliberate hash collisions keep distinct pending identities and cancellation`() {
        assertEquals("test precondition", "FB".hashCode(), "Ea".hashCode())
        val first = AlarmEntity("FB", 7, 30, Repeat.DAILY.name, true, 0, 0)
        val second = AlarmEntity("Ea", 8, 30, Repeat.DAILY.name, true, 0, 0)

        scheduler.apply("FB", first, null, null)
        scheduler.apply("Ea", second, null, null)
        val records = shadowOf(manager).scheduledAlarms
        assertEquals(2, records.size)
        val byId = records.associate {
            shadowOf(it.operation).savedIntent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID) to it
        }
        assertNotEquals(
            shadowOf(byId.getValue("FB").operation).savedIntent.data,
            shadowOf(byId.getValue("Ea").operation).savedIntent.data,
        )

        scheduler.cancel("FB")
        assertEquals("Ea", shadowOf(manager).scheduledAlarms.single().operation.let {
            shadowOf(it).savedIntent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID)
        })
        scheduler.cancel("Ea")
        assertTrue(shadowOf(manager).scheduledAlarms.isEmpty())
    }
}
