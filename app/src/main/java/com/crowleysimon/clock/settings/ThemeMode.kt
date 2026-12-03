package com.crowleysimon.clock.settings

import android.app.UiModeManager
import com.crowleysimon.family.ui.prefs.FamilyThemeMode

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    fun next(): ThemeMode = when (this) {
        SYSTEM -> LIGHT
        LIGHT -> DARK
        DARK -> SYSTEM
    }

    fun toUiNightMode(): Int = when (this) {
        SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
        LIGHT -> UiModeManager.MODE_NIGHT_NO
        DARK -> UiModeManager.MODE_NIGHT_YES
    }
}

fun FamilyThemeMode.toLocal(): ThemeMode = when (this) {
    FamilyThemeMode.SYSTEM -> ThemeMode.SYSTEM
    FamilyThemeMode.LIGHT -> ThemeMode.LIGHT
    FamilyThemeMode.DARK -> ThemeMode.DARK
}
