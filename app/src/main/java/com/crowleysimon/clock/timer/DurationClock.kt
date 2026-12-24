package com.crowleysimon.clock.timer

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import javax.inject.Inject

/**
 * Distinguishes elapsed duration from calendar time. [bootId] survives process
 * death and changes on Android reboot (BOOT_COUNT is readable without a
 * permission). A null test/fallback boot ID conservatively uses the persisted
 * wall-time snapshot rather than comparing elapsed values across boots.
 */
class DurationClock(
    private val wallClock: Clock,
    private val elapsedRealtimeMillis: () -> Long,
    private val bootId: () -> String?,
) {
    @Inject constructor(clock: Clock, @ApplicationContext context: Context) : this(
        wallClock = clock,
        elapsedRealtimeMillis = SystemClock::elapsedRealtime,
        bootId = {
            runCatching {
                Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT).toString()
            }.getOrNull()
        },
    )

    fun wallMillis(): Long = wallClock.millis()
    fun elapsedMillis(): Long = elapsedRealtimeMillis()
    fun boot(): String? = bootId()

    companion object {
        /** Test-only adapter with a fixed monotonic origin: changing the source
         * clock later advances elapsed time instead of resetting its baseline. */
        fun forTestClock(clock: Clock): DurationClock {
            val origin = clock.millis()
            return DurationClock(clock, { clock.millis() - origin }, { "test-boot" })
        }
    }
}
