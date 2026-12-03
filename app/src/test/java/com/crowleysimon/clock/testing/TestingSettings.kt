package com.crowleysimon.clock.testing

import android.content.Context
import com.crowleysimon.clock.settings.SettingsStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.util.UUID
import kotlinx.coroutines.CoroutineScope

/**
 * A real SettingsStore over a unique throwaway file (compose/Robolectric tests
 * can exercise actual setting round-trips). Cancel the scope after the test.
 */
fun testSettingsStore(context: Context, scope: CoroutineScope): SettingsStore =
    SettingsStore(
        PreferenceDataStoreFactory.create(scope = scope) {
            context.cacheDir.resolve("test-settings-${UUID.randomUUID()}.preferences_pb")
        },
    )
