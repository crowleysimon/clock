package com.crowleysimon.clock

import org.junit.Assert.assertEquals
import org.junit.Test

/** Build smoke test: proves the unit-test rig runs (Robolectric pins sdk 34). */
class SmokeTest {
    @Test
    fun smoke() {
        assertEquals(4, 2 + 2)
    }
}
