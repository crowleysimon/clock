package com.crowleysimon.clock.testing

import android.Manifest
import android.app.Activity
import android.app.Application
import android.os.SystemClock
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import org.robolectric.Shadows.shadowOf

/**
 * Sends a key press through the REAL `Activity.dispatchKeyEvent` path.
 *
 * Returns whether the ACTION_DOWN was consumed. The family's global keys
 * (Call, `*`, `#`) are consumed on their initial press so the platform never
 * acts on them; ignoring the result is allowed, but a test that *claims*
 * consumption must assert it.
 *
 * Do NOT read this as "the app handled it": `Activity.onKeyDown` reports
 * KEYCODE_BACK consumed for every activity (it starts key tracking), so Back's
 * value is always true whatever the app does. Back's consequence, not its
 * consumption, is what a test can assert.
 */
fun Activity.dispatchKey(keyCode: Int, repeatCount: Int = 0): Boolean {
    val consumed = dispatchKeyDown(keyCode, repeatCount)
    dispatchKeyUp(keyCode, repeatCount)
    return consumed
}

/**
 * One `ACTION_DOWN` of a held key, returning whether the app consumed it. The
 * single release that ends the hold is [dispatchKeyUp].
 */
fun Activity.dispatchKeyDown(keyCode: Int, repeatCount: Int): Boolean {
    val downTime = SystemClock.uptimeMillis()
    return dispatchKeyEvent(KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, keyCode, repeatCount))
}

/** The one `ACTION_UP` that ends a held key. */
fun Activity.dispatchKeyUp(keyCode: Int, repeatCount: Int) {
    val downTime = SystemClock.uptimeMillis()
    dispatchKeyEvent(KeyEvent(downTime, downTime, KeyEvent.ACTION_UP, keyCode, repeatCount))
}

/** The press must be consumed, so the platform does not act on it. */
fun assertConsumed(consumed: Boolean, what: String) {
    org.junit.Assert.assertTrue("$what must be consumed", consumed)
}

/**
 * A held key the way the platform delivers one: `DOWN(0), DOWN(1), …,
 * DOWN(repeats)`, then a **single** `UP(repeats)` — one event per frame, never
 * an `UP` between the repeats. (A press helper that sends down *and* up per call
 * would produce `DOWN(0),UP(0),DOWN(1),UP(1),…`, a burst no device emits.)
 *
 * [betweenEvents] runs after each event and stands in for the frame boundary a
 * real handset gives every repeat — without it the whole burst lands in one
 * frame and the focus system collapses it (each repeat reads the same stale
 * `selectedIndex`), which is not what a held key does on a device.
 */
fun Activity.dispatchHeldKey(keyCode: Int, repeats: Int = 3, betweenEvents: () -> Unit = {}) {
    dispatchKeyDown(keyCode, 0)
    betweenEvents()
    (1..repeats).forEach { repeatCount ->
        dispatchKeyDown(keyCode, repeatCount)
        betweenEvents()
    }
    dispatchKeyUp(keyCode, repeats)
    betweenEvents()
}

fun grantNotificationPermission() {
    val application = ApplicationProvider.getApplicationContext<Application>()
    shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
}
