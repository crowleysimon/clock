package com.crowleysimon.clock.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.crowleysimon.family.ui.prefs.FamilyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * The one settings store. One Flow + one setter per key; defaults live here in
 * the companion. Theme and hint bar style follow [familyPreferences] when no
 * local override is saved, falling back to [ThemeMode.SYSTEM] and
 * [HintBarStyle.DEFAULT] when Settings is not installed. Constructor-testable;
 * no Android Context.
 */
class SettingsStore(
    private val prefs: DataStore<Preferences>,
    familyPreferences: Flow<FamilyPreferences?> = flowOf(null),
) {

    val hintBarStyleOverride: Flow<HintBarStyle?> =
        prefs.data.map { prefs ->
            prefs[HINT_BAR_STYLE_KEY]?.let { stored ->
                HintBarStyle.entries.firstOrNull { it.name == stored }
            }
        }

    val hintBarStyle: Flow<HintBarStyle> =
        combine(hintBarStyleOverride, familyPreferences) { local, family ->
            local ?: family?.hintBarStyle?.toLocal() ?: HintBarStyle.DEFAULT
        }.distinctUntilChanged()

    suspend fun setHintBarStyle(style: HintBarStyle) {
        prefs.edit { it[HINT_BAR_STYLE_KEY] = style.name }
    }

    suspend fun clearHintBarStyleOverride() {
        prefs.edit { it.remove(HINT_BAR_STYLE_KEY) }
    }

    val themeModeOverride: Flow<ThemeMode?> =
        prefs.data.map { prefs ->
            prefs[THEME_MODE_KEY]?.let { stored ->
                ThemeMode.entries.firstOrNull { it.name == stored }
            }
        }

    val themeMode: Flow<ThemeMode> =
        combine(themeModeOverride, familyPreferences) { local, family ->
            local ?: family?.themeMode?.toLocal() ?: ThemeMode.SYSTEM
        }.distinctUntilChanged()

    suspend fun setThemeMode(mode: ThemeMode) {
        prefs.edit { it[THEME_MODE_KEY] = mode.name }
    }

    suspend fun clearThemeModeOverride() {
        prefs.edit { it.remove(THEME_MODE_KEY) }
    }

    suspend fun clearAppearanceOverrides() {
        prefs.edit {
            it.remove(THEME_MODE_KEY)
            it.remove(HINT_BAR_STYLE_KEY)
        }
    }

    val snoozeMinutes: Flow<Long> =
        prefs.data.map { prefs ->
            prefs[SNOOZE_MINUTES_KEY]?.takeIf { it > 0 } ?: DEFAULT_SNOOZE_MINUTES
        }

    suspend fun setSnoozeMinutes(minutes: Long) {
        prefs.edit { it[SNOOZE_MINUTES_KEY] = minutes }
    }

    companion object {
        val HINT_BAR_STYLE_KEY = stringPreferencesKey("hint_bar_style")
        val THEME_MODE_KEY = stringPreferencesKey("theme_mode")
        val SNOOZE_MINUTES_KEY = longPreferencesKey("snooze_minutes")

        /** The spec's snooze default (§6: re-schedules +5 min). */
        const val DEFAULT_SNOOZE_MINUTES = 5L
    }
}
