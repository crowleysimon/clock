package com.crowleysimon.clock.ui.components

import androidx.compose.ui.input.key.Key
import com.crowleysimon.family.ui.input.isActionKey
import com.crowleysimon.family.ui.input.isInitialPress
import com.crowleysimon.family.ui.input.numberShortcut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The key-repeat rule, tested exhaustively.
 *
 * These are pure predicates, and deliberately so. The Compose test API cannot
 * inject a held key: `performKeyInput`'s `pressKey` and `keyDown` both send
 * `repeatCount = 0`, there is no repeat overload, and no Android key-injection
 * scope ships in the artifact. That gap is why no app in this family had a
 * test for the rule and seven of them shipped unguarded action keys.
 *
 * So the decision is a function and the function is tested at every value that
 * matters. The end-to-end proof that a real held key is re-delivered as KeyDown
 * belongs to the manual device checklist, not to this file.
 */
@RunWith(RobolectricTestRunner::class)
class KeyRepeatTest {
    @Test
    fun `the first press is the initial one`() {
        assertTrue(isInitialPress(0))
    }

    @Test
    fun `every repeat count is not the initial press`() {
        for (repeat in 1..64) {
            assertFalse("repeatCount=$repeat must not be an initial press", isInitialPress(repeat))
        }
    }

    @Test
    fun `OK Enter and Call are action keys`() {
        assertTrue(isActionKey(Key.DirectionCenter))
        assertTrue(isActionKey(Key.Enter))
        assertTrue(isActionKey(Key.Call))
    }

    @Test
    fun `directions are not action keys, so holding one still scrolls`() {
        assertFalse(isActionKey(Key.DirectionUp))
        assertFalse(isActionKey(Key.DirectionDown))
        assertFalse(isActionKey(Key.DirectionLeft))
        assertFalse(isActionKey(Key.DirectionRight))
    }

    @Test
    fun `digits one to nine are shortcuts and are action keys`() {
        val digits = listOf(
            Key.One to 1, Key.Two to 2, Key.Three to 3, Key.Four to 4, Key.Five to 5,
            Key.Six to 6, Key.Seven to 7, Key.Eight to 8, Key.Nine to 9,
        )
        for ((key, expected) in digits) {
            assertEquals("shortcut for $key", expected, key.numberShortcut())
            assertTrue("digit $expected is an action key", isActionKey(key))
        }
    }

    @Test
    fun `zero and non-digits are not shortcuts`() {
        assertNull(Key.Zero.numberShortcut())
        assertNull(Key.DirectionUp.numberShortcut())
        assertNull(Key.Spacebar.numberShortcut())
        assertFalse(isActionKey(Key.Zero))
    }

    @Test
    fun `guarding an action key collapses a hold to a single action`() {
        // The whole point: given N events for one held key, how many act?
        var fired = 0
        for (repeat in 0..9) {
            if (isActionKey(Key.DirectionCenter) && isInitialPress(repeat)) fired++
        }
        assertEquals("a 10-event hold must fire exactly once", 1, fired)
    }

    @Test
    fun `not guarding a direction lets a hold keep scrolling`() {
        var fired = 0
        for (repeat in 0..9) {
            if (!isActionKey(Key.DirectionDown)) fired++
        }
        assertEquals("a 10-event hold must fire on every event", 10, fired)
    }
}
