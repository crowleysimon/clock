package com.crowleysimon.clock.ui.screens.ringing

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** §4's ringing key map: alarm — Call snoozes, OK/Back dismiss; timer — any key dismisses. */
class RingingKeysTest {
    @Test
    fun `an alarm snoozes on Call`() {
        assertEquals(RingingAction.Snooze, RingingKeys.onKey(isAlarm = true, keyCode = KeyEvent.KEYCODE_CALL))
    }

    @Test
    fun `an alarm dismisses on OK, Enter and Back`() {
        assertEquals(RingingAction.Dismiss, RingingKeys.onKey(true, KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(RingingAction.Dismiss, RingingKeys.onKey(true, KeyEvent.KEYCODE_ENTER))
        assertEquals(RingingAction.Dismiss, RingingKeys.onKey(true, KeyEvent.KEYCODE_BACK))
    }

    @Test
    fun `unmapped keys do nothing on an alarm`() {
        assertNull(RingingKeys.onKey(true, KeyEvent.KEYCODE_DPAD_UP))
        assertNull(RingingKeys.onKey(true, KeyEvent.KEYCODE_DPAD_LEFT))
    }

    @Test
    fun `any key dismisses a ringing timer`() {
        assertEquals(RingingAction.Dismiss, RingingKeys.onKey(false, KeyEvent.KEYCODE_CALL))
        assertEquals(RingingAction.Dismiss, RingingKeys.onKey(false, KeyEvent.KEYCODE_BACK))
        assertEquals(RingingAction.Dismiss, RingingKeys.onKey(false, KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(RingingAction.Dismiss, RingingKeys.onKey(false, KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(RingingAction.Dismiss, RingingKeys.onKey(false, KeyEvent.KEYCODE_0))
    }
}
