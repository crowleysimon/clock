package com.crowleysimon.clock.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.crowleysimon.clock.timer.TimerStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** The running-timer store: its own DataStore file, separate from settings. */
@Module
@InstallIn(SingletonComponent::class)
object TimerModule {
    @Provides
    @Singleton
    fun timerStore(@ApplicationContext context: Context): TimerStore {
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create {
            context.filesDir.resolve("timers.preferences_pb")
        }
        return TimerStore(dataStore)
    }
}
