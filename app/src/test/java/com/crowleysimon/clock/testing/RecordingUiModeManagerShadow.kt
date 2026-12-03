package com.crowleysimon.clock.testing

import android.app.UiModeManager
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowUIModeManager

/**
 * Robolectric's [ShadowUIModeManager] keeps only the latest application night
 * mode, so a theme that is applied and then overwritten leaves no trace and a
 * config-change relaunch between the two is unobservable. This shadow records
 * every mode the app applies and announces real changes.
 *
 * The framework shadow is extended, not replaced: the real behaviour (the
 * stored mode, the assertions that read it) stays exactly as before, and only
 * the recording is added.
 */
@Implements(UiModeManager::class)
class RecordingUiModeManagerShadow : ShadowUIModeManager() {

    public override fun setApplicationNightMode(mode: Int) {
        val previous = applicationNightMode
        super.setApplicationNightMode(mode)
        applied += mode
        if (previous != mode) onApplicationNightModeChanged?.invoke()
    }

    companion object {
        /** Every mode the app has applied, in call order, for the running test. */
        val applied = mutableListOf<Int>()

        /**
         * Invoked when a call actually changes the mode. On a device that is a
         * configuration change that relaunches the activity; the test installs
         * its bounded relaunch model here.
         */
        var onApplicationNightModeChanged: (() -> Unit)? = null

        /** Forgets the recording and the model, so nothing leaks between tests. */
        fun clear() {
            applied.clear()
            onApplicationNightModeChanged = null
        }
    }
}
