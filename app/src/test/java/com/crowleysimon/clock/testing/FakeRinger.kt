package com.crowleysimon.clock.testing

import com.crowleysimon.clock.service.Ringer
import java.util.concurrent.atomic.AtomicInteger

/** Harness ringer that records start/stop instead of playing anything. */
class FakeRinger : Ringer {
    private val _starts = AtomicInteger(0)
    private val _stops = AtomicInteger(0)

    val starts: Int get() = _starts.get()
    val stops: Int get() = _stops.get()

    override fun start() {
        _starts.incrementAndGet()
    }

    override fun stop() {
        _stops.incrementAndGet()
    }
}
