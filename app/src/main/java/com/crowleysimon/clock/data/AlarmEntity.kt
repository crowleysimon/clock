package com.crowleysimon.clock.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One alarm. `id` is a fresh UUID per alarm — alarms are unique entities, not
 * dedupe-by-value rows (two 07:30 alarms may coexist). `repeat` stores
 * [com.crowleysimon.clock.alarm.Repeat.name].
 */
@Entity(tableName = "alarms", indices = [Index("enabled")])
data class AlarmEntity(
    @PrimaryKey val id: String,
    val hour: Int,
    val minute: Int,
    val repeat: String,
    val enabled: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)
