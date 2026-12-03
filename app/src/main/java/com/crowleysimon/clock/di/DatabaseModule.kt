package com.crowleysimon.clock.di

import android.content.Context
import androidx.room.Room
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.data.ClockDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

/** The Room alarm store (the app's source of truth for alarms). */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): ClockDatabase =
        Room.databaseBuilder(context, ClockDatabase::class.java, "clock.db").build()

    @Provides
    fun alarmDao(database: ClockDatabase): AlarmDao = database.alarmDao()

    @Provides
    @Singleton
    fun alarmRepository(dao: AlarmDao, clock: Clock): AlarmRepository = AlarmRepository(dao, clock)
}
