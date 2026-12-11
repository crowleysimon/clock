package com.crowleysimon.clock.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Singleton

/** App-wide primitives: the injected clock (never System.currentTimeMillis). */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    /**
     * Reads the platform's default zone on every [Clock.getZone] call.
     * `Clock.systemDefaultZone()` captures the zone at construction and keeps
     * resolving wall-clock alarm times against it after `TIMEZONE_CHANGED`.
     */
    @Provides
    @Singleton
    fun clock(): Clock = SystemZoneClock

    private object SystemZoneClock : Clock() {
        override fun getZone(): ZoneId = ZoneId.systemDefault()

        override fun withZone(zone: ZoneId): Clock =
            if (zone == getZone()) this else Clock.system(zone)

        override fun instant(): Instant = Instant.now()
    }
}
