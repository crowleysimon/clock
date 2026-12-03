package com.crowleysimon.clock.service

import android.content.Context
import android.os.VibratorManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The ringer's lifecycle must be idempotent: a ring that starts while one is
 * already playing (two alarms racing, service restarts) must stop the old
 * playback first — never two looping tones or a leaked vibration.
 */
@RunWith(RobolectricTestRunner::class)
class AndroidRingerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `a double start replaces the running ring and stops cleanly`() {
        val ringer = AndroidRinger(context)
        val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
        shadowOf(vibrator).setHasVibrator(true)

        ringer.start()
        ringer.start() // stop-then-start: replaces the first ring

        assertTrue("vibration re-armed by the fresh start", shadowOf(vibrator).isVibrating)

        ringer.stop()

        assertFalse("vibration cancelled by stop", shadowOf(vibrator).isVibrating)
        ringer.stop() // a second stop is a safe no-op
    }
}
