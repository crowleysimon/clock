package com.crowleysimon.clock.testing

import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Hand-written in-memory AlarmDao for machine/repository harnesses: same
 * contract as the Room DAO (ordered by hour, minute), no database needed.
 */
class FakeAlarmDao : AlarmDao {
    val rows = MutableStateFlow<List<AlarmEntity>>(emptyList())

    override suspend fun upsert(alarm: AlarmEntity) {
        rows.update { current -> current.filterNot { it.id == alarm.id } + alarm }
    }

    override fun observeAll(): Flow<List<AlarmEntity>> =
        rows.map { current -> current.sortedWith(compareBy({ it.hour }, { it.minute })) }

    override suspend fun findById(id: String): AlarmEntity? =
        rows.value.firstOrNull { it.id == id }

    override suspend fun deleteById(id: String) {
        rows.update { current -> current.filterNot { it.id == id } }
    }

    override suspend fun count(): Int = rows.value.size
}
