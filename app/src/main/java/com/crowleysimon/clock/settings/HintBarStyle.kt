package com.crowleysimon.clock.settings

import com.crowleysimon.family.ui.components.FamilyHintBarStyle

enum class HintBarStyle {
    DEFAULT,
    COMPACT,
    OFF,
}

fun HintBarStyle.toFamily(): FamilyHintBarStyle = when (this) {
    HintBarStyle.DEFAULT -> FamilyHintBarStyle.DEFAULT
    HintBarStyle.COMPACT -> FamilyHintBarStyle.COMPACT
    HintBarStyle.OFF -> FamilyHintBarStyle.OFF
}

fun FamilyHintBarStyle.toLocal(): HintBarStyle = when (this) {
    FamilyHintBarStyle.DEFAULT -> HintBarStyle.DEFAULT
    FamilyHintBarStyle.COMPACT -> HintBarStyle.COMPACT
    FamilyHintBarStyle.OFF -> HintBarStyle.OFF
}
