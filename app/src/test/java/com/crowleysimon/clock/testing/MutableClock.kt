package com.crowleysimon.clock.testing

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Harness clock whose `now` the test advances by hand. The zone is fixed at
 * construction (UTC unless a test pins one) so time-based rules stay
 * deterministic.
 */
class MutableClock(
    @Volatile var nowMillis: Long,
    private val zone: ZoneId = ZoneOffset.UTC,
) : Clock() {
    override fun getZone(): ZoneId = zone

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = Instant.ofEpochMilli(nowMillis)
}
