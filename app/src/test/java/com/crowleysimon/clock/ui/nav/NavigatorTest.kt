package com.crowleysimon.clock.ui.nav

import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NavigatorTest {
    @Test
    fun saveAndRestoreRoundTripsFullBackStack() {
        val original = Navigator()
        original.selectTab(HomeTab.ALARMS)
        original.push(Screen.TimerEntry)
        original.push(Screen.AlarmMore("alarm-1"))
        original.push(Screen.AlarmEdit(null))
        original.push(Screen.AlarmEdit("alarm-1"))
        original.push(Screen.Settings)
        original.push(Screen.Licences)

        val bundle = Bundle()
        original.saveState(bundle)

        val restored = Navigator()
        restored.restoreState(bundle)

        assertEquals(HomeTab.ALARMS, restored.activeTab)
        assertEquals(Screen.Licences, restored.current)
        assertTrue(restored.pop())
        assertEquals(Screen.Settings, restored.current)
        assertTrue(restored.pop())
        assertEquals(Screen.AlarmEdit("alarm-1"), restored.current)
        assertTrue(restored.pop())
        assertEquals(Screen.AlarmEdit(null), restored.current)
        assertTrue(restored.pop())
        assertEquals(Screen.AlarmMore("alarm-1"), restored.current)
        assertTrue(restored.pop())
        assertEquals(Screen.TimerEntry, restored.current)
        assertTrue(restored.pop())
        assertEquals(Screen.Home, restored.current)
        assertFalse(restored.canGoBack)
    }

    @Test
    fun malformedBundleLeavesNavigatorAtHome() {
        val bad = Bundle().apply {
            putParcelableArrayList(
                "clock.nav.entries",
                arrayListOf(Bundle().apply { putString("type", "settings") }),
            )
        }
        val restored = Navigator()
        restored.restoreState(bad)

        assertEquals(Screen.Home, restored.current)
        assertFalse(restored.canGoBack)
    }
}
