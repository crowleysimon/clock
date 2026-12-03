package com.crowleysimon.clock.data

import java.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * The alarm store's face: flows for observing, clock-stamped writes
 * (createdAt survives re-saves, updatedAt refreshes every time). Callers
 * never touch the DAO directly.
 */
class AlarmRepository @Inject constructor(
    private val dao: AlarmDao,
    private val clock: Clock,
) {
    fun observeAll(): Flow<List<AlarmEntity>> = dao.observeAll()

    suspend fun findById(id: String): AlarmEntity? = dao.findById(id)

    suspend fun count(): Int = dao.count()

    /** Upserts; a zero createdAt means "new" and gets stamped from the clock. */
    suspend fun save(alarm: AlarmEntity) {
        dao.upsert(
            alarm.copy(
                createdAt = alarm.createdAt.takeIf { it != 0L } ?: clock.millis(),
                updatedAt = clock.millis(),
            ),
        )
    }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        findById(id)?.let { save(it.copy(enabled = enabled)) }
    }

    suspend fun delete(id: String) {
        dao.deleteById(id)
    }

    /** The current rows, ordered by fire time — one-shot reads for schedulers. */
    suspend fun snapshot(): List<AlarmEntity> = dao.observeAll().first()
}
