package com.crowleysimon.clock.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.testing.MutableClock
import java.util.concurrent.Executor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Room alarm store: ordering (hour, minute), find/delete/count, upsert
 * replacement, and the repository's clock-stamped timestamps + enable toggle.
 */
@RunWith(RobolectricTestRunner::class)
class AlarmDaoTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = MutableClock(nowMillis = 5_000)
    private lateinit var database: ClockDatabase

    @Before
    fun setUp() {
        val direct: Executor = Executor { it.run() }
        database = Room.inMemoryDatabaseBuilder(context, ClockDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(direct)
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private val dao get() = database.alarmDao()
    private val repository by lazy { AlarmRepository(dao, clock) }

    private fun alarm(
        id: String,
        hour: Int,
        minute: Int,
        repeat: Repeat = Repeat.ONCE,
        enabled: Boolean = true,
        createdAt: Long = 0L,
    ) = AlarmEntity(
        id = id,
        hour = hour,
        minute = minute,
        repeat = repeat.name,
        enabled = enabled,
        createdAt = createdAt,
        updatedAt = 0L,
    )

    @Test
    fun `rows come back ordered by hour then minute`() = runTest {
        dao.upsert(alarm("a", 9, 0))
        dao.upsert(alarm("b", 7, 30))
        dao.upsert(alarm("c", 7, 5))

        val rows = dao.observeAll().first()

        assertEquals(listOf("c", "b", "a"), rows.map { it.id })
    }

    @Test
    fun `findById finds a stored alarm and null for an unknown id`() = runTest {
        dao.upsert(alarm("a", 7, 30))

        assertEquals(7, dao.findById("a")?.hour)
        assertNull(dao.findById("missing"))
    }

    @Test
    fun `deleteById removes the row and count follows`() = runTest {
        dao.upsert(alarm("a", 7, 30))
        dao.upsert(alarm("b", 9, 0))
        assertEquals(2, dao.count())

        dao.deleteById("a")

        assertEquals(1, dao.count())
        assertEquals(listOf("b"), dao.observeAll().first().map { it.id })
    }

    @Test
    fun `upserting the same id replaces the row`() = runTest {
        dao.upsert(alarm("a", 7, 30, Repeat.ONCE))

        dao.upsert(alarm("a", 8, 15, Repeat.DAILY))

        assertEquals(1, dao.count())
        val row = dao.findById("a")!!
        assertEquals(8, row.hour)
        assertEquals(15, row.minute)
        assertEquals(Repeat.DAILY.name, row.repeat)
    }

    @Test
    fun `the repository stamps createdAt on first save and updatedAt on every save`() = runTest {
        repository.save(alarm("a", 7, 30))
        val first = dao.findById("a")!!
        assertEquals(5_000L, first.createdAt)
        assertEquals(5_000L, first.updatedAt)

        clock.nowMillis = 9_000
        repository.save(first.copy(hour = 8))

        val second = dao.findById("a")!!
        assertEquals("createdAt is stable across re-saves", 5_000L, second.createdAt)
        assertEquals(9_000L, second.updatedAt)
        assertEquals(8, second.hour)
    }

    @Test
    fun `setEnabled flips a copy in place`() = runTest {
        repository.save(alarm("a", 7, 30))
        clock.nowMillis = 7_000

        repository.setEnabled("a", enabled = false)

        val row = dao.findById("a")!!
        assertEquals(false, row.enabled)
        assertEquals(7_000L, row.updatedAt)
    }

    @Test
    fun `setEnabled on an unknown alarm is a no-op`() = runTest {
        repository.setEnabled("missing", enabled = false)

        assertEquals(0, dao.count())
    }
}
