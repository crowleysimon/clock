package com.crowleysimon.clock.ui.nav

import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import javax.inject.Inject

class Navigator @Inject constructor() {
    private val stack: SnapshotStateList<Screen> = mutableStateListOf(Screen.Home)

    var activeTab: HomeTab by mutableStateOf(HomeTab.TIMERS)
        private set

    /** Called for each screen removed by [pop] or [popToRoot]. */
    var onPop: ((Screen) -> Unit)? = null

    val current: Screen get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    fun selectTab(tab: HomeTab) {
        activeTab = tab
    }

    fun push(screen: Screen) {
        stack.add(screen)
    }

    fun pop(): Boolean {
        if (stack.size <= 1) return false
        val popped = stack.removeAt(stack.lastIndex)
        onPop?.invoke(popped)
        return true
    }

    fun replaceTop(screen: Screen) {
        stack[stack.lastIndex] = screen
    }

    fun popToRoot() {
        while (stack.size > 1) {
            val popped = stack.removeAt(stack.lastIndex)
            onPop?.invoke(popped)
        }
    }

    fun saveState(outState: Bundle) {
        outState.putParcelableArrayList(
            KEY_ENTRIES,
            ArrayList(stack.map(::screenBundle)),
        )
        outState.putInt(KEY_HOME_TAB, activeTab.index)
    }

    fun restoreState(savedState: Bundle?) {
        if (savedState == null) return
        val entries = savedState.getParcelableArrayList(KEY_ENTRIES, Bundle::class.java)
            ?: return
        if (entries.isEmpty()) return
        val screens = entries.map { it.toScreen() ?: return }
        if (screens.first() != Screen.Home) return
        stack.clear()
        stack.addAll(screens)
        activeTab = HomeTab.fromIndex(savedState.getInt(KEY_HOME_TAB, HomeTab.TIMERS.index))
    }

    private fun screenBundle(screen: Screen): Bundle = Bundle().apply {
        when (screen) {
            Screen.Home -> putString(KEY_TYPE, TYPE_HOME)
            Screen.TimerEntry -> putString(KEY_TYPE, TYPE_TIMER_ENTRY)
            is Screen.AlarmMore -> {
                putString(KEY_TYPE, TYPE_ALARM_MORE)
                putString(KEY_ALARM_ID, screen.alarmId)
            }
            is Screen.AlarmEdit -> {
                putString(KEY_TYPE, TYPE_ALARM_EDIT)
                if (screen.alarmId != null) putString(KEY_ALARM_ID, screen.alarmId)
            }
            Screen.Settings -> putString(KEY_TYPE, TYPE_SETTINGS)
            Screen.Licences -> putString(KEY_TYPE, TYPE_LICENCES)
        }
    }

    private fun Bundle.toScreen(): Screen? = when (getString(KEY_TYPE)) {
        TYPE_HOME -> Screen.Home
        TYPE_TIMER_ENTRY -> Screen.TimerEntry
        TYPE_ALARM_MORE -> getString(KEY_ALARM_ID)?.let(Screen::AlarmMore)
        TYPE_ALARM_EDIT -> Screen.AlarmEdit(getString(KEY_ALARM_ID))
        TYPE_SETTINGS -> Screen.Settings
        TYPE_LICENCES -> Screen.Licences
        else -> null
    }

    private companion object {
        const val KEY_ENTRIES = "clock.nav.entries"
        const val KEY_HOME_TAB = "clock.nav.home_tab"
        const val KEY_TYPE = "type"
        const val KEY_ALARM_ID = "alarmId"
        const val TYPE_HOME = "home"
        const val TYPE_TIMER_ENTRY = "timer_entry"
        const val TYPE_ALARM_MORE = "alarm_more"
        const val TYPE_ALARM_EDIT = "alarm_edit"
        const val TYPE_SETTINGS = "settings"
        const val TYPE_LICENCES = "licences"
    }
}
