package com.crowleysimon.clock.ui.nav

enum class HardwareKey { Call, Star, Pound }

class AppController(
    private val navigator: Navigator,
) {
    var hardwareShortcutsEnabled: Boolean = true
    private var keyOverrideOwner: Any? = null
    private var keyOverride: ((HardwareKey) -> Boolean)? = null

    /** Screen-level Pound override (Clock has no player toggle); true consumes. */
    var poundHandler: (() -> Boolean)? = null

    /**
     * Screen-level D-pad override for screens that must own D-pad themselves
     * (e.g. a WebView-like surface). Return true to consume; when absent or
     * false the event falls through to the Compose focus system.
     */
    var dpadHandler: ((keyCode: Int, firstPress: Boolean) -> Boolean)? = null

    fun setKeyOverride(owner: Any, handler: (HardwareKey) -> Boolean) {
        keyOverrideOwner = owner
        keyOverride = handler
    }

    fun clearKeyOverride(owner: Any) {
        if (keyOverrideOwner === owner) {
            keyOverrideOwner = null
            keyOverride = null
        }
    }

    fun handleKey(key: HardwareKey): Boolean {
        if (!hardwareShortcutsEnabled) return false
        if (keyOverride?.invoke(key) == true) return true

        // Per-screen defaults: Home's Call opens the timer entry and `*` the
        // settings (spec §4, Wave 3); the alarms tab registers its own override
        // while composed (Call → new alarm, `*` → More) which runs first.
        return when (val screen = navigator.current) {
            Screen.Home -> when (key) {
                HardwareKey.Call -> {
                    navigator.push(Screen.TimerEntry)
                    true
                }

                HardwareKey.Star -> {
                    navigator.push(Screen.Settings)
                    true
                }

                else -> false
            }

            else -> false
        }
    }
}
