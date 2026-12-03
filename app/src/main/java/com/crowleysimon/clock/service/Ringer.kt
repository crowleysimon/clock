package com.crowleysimon.clock.service

/** Looping sound + vibration while something rings; stopped on dismissal. */
interface Ringer {
    fun start()
    fun stop()
}
