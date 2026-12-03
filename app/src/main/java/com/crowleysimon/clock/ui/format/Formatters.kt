package com.crowleysimon.clock.ui.format

import com.crowleysimon.clock.timer.DurationEntry
import com.crowleysimon.clock.stopwatch.StopwatchRules

/** Presentation-only formatting; all decisions stay in the pure helpers. */
object Formatters {
    /** Live countdown rendering, shared with the service notification. */
    fun countdown(remainingMs: Long): String = DurationEntry.display(remainingMs)

    /** Stopwatch readout, `mm:ss.cc` style (the rules hold the decision). */
    fun stopwatch(ms: Long): String = StopwatchRules.display(ms)
}
