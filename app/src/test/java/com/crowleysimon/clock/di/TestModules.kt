package com.crowleysimon.clock.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import dagger.hilt.android.qualifiers.ApplicationContext
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.data.ClockDatabase
import com.crowleysimon.clock.settings.SettingsStore
import com.crowleysimon.clock.testing.testSettingsStore
import com.crowleysimon.clock.timer.TimerStore
import dagger.Module
import dagger.Provides
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import java.time.Clock
import java.util.UUID
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** In-memory Room stand-in so flow tests never touch the real file. */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [DatabaseModule::class])
object TestDatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): ClockDatabase =
        Room.inMemoryDatabaseBuilder(context, ClockDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    @Provides
    fun alarmDao(database: ClockDatabase): AlarmDao = database.alarmDao()

    @Provides
    @Singleton
    fun alarmRepository(dao: AlarmDao, clock: Clock): AlarmRepository = AlarmRepository(dao, clock)
}

/** A unique throwaway settings file per graph (Robolectric re-creates it per test). */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [SettingsModule::class])
object TestSettingsModule {
    @Provides
    @Singleton
    fun settingsStore(@ApplicationContext context: Context): SettingsStore =
        testSettingsStore(context, CoroutineScope(SupervisorJob() + Dispatchers.IO))
}

/** A unique throwaway timer file per graph. */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [TimerModule::class])
object TestTimerModule {
    @Provides
    @Singleton
    fun timerStore(@ApplicationContext context: Context): TimerStore {
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        ) {
            context.cacheDir.resolve("test-timers-${UUID.randomUUID()}.preferences_pb")
        }
        return TimerStore(dataStore)
    }
}
