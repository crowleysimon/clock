package com.crowleysimon.clock.settings

/**
 * The snooze length setting's options and cycle policy (5/10/15 minutes,
 * wrapping in both directions).
 */
object SnoozeLength {
    val OPTIONS = listOf(5L, 10L, 15L)

    fun cycle(current: Long, direction: Int): Long {
        val index = (OPTIONS.indexOf(current) + direction).mod(OPTIONS.size)
        return OPTIONS[index]
    }
}
