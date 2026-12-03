package com.crowleysimon.clock.service

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.R
import com.crowleysimon.clock.ui.screens.ringing.RingingActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Notification text comes from resources with plurals for the timer count. */
@RunWith(RobolectricTestRunner::class)
class NotificationsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun savedIntent(pendingIntent: PendingIntent?): Intent =
        shadowOf(checkNotNull(pendingIntent) { "the notification carries no PendingIntent" }).savedIntent

    @Test
    fun `the running notification shows the remaining as its first line`() {
        val notification = Notifications.running(
            context,
            RunningInfo(timerRemainingMs = 83_000, timerCount = 2),
        )

        assertEquals("1:23", notification.extras.getCharSequence(NotificationCompat.EXTRA_TITLE))
        assertEquals("2 timers running", notification.extras.getCharSequence(NotificationCompat.EXTRA_TEXT))
    }

    @Test
    fun `the running notification names a single timer`() {
        val notification = Notifications.running(
            context,
            RunningInfo(timerRemainingMs = 60_000, timerCount = 1),
        )

        assertEquals("1 timer running", notification.extras.getCharSequence(NotificationCompat.EXTRA_TEXT))
    }

    @Test
    fun `the running notification names the stopwatch alongside a single timer`() {
        val notification = Notifications.running(
            context,
            RunningInfo(timerRemainingMs = 89_000, timerCount = 1, stopwatchElapsedMs = 12_500),
        )

        assertEquals("1:29", notification.extras.getCharSequence(NotificationCompat.EXTRA_TITLE))
        val text = notification.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString().orEmpty()
        assertTrue("the summary must name the timer: $text", text.contains("timer"))
        assertTrue("the summary must name the stopwatch: $text", text.contains("stopwatch"))
    }

    @Test
    fun `the running notification shows the stopwatch elapsed as its first line`() {
        val notification = Notifications.running(
            context,
            RunningInfo(stopwatchElapsedMs = 12_500),
        )

        assertEquals("seconds only — centis live in the UI", "0:12", notification.extras.getCharSequence(NotificationCompat.EXTRA_TITLE))
        assertEquals("Stopwatch running", notification.extras.getCharSequence(NotificationCompat.EXTRA_TEXT))
    }

    @Test
    fun `the ringing notification lands on the alarm channel with its title`() {
        val notification = Notifications.ringing(context, RingingState(id = "t1", isAlarm = false))

        assertEquals(Notifications.CHANNEL_ALARM, notification.channelId)
        assertEquals("Time’s up", notification.extras.getCharSequence(NotificationCompat.EXTRA_TITLE))
    }

    @Test
    fun `the ringing notification carries the full-screen ringing activity intent`() {
        val notification = Notifications.ringing(context, RingingState(id = "t1", isAlarm = false))

        assertNotNull(notification.fullScreenIntent)
    }

    @Test
    fun `timer and alarm ringing notifications open the ringing activity`() {
        listOf("timer" to false, "alarm" to true).forEach { (kind, isAlarm) ->
            val notification = Notifications.ringing(context, RingingState(id = kind, isAlarm = isAlarm))

            assertEquals(
                "$kind notification must open RingingActivity",
                RingingActivity::class.java.name,
                savedIntent(notification.contentIntent).component?.className,
            )
        }
    }

    @Test
    fun `an alarm ringing notification offers Snooze and Dismiss actions`() {
        val notification = Notifications.ringing(context, RingingState(id = "a1", isAlarm = true))

        assertEquals("Alarm", notification.extras.getCharSequence(NotificationCompat.EXTRA_TEXT))
        assertEquals(2, notification.actions?.size)
        val labels = notification.actions.orEmpty().map { it.title.toString() }
        assertTrue(labels.contains("Snooze"))
        assertTrue(labels.contains("Dismiss"))
        assertEquals("the service intents are distinct", 2, notification.actions.orEmpty().map { it.actionIntent }.distinct().size)
    }

    @Test
    fun `a timer ringing notification offers Dismiss through the service`() {
        val notification = Notifications.ringing(context, RingingState(id = "t1", isAlarm = false))

        assertEquals("A timer finished", notification.extras.getCharSequence(NotificationCompat.EXTRA_TEXT))
        val actions = notification.actions.orEmpty()
        assertEquals("a timer ring offers exactly one action", 1, actions.size)
        val dismiss = actions.single()
        assertEquals(context.getString(R.string.ringing_action_dismiss), dismiss.title.toString())
        val saved = savedIntent(dismiss.actionIntent)
        assertEquals(ClockService::class.java.name, saved.component?.className)
        assertEquals(Notifications.ACTION_DISMISS, saved.action)
    }

    @Test
    fun `the service channels exist after ensureChannels`() {
        Notifications.ensureChannels(context)

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertNotNull(manager.getNotificationChannel(Notifications.CHANNEL_RUNNING))
        assertNotNull(manager.getNotificationChannel(Notifications.CHANNEL_ALARM))
    }
}
