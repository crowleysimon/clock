package com.crowleysimon.clock.settings

import java.nio.file.Files
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The snooze length + hint bar settings persist through the one store. */
class SettingsStoreTest {
    private fun storeIn(dir: File, scope: CoroutineScope): SettingsStore =
        SettingsStore(
            PreferenceDataStoreFactory.create(scope = scope) {
                dir.resolve("settings-${System.nanoTime()}.preferences_pb")
            },
        )

    @Test
    fun `snooze minutes default to 5 and persist a change`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dir = Files.createTempDirectory("clock-settings").toFile()
        try {
            val store = storeIn(dir, scope)
            assertEquals(SettingsStore.DEFAULT_SNOOZE_MINUTES, store.snoozeMinutes.first())

            store.setSnoozeMinutes(15L)

            assertEquals(15L, store.snoozeMinutes.first())
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `hint bar style round-trips`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dir = Files.createTempDirectory("clock-settings").toFile()
        try {
            val store = storeIn(dir, scope)
            assertEquals(HintBarStyle.DEFAULT, store.hintBarStyle.first())

            store.setHintBarStyle(HintBarStyle.COMPACT)

            assertEquals(HintBarStyle.COMPACT, store.hintBarStyle.first())
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `theme mode defaults to system and round-trips`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dir = Files.createTempDirectory("clock-settings").toFile()
        try {
            val store = storeIn(dir, scope)
            assertEquals(ThemeMode.SYSTEM, store.themeMode.first())

            store.setThemeMode(ThemeMode.DARK)

            assertEquals(ThemeMode.DARK, store.themeMode.first())
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }
}
