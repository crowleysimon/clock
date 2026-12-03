package com.crowleysimon.clock.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.crowleysimon.clock.settings.SettingsStore
import com.crowleysimon.family.ui.prefs.FamilyPreferencesClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SettingsModule {
    @Provides
    @Singleton
    fun settingsStore(@ApplicationContext context: Context): SettingsStore {
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create {
            context.filesDir.resolve("settings.preferences_pb")
        }
        return SettingsStore(
            prefs = dataStore,
            familyPreferences = FamilyPreferencesClient.observe(context),
        )
    }
}
