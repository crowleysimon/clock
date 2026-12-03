package com.crowleysimon.clock.ui.screens.ringing

import android.view.KeyEvent

/** What a keypad event means while something rings (spec §4). */
enum class RingingAction { Snooze, Dismiss }

object RingingKeys {
    /**
     * The ringing screen's key map: an ALARM snoozes on Call and dismisses on
     * OK/Enter/Back (other keys inert); a TIMER dismisses on any key.
     */
    fun onKey(isAlarm: Boolean, keyCode: Int): RingingAction? = when {
        !isAlarm -> RingingAction.Dismiss
        keyCode == KeyEvent.KEYCODE_CALL -> RingingAction.Snooze
        keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_ENTER ||
            keyCode == KeyEvent.KEYCODE_BACK
        -> RingingAction.Dismiss

        else -> null
    }
}
