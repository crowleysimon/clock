package com.crowleysimon.clock

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.AlarmScheduler
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockService
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.service.Notifications
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.ringing.RingingRobot
import com.crowleysimon.clock.ui.screens.ringing.RingingActivity
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer-4/5 ringing flows over the REAL graph (guidelines §6): the real
 * `ClockConnection` the Activity holds, the real `RingingActivity`, real Room,
 * the real service behind the real `AlarmManager`.
 *
 * `RingingActivityRenderTest` renders the ringing face and `RingingKeysTest`
 * covers the key map as a pure function. Neither drives the whole path a user
 * takes — a timer running out, the face popping over the app, a key dismissing
 * it, and the service's own Snooze/Dismiss intents routing into the machine —
 * so that is what this file covers.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class RingingFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val app = ClockAppRobot()

    private val ringing = RingingRobot(app)

    @Inject lateinit var machine: ClockStateMachine

    @Inject lateinit var connection: ClockConnection

    @Inject lateinit var dao: AlarmDao

    @Inject lateinit var repository: AlarmRepository

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context.getString(id)

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    // -- the platform boundary -------------------------------------------------

    private fun scheduled() =
        shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms

    private fun notifications() =
        shadowOf(context.getSystemService(NotificationManager::class.java))

    private fun posted(id: Int): Notification? =
        notifications().getNotification(id)

    // -- fixtures --------------------------------------------------------------

    /** A 50 ms timer ends on the machine's next 1 Hz tick, as in the app. */
    private fun startExpiringTimer(): String {
        val id = machine.startTimer(durationMs = 50)
        assertTrue("the timer ran out", ringing.pumpUntil { machine.ringing.value != null })
        return id
    }

    private fun seedAlarm(id: String, repeat: String, enabled: Boolean = true) {
        runBlocking { dao.upsert(AlarmEntity(id, 7, 30, repeat, enabled, 0, 0)) }
        ringing.waitForIdle()
    }

    private fun ringAlarm(alarmId: String) {
        machine.ring(alarmId)
        assertTrue("$alarmId reaches the real ringing state", ringing.pumpUntil { machine.ringing.value?.id == alarmId })
    }

    // -- the timer ring --------------------------------------------------------

    @Test
    fun aTimerEndingWhileTheAppIsOpenPopsTheRingingFaceOverIt() {
        ringing.waitForIdle()
        // Clear anything a prior launch may have queued.
        ringing.clearNextStartedActivities()

        startExpiringTimer()

        val started = ringing.nextStartedActivity()
        assertNotNull("the ringing face was launched over the app", started)
        assertEquals(
            "it is the ringing activity, with the show-ringing action",
            RingingActivity::class.java.name,
            started?.component?.className,
        )
        assertEquals(Notifications.ACTION_SHOW_RINGING, started?.action)
    }

    @Test
    fun theRingingFaceShowsTheTimerLabelAndTheAnyKeyHint() {
        ringing.waitForIdle()
        startExpiringTimer()

        val face = ringing.launchRingingFace()

        assertTrue("the headline is up", ringing.present(str(R.string.ringing_timer_title)))
        assertTrue("labelled as a timer", ringing.present(str(R.string.timer_row_label)))
        assertTrue("offering the any-key hint", ringing.present(str(R.string.ringing_any_key_dismiss)))
        // A finished timer has nothing to postpone.
        assertFalse("with no snooze", ringing.present(str(R.string.ringing_action_snooze)))
        assertTrue("and it is showing", !face.isFinishing)
    }

    @Test
    fun anyKeyDismissesARingingTimerAndRemovesItsRow() {
        ringing.waitForIdle()
        val timerId = startExpiringTimer()

        val face = ringing.launchRingingFace()
        face.press(KeyEvent.KEYCODE_DPAD_DOWN) // an arbitrary key

        assertTrue("the ring cleared", ringing.pumpUntil { machine.ringing.value == null })
        assertTrue("the expired row is gone from the real machine", ringing.pumpUntil { machine.timers.value.none { it.id == timerId } })
        assertNull("nothing is left running", machine.running.value)
        assertTrue("and the face finished itself", ringing.pumpUntil { face.isFinishing })
    }

    @Test
    fun theRingingNotificationIsPostedOnTheAlarmChannelWhileSomethingRings() {
        ringing.waitForIdle()
        ringing.startClockService(context)
        startExpiringTimer()

        val notification = posted(Notifications.ID_RINGING)
        assertNotNull("a ringing notification is posted", notification)
        assertEquals("on the high-importance alarm channel", Notifications.CHANNEL_ALARM, notification!!.channelId)
        assertEquals("titled as the ring", str(R.string.ringing_timer_title), notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(
            "labelled as a timer",
            str(R.string.ringing_timer_text),
            notification.extras.getString(Notification.EXTRA_TEXT),
        )
    }

    // -- the alarm ring --------------------------------------------------------

    @Test
    fun aFiredAlarmPopsTheRingingFaceAndOffersSnoozeAndDismiss() {
        ringing.waitForIdle()
        seedAlarm("morning", "DAILY")
        ringing.clearNextStartedActivities()

        ringAlarm("morning")

        val started = ringing.nextStartedActivity()
        assertNotNull("the alarm popped the ringing face", started)
        assertEquals(RingingActivity::class.java.name, started?.component?.className)

        val face = ringing.launchRingingFace()
        assertTrue("labelled as an alarm", ringing.present(str(R.string.ringing_alarm_text)))
        assertTrue("offering Snooze", ringing.present(str(R.string.ringing_action_snooze)))
        assertTrue("offering Dismiss", ringing.present(str(R.string.ringing_action_dismiss)))
        assertTrue("and not the any-key hint", !ringing.present(str(R.string.ringing_any_key_dismiss)))
        assertTrue("still showing", !face.isFinishing)
    }

    @Test
    fun theAlarmRingingNotificationCarriesTheSnoozeAndDismissServiceIntents() {
        ringing.waitForIdle()
        ringing.startClockService(context)
        seedAlarm("morning", "DAILY")

        ringAlarm("morning")

        val notification = posted(Notifications.ID_RINGING)
        assertNotNull("a ringing notification is posted", notification)
        assertEquals(
            "labelled as an alarm, not a timer",
            str(R.string.ringing_alarm_text),
            notification!!.extras.getString(Notification.EXTRA_TEXT),
        )
        val actions = notification.actions
        assertEquals("an alarm ring offers exactly two actions", 2, actions.size)
        val byTitle = actions.associateBy { it.title.toString() }
        assertTrue("Snooze is one of them", byTitle.containsKey(str(R.string.ringing_action_snooze)))
        assertTrue("Dismiss is the other", byTitle.containsKey(str(R.string.ringing_action_dismiss)))
    }

    @Test
    fun okOnARingingAlarmDismissesItAndTheFaceFinishes() {
        ringing.waitForIdle()
        seedAlarm("morning", "DAILY")
        ringAlarm("morning")

        val face = ringing.launchRingingFace()
        face.press(KeyEvent.KEYCODE_DPAD_CENTER)

        assertTrue("the ring cleared", ringing.pumpUntil { machine.ringing.value == null })
        assertTrue("the face finished itself", ringing.pumpUntil { face.isFinishing })
        // A daily alarm survives a dismissal: only a one-shot auto-disables.
        assertTrue(
            "a daily alarm is still enabled after being dismissed",
            ringing.pumpUntil { runBlocking { repository.findById("morning")?.enabled } == true },
        )
    }

    @Test
    fun callOnARingingAlarmSnoozesItAndRearmsTheFireAtNowPlusTheSnoozeLength() {
        ringing.waitForIdle()
        seedAlarm("morning", "DAILY")
        ringAlarm("morning")
        assertTrue(ringing.pumpUntil { machine.ringing.value != null })
        ringing.settle()

        val snoozeMinutes = machine.snoozeMinutes.value
        val before = System.currentTimeMillis()
        val face = ringing.launchRingingFace()
        face.dispatchDown(KeyEvent.KEYCODE_CALL, repeatCount = 0)

        assertTrue("the ring cleared", ringing.pumpUntil { machine.ringing.value == null })
        assertTrue("the face finished itself", ringing.pumpUntil { face.isFinishing })

        val snoozed = shadowOf(context.getSystemService(AlarmManager::class.java))
            .scheduledAlarms
            .map { it.triggerAtTime }
            .minOrNull()
        assertNotNull("a pending fire survives the snooze", snoozed)
        val target = before + snoozeMinutes * 60_000
        assertTrue(
            "the snooze lands at now + $snoozeMinutes minutes (was ${snoozed!! - before} ms out)",
            kotlin.math.abs(snoozed - target) < 15_000,
        )
    }

    @Test
    fun theServiceSnoozeIntentRoutesIntoTheRealMachine() {
        ringing.waitForIdle()
        seedAlarm("morning", "DAILY")
        ringAlarm("morning")
        assertTrue(ringing.pumpUntil { machine.ringing.value != null })

        // Exactly what the notification's Snooze button fires.
        val intent = Intent(context, ClockService::class.java).setAction(Notifications.ACTION_SNOOZE)
        Robolectric.buildService(ClockService::class.java, intent).create().get()
            .onStartCommand(intent, 0, 1)

        assertTrue("the service's snooze intent cleared the ring", ringing.pumpUntil { machine.ringing.value == null })
        assertTrue("and re-armed a pending fire", ringing.pumpUntil { scheduled().isNotEmpty() })
    }

    @Test
    fun theServiceDismissIntentRoutesIntoTheRealMachine() {
        ringing.waitForIdle()
        seedAlarm("morning", "ONCE")
        ringAlarm("morning")
        assertTrue(ringing.pumpUntil { machine.ringing.value != null })

        val intent = Intent(context, ClockService::class.java).setAction(Notifications.ACTION_DISMISS)
        Robolectric.buildService(ClockService::class.java, intent).create().get()
            .onStartCommand(intent, 0, 1)

        assertTrue("the service's dismiss intent cleared the ring", ringing.pumpUntil { machine.ringing.value == null })
    }

    @Test
    fun theServiceFireIntentRingsTheAlarmItNames() {
        ringing.waitForIdle()
        seedAlarm("morning", "DAILY")

        // Exactly what the scheduled PendingIntent delivers.
        val intent = Intent(context, ClockService::class.java)
            .setAction(AlarmScheduler.ACTION_FIRE_ALARM)
            .putExtra(AlarmScheduler.EXTRA_ALARM_ID, "morning")
        Robolectric.buildService(ClockService::class.java, intent).create().get()
            .onStartCommand(intent, 0, 1)

        assertTrue(
            "the service's fire intent rang the named alarm",
            ringing.pumpUntil { machine.ringing.value?.id == "morning" && machine.ringing.value?.isAlarm == true },
        )
    }

    @Test
    fun aColdFireIntentForegroundsTheRingWithoutStoppingTheServiceFirst() {
        ringing.waitForIdle()
        seedAlarm("cold", "ONCE")

        // Exactly what the scheduled PendingIntent delivers to a dead process:
        // no running timer, no stopwatch, nothing for onCreate's collectors.
        val intent = Intent(context, ClockService::class.java)
            .setAction(AlarmScheduler.ACTION_FIRE_ALARM)
            .putExtra(AlarmScheduler.EXTRA_ALARM_ID, "cold")
        val service = Robolectric.buildService(ClockService::class.java, intent).create().get()
        service.onStartCommand(intent, 0, 1)

        assertTrue("the ring took", ringing.pumpUntil { machine.ringing.value?.id == "cold" })
        assertEquals(
            "the ringing notification holds the foreground slot",
            Notifications.ID_RINGING,
            shadowOf(service).lastForegroundNotificationId,
        )
        assertFalse(
            "a cold fire must call startForeground before any stopSelf: Android 14 kills " +
                "the process with ForegroundServiceDidNotStartInTimeException otherwise",
            shadowOf(service).isStoppedBySelf,
        )
    }

    @Test
    fun theRingingNotificationIsCancelledOnceNothingRings() {
        ringing.waitForIdle()
        ringing.startClockService(context)
        val timerId = startExpiringTimer()
        assertNotNull("the notification is up while ringing", posted(Notifications.ID_RINGING))

        machine.dismissRinging()

        assertTrue("the ring cleared", ringing.pumpUntil { machine.ringing.value == null })
        assertNull("and the notification was cancelled", posted(Notifications.ID_RINGING))
        assertTrue("with the expired row gone too", ringing.pumpUntil { machine.timers.value.none { it.id == timerId } })
    }

    @Test
    fun theRunningServiceIsStartedByAConnectionThatStartsATimer() {
        ringing.waitForIdle()
        val shadowApp = shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>())

        // The connection raises the service so the countdown notification keeps
        // ticking with the app closed.
        connection.startTimer(60_000)

        assertEquals(
            "the connection raised the real foreground service",
            ClockService::class.java.name,
            shadowApp.nextStartedService?.component?.className,
        )
    }

    @Test
    fun theRingingNotificationFullScreenIntentTargetsTheRingingActivity() {
        ringing.waitForIdle()
        ringing.startClockService(context)
        seedAlarm("morning", "DAILY")
        ringAlarm("morning")

        val notification = posted(Notifications.ID_RINGING)
        assertNotNull(notification)
        val fsi = notification!!.fullScreenIntent
        assertNotNull("the ring carries a full-screen intent, or the lock screen shows nothing", fsi)
        val saved: Intent = shadowOf(fsi).savedIntent
        assertEquals(RingingActivity::class.java.name, saved.component?.className)
        assertEquals(Notifications.ACTION_SHOW_RINGING, saved.action)
    }

    @Test
    fun theRingingNotificationDoesNotCarryTheGroupAlertBehaviourThatSuppressesTheFullScreenIntent() {
        ringing.waitForIdle()
        ringing.startClockService(context)
        seedAlarm("group-alert", "DAILY")
        ringAlarm("group-alert")

        val notification = posted(Notifications.ID_RINGING)
        assertNotNull(notification)
        assertNotEquals(
            "GROUP_ALERT_SUMMARY makes the system skip the full-screen intent " +
                "(measured on the Qin F22Pro: NO_FSI_SUPPRESSIVE_GROUP_ALERT_BEHAVIOR)",
            NotificationCompat.GROUP_ALERT_SUMMARY,
            notification!!.groupAlertBehavior,
        )
    }

    @Test
    fun theAlarmChannelIsSilentBecauseTheRingerPlaysTheSoundItself() {
        ringing.waitForIdle()
        Notifications.ensureChannels(context)

        val channel = context.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(Notifications.CHANNEL_ALARM)
        assertNotNull(channel)
        assertNull(
            "the ringer plays the alarm; a sounding channel would double it",
            channel!!.sound,
        )
    }

    // -- the running (countdown) notification lifecycle -------------------------

    @Test
    fun theRunningNotificationPostsWithTheCountdownAndTicksAsTimePasses() {
        ringing.waitForIdle()
        val service = ringing.startClockService(context)

        connection.startTimer(60_000)

        assertTrue(
            "the countdown notification owns the foreground slot",
            ringing.pumpUntil { shadowOf(service).lastForegroundNotificationId == Notifications.ID_RUNNING },
        )
        assertEquals(
            "the second line explains what is running",
            "1 timer running",
            shadowOf(service).lastForegroundNotification.extras.getString(Notification.EXTRA_TEXT),
        )
        val firstTitle = shadowOf(service).lastForegroundNotification.extras.getString(Notification.EXTRA_TITLE)

        assertTrue(
            "the 1 Hz tick reposts the countdown (started at $firstTitle)",
            ringing.pumpUntil { shadowOf(service).lastForegroundNotification.extras.getString(Notification.EXTRA_TITLE) != firstTitle },
        )
    }

    @Test
    fun theRunningNotificationReturnsAfterARingIsDismissed() {
        ringing.waitForIdle()
        val service = ringing.startClockService(context)
        connection.startTimer(60_000)
        assertTrue(ringing.pumpUntil { shadowOf(service).lastForegroundNotificationId == Notifications.ID_RUNNING })

        startExpiringTimer() // a second, 50 ms timer rings while the first keeps running
        assertTrue(
            "the ringing notification takes the foreground slot",
            ringing.pumpUntil { shadowOf(service).lastForegroundNotificationId == Notifications.ID_RINGING },
        )

        machine.dismissRinging()

        assertTrue(
            "the countdown is restored after the ring",
            ringing.pumpUntil { shadowOf(service).lastForegroundNotificationId == Notifications.ID_RUNNING },
        )
        assertEquals(
            "and it still describes the surviving timer",
            "1 timer running",
            shadowOf(service).lastForegroundNotification.extras.getString(Notification.EXTRA_TEXT),
        )
    }

    @Test
    fun theServiceDropsForegroundAndStopsItselfWhenNothingRuns() {
        ringing.waitForIdle()
        val service = ringing.startClockService(context)
        connection.startTimer(60_000)
        assertTrue(ringing.pumpUntil { shadowOf(service).lastForegroundNotificationId == Notifications.ID_RUNNING })
        val id = machine.timers.value.single().id

        connection.cancelTimer(id)

        assertTrue("nothing is running", ringing.pumpUntil { machine.running.value == null })
        assertTrue("the service dropped the foreground obligation", ringing.pumpUntil { shadowOf(service).isForegroundStopped })
        assertTrue("and stopped itself", shadowOf(service).isStoppedBySelf)
    }

    // -- alarm dismissal keys on the real face ---------------------------------

    @Test
    fun backOnARingingAlarmDismissesItLikeOk() {
        ringing.waitForIdle()
        seedAlarm("back-dismiss", "DAILY")
        ringAlarm("back-dismiss")

        val face = ringing.launchRingingFace()
        face.press(KeyEvent.KEYCODE_BACK)

        assertTrue("Back dismissed the alarm", ringing.pumpUntil { machine.ringing.value == null })
        assertTrue("and the face finished itself", ringing.pumpUntil { face.isFinishing })
    }

    @Test
    fun enterOnARingingAlarmDismissesItLikeOk() {
        ringing.waitForIdle()
        seedAlarm("enter-dismiss", "DAILY")
        ringAlarm("enter-dismiss")

        val face = ringing.launchRingingFace()
        face.press(KeyEvent.KEYCODE_ENTER)

        assertTrue("Enter dismissed the alarm", ringing.pumpUntil { machine.ringing.value == null })
        assertTrue("and the face finished itself", ringing.pumpUntil { face.isFinishing })
    }

    @Test
    fun cancellingARingingTimerClearsTheRingAndRemovesItsRow() {
        ringing.waitForIdle()
        val id = startExpiringTimer()
        assertTrue(ringing.pumpUntil { machine.ringing.value != null })

        connection.cancelTimer(id)

        // The sound-stop half is AndroidRinger (device-owned, checklist:39-43);
        // this pins the real machine's ring/row bookkeeping.
        assertTrue("the ring clears", ringing.pumpUntil { machine.ringing.value == null })
        assertTrue("the expired row is gone", ringing.pumpUntil { machine.timers.value.none { it.id == id } })
        assertNull("nothing is left running", machine.running.value)
    }

    @Test
    fun theTimerRingingNotificationDismissActionClearsTheRingAndRemovesItsRow() {
        ringing.waitForIdle()
        val service = ringing.startClockService(context)
        val timerId = startExpiringTimer()

        val notification = posted(Notifications.ID_RINGING)
        assertNotNull(notification)
        val dismiss = notification!!.actions.orEmpty()
            .firstOrNull { it.title.toString() == str(R.string.ringing_action_dismiss) }
        assertNotNull("a timer ring offers Dismiss", dismiss)

        // Exactly what the notification's Dismiss button fires.
        val intent = shadowOf(dismiss!!.actionIntent).savedIntent
        service.onStartCommand(intent, 0, 1)

        assertTrue("the timer ring cleared", ringing.pumpUntil { machine.ringing.value == null })
        assertTrue("and its expired row was removed", ringing.pumpUntil { machine.timers.value.none { it.id == timerId } })
    }

    @Test
    fun theRunningNotificationShowsASecondsOnlyFirstLineAndTheTimerPlural() {
        ringing.waitForIdle()
        ringing.startClockService(context)
        connection.startTimer(60_000)
        assertTrue(ringing.pumpUntil { posted(Notifications.ID_RUNNING) != null })

        val one = posted(Notifications.ID_RUNNING)!!
        val firstLine = one.extras.getString(Notification.EXTRA_TITLE)
        assertTrue(
            "the first line is a seconds-only countdown, was $firstLine",
            firstLine!!.matches(Regex("\\d+:[0-5]\\d")),
        )
        assertEquals("1 timer running", one.extras.getString(Notification.EXTRA_TEXT))

        connection.startTimer(30_000)
        assertTrue(
            "the plural follows the second timer",
            ringing.pumpUntil { posted(Notifications.ID_RUNNING)?.extras?.getString(Notification.EXTRA_TEXT) == "2 timers running" },
        )
    }

    @Test
    fun theStopwatchRunningNotificationShowsTheElapsedAndItsOwnLabel() {
        ringing.waitForIdle()
        ringing.startClockService(context)
        connection.stopwatchStart()
        assertTrue(ringing.pumpUntil { posted(Notifications.ID_RUNNING) != null })

        val notification = posted(Notifications.ID_RUNNING)!!
        val firstLine = notification.extras.getString(Notification.EXTRA_TITLE)
        assertTrue(
            "the stopwatch's first line is elapsed seconds only, was $firstLine",
            firstLine!!.matches(Regex("\\d+:[0-5]\\d")),
        )
        assertEquals("Stopwatch running", notification.extras.getString(Notification.EXTRA_TEXT))
    }
}
