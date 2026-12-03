package com.crowleysimon.clock.ui.nav

enum class HomeTab(val index: Int) {
    TIMERS(0),
    ALARMS(1),
    STOPWATCH(2),
    ;

    companion object {
        fun fromIndex(index: Int): HomeTab = entries.getOrElse(index) { TIMERS }
    }
}

sealed interface Screen {
    data object Home : Screen
    data object TimerEntry : Screen

    /** The alarms tab's `*` menu for one alarm (Edit / Delete). */
    data class AlarmMore(val alarmId: String) : Screen

    /** The alarm editor; null edits a NEW alarm (defaults 07:00 ONCE). */
    data class AlarmEdit(val alarmId: String?) : Screen

    /** Pushed from Home's `*` on every tab except the alarms tab's own menu. */
    data object Settings : Screen

    /** The read-only licences screen (Task 15, Browser family pattern). */
    data object Licences : Screen
}

/**
 * Stable key for per-entry saveable state (focus/selection memory). Two visits
 * to the same screen instance (same type and arguments) share state.
 */
fun Screen.saveKey(): String = when (this) {
    Screen.Home -> "home"
    Screen.TimerEntry -> "timer-entry"
    is Screen.AlarmMore -> "alarm-more:$alarmId"
    is Screen.AlarmEdit -> "alarm-edit:${alarmId ?: "new"}"
    Screen.Settings -> "settings"
    Screen.Licences -> "licences"
}
