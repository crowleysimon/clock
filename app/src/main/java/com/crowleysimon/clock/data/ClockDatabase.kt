package com.crowleysimon.clock.data

import androidx.room.Database
import androidx.room.RoomDatabase

/** The clock's only database (v1); migrations arrive with the first bump. */
@Database(entities = [AlarmEntity::class], version = 1, exportSchema = false)
abstract class ClockDatabase : RoomDatabase() {
    abstract fun alarmDao(): AlarmDao
}
