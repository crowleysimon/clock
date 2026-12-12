package com.crowleysimon.clock.service

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Settings full-screen row's OK must not kill the app when the platform
 * ships no grant page. The reference GSI has no handler for
 * ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, and the old unconditional
 * startActivity produced the run bundle's three FATAL EXCEPTIONs.
 */
@RunWith(RobolectricTestRunner::class)
class ClockConnectionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() {
        scope.cancel()
    }

    /**
     * Stands in for the reference GSI: the platform has no activity for the
     * intent, so starting it throws. It also records what the connection
     * tried to launch.
     */
    private class NoHandlerContext(base: Context) : ContextWrapper(base) {
        val launched = mutableListOf<Intent>()

        override fun startActivity(intent: Intent) {
            launched += intent
            throw ActivityNotFoundException("no handler for ${intent.action}")
        }
    }

    @Test
    fun `a missing full-screen grant page falls back to notification settings`() {
        val context = NoHandlerContext(ApplicationProvider.getApplicationContext<Context>())
        val connection = ClockConnection(
            context = context,
            machine = ClockStateMachine(
                scope = scope,
                clock = MutableClock(nowMillis = 1_000),
                ringer = FakeRinger(),
                tickIntervalMs = 10,
            ),
        )

        try {
            connection.requestFullScreenIntentGrant()
        } catch (e: ActivityNotFoundException) {
            fail("pressing OK let ActivityNotFoundException escape: ${e.message}")
        }

        assertEquals(
            listOf(Settings.ACTION_APP_NOTIFICATION_SETTINGS),
            context.launched.map { it.action },
        )
    }

    @Test
    fun `a missing exact-alarm grant page falls back to notification settings`() {
        val context = NoHandlerContext(ApplicationProvider.getApplicationContext<Context>())
        val connection = ClockConnection(
            context = context,
            machine = ClockStateMachine(
                scope = scope,
                clock = MutableClock(nowMillis = 1_000),
                ringer = FakeRinger(),
                tickIntervalMs = 10,
            ),
        )

        try {
            connection.requestExactAlarmsGrant()
        } catch (e: ActivityNotFoundException) {
            fail("pressing OK let ActivityNotFoundException escape: ${e.message}")
        }

        assertEquals(
            listOf(Settings.ACTION_APP_NOTIFICATION_SETTINGS),
            context.launched.map { it.action },
        )
    }
}
