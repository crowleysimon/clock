package com.crowleysimon.clock.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.crowleysimon.family.ui.theme.FamilyAccent
import com.crowleysimon.family.ui.theme.FamilyTheme

val ClockAccent = FamilyAccent(
    lightPrimary = Color(0xFFD04E1A),
    lightOnPrimary = Color(0xFFFFFFFF),
    lightPrimaryContainer = Color(0xFFFCEEE7),
    lightOnPrimaryContainer = Color(0xFF5A1D04),
    darkPrimary = Color(0xFFFF8547),
    darkOnPrimary = Color(0xFF140903),
    darkPrimaryContainer = Color(0xFF2A1910),
    darkOnPrimaryContainer = Color(0xFFFFD6C2),
)

@Composable
fun ClockTheme(content: @Composable () -> Unit) {
    FamilyTheme(
        accent = ClockAccent,
        content = content,
    )
}
