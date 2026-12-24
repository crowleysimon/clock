package com.crowleysimon.clock

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.AlarmScheduler
import com.crowleysimon.clock.service.ClockService
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.service.Notifications
import com.crowleysimon.clock.testing.dispatchHeldKey
import com.crowleysimon.clock.testing.dispatchKey
import com.crowleysimon.clock.ui.screens.ringing.RingingActivity
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLooper

/**
 * Layer-5 ringing queue, service intent delivery, and [RingingActivity] key
 * guard flows over the REAL Hilt graph, real Room, real [ClockService], and
 * real [RingingActivity] (guidelines §6).
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class RingingQueueAndServiceFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject lateinit var machine: ClockStateMachine

    @Inject lateinit var dao: AlarmDao

    @Inject lateinit var repository: AlarmRepository

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context.getString(id)

    @Before
    fun setUp() {
        ShadowAlarmManager.reset()
        hiltRule.inject()
    }

    // -- pumping & helpers -----------------------------------------------------

    private fun pump(millis: Long = 50) {
        shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS)
        composeRule.mainClock.advanceTimeBy(millis)
        composeRule.waitForIdle()
    }

    private fun settle(frames: Int = 8) {
        repeat(frames) { pump() }
    }

    private fun pumpUntil(timeoutMillis: Long = 10_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < deadline) {
            pump()
            ShadowLooper.idleMainLooper()
            Thread.sleep(5)
        }
        return condition()
    }

    private fun present(text: String, substring: Boolean = false): Boolean =
        composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun seedAlarm(id: String, hour: Int, minute: Int, repeat: String = Repeat.DAILY.name) {
        runBlocking { dao.upsert(AlarmEntity(id, hour, minute, repeat, true, 0L, 0L)) }
        composeRule.waitForIdle()
    }

    private fun startClockService(): ClockService {
        val intent = Intent(context, ClockService::class.java)
        return Robolectric.buildService(ClockService::class.java, intent).create().get()
    }

    private fun fireAlarmOn(service: ClockService, alarmId: String) {
        val intent = Intent(context, ClockService::class.java)
            .setAction(AlarmScheduler.ACTION_FIRE_ALARM)
            .putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId)
        service.onStartCommand(intent, 0, 1)
        settle()
    }

    private fun launchRingingFace(): RingingActivity =
        Robolectric.buildActivity(RingingActivity::class.java).setup().get()

    // -- queued alarms through ClockService + RingingActivity ------------------

    @Test
    fun queuedAlarmsPromoteInOrderThroughRealServiceAndRingingActivity() {
        composeRule.waitForIdle()
        seedAlarm("first", 6, 0, Repeat.ONCE.name)
        seedAlarm("second", 7, 30, Repeat.DAILY.name)
        val service = startClockService()

        fireAlarmOn(service, "first")
        assertTrue("first alarm ringing", pumpUntil { machine.ringing.value?.id == "first" })
        fireAlarmOn(service, "second") // queues behind first

        val face = launchRingingFace()
        assertTrue("face displays first alarm time 06:00", pumpUntil { present("06:00") })
        assertFalse("face is active", face.isFinishing)

        // Dismiss first alarm -> second alarm promotes immediately without closing the face.
        face.dispatchKey(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("second alarm promoted to ringing slot", pumpUntil { machine.ringing.value?.id == "second" })
        assertTrue("face updates to second alarm time 07:30", pumpUntil { present("07:30") })
        assertFalse("face stays open for the queued alarm", face.isFinishing)
        assertTrue(
            "first ONCE alarm auto-disabled in Room",
            pumpUntil { runBlocking { repository.findById("first")?.enabled } == false },
        )

        // Snooze second alarm -> ring clears, face finishes, snooze armed.
        face.dispatchKey(KeyEvent.KEYCODE_CALL)
        assertTrue("ring cleared", pumpUntil { machine.ringing.value == null })
        assertTrue("face finished once queue emptied", pumpUntil { face.isFinishing })
        val scheduled = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms
        assertTrue(
            "second alarm snooze fire armed",
            scheduled.any {
                it.operation?.let(::shadowOf)?.savedIntent?.data?.let { uri ->
                    uri.scheme == "clock" && uri.host == "alarm" && uri.lastPathSegment == "second"
                } == true
            },
        )
    }

    @Test
    fun alarmQueuedBehindRingingTimerPromotesWhenTimerDismissed() {
        composeRule.waitForIdle()
        seedAlarm("queued", 8, 15, Repeat.DAILY.name)
        val service = startClockService()

        // Start a 50ms timer and wait for it to ring.
        val timerId = machine.startTimer(durationMs = 50)
        assertTrue("timer is ringing", pumpUntil { machine.ringing.value?.id == timerId })

        // Alarm fires while the timer is ringing -> queues behind it.
        fireAlarmOn(service, "queued")
        assertEquals("timer still holds the ringing slot", timerId, machine.ringing.value?.id)

        val face = launchRingingFace()
        assertTrue("timer any-key hint shown", pumpUntil { present(str(R.string.ringing_any_key_dismiss)) })

        // Any key dismisses the timer and promotes the queued alarm.
        face.dispatchKey(KeyEvent.KEYCODE_5)
        assertTrue("queued alarm promoted", pumpUntil { machine.ringing.value?.id == "queued" })
        assertTrue("face switched to alarm 08:15", pumpUntil { present("08:15") })
        assertTrue("Snooze hint now shown", present(str(R.string.ringing_action_snooze)))
        assertFalse("face stays open for promoted alarm", face.isFinishing)

        // Dismiss the promoted alarm.
        face.dispatchKey(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("ring cleared", pumpUntil { machine.ringing.value == null })
        assertTrue("face finished", pumpUntil { face.isFinishing })
    }

    // -- RingingActivity key guards --------------------------------------------

    @Test
    fun ringingAlarmConsumesUnmappedKeysWithoutDismissingOrSnoozing() {
        composeRule.waitForIdle()
        seedAlarm("guard", 9, 0, Repeat.DAILY.name)
        machine.ring("guard")
        assertTrue(pumpUntil { machine.ringing.value?.id == "guard" })

        val face = launchRingingFace()
        assertTrue(pumpUntil { present("09:00") })

        val unmapped = listOf(
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_1,
            KeyEvent.KEYCODE_STAR,
            KeyEvent.KEYCODE_POUND,
        )
        unmapped.forEach { keyCode ->
            val consumed = face.dispatchKey(keyCode)
            assertTrue("keyCode $keyCode must be consumed while ringing", consumed)
        }
        settle()

        assertEquals("alarm is still ringing", "guard", machine.ringing.value?.id)
        assertFalse("face did not finish", face.isFinishing)
    }

    @Test
    fun heldOkOnQueuedAlarmsDismissesOnlyTheFirstAlarm() {
        composeRule.waitForIdle()
        seedAlarm("first", 6, 0, Repeat.DAILY.name)
        seedAlarm("second", 7, 30, Repeat.DAILY.name)
        machine.ring("first")
        machine.ring("second")
        assertTrue(pumpUntil { machine.ringing.value?.id == "first" })

        val face = launchRingingFace()
        assertTrue(pumpUntil { present("06:00") })

        // Held OK sends DOWN(0), DOWN(1..3), UP(3). Repeat downs must be ignored
        // so the newly promoted second alarm is NOT immediately dismissed.
        face.dispatchHeldKey(KeyEvent.KEYCODE_DPAD_CENTER, repeats = 3) { pump() }

        assertTrue("second alarm is now ringing", pumpUntil { machine.ringing.value?.id == "second" })
        assertEquals("held OK did not dismiss the queued second alarm", "second", machine.ringing.value?.id)
        assertFalse("face stays open for the second alarm", face.isFinishing)
    }

    // -- RingingActivity touch hints -------------------------------------------

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun ringingActivityHintBarClicksSnoozeAndDismissAlarmAndDismissTimer() {
        composeRule.waitForIdle()
        seedAlarm("touch", 7, 45, Repeat.DAILY.name)

        // 1. Tap Snooze on ringing alarm.
        machine.ring("touch")
        assertTrue(pumpUntil { machine.ringing.value?.id == "touch" })
        val snoozeController = Robolectric.buildActivity(RingingActivity::class.java).setup()
        assertTrue(pumpUntil { present(str(R.string.ringing_action_snooze)) })
        composeRule.onNodeWithText(str(R.string.ringing_action_snooze)).performClick()
        settle()
        assertTrue("tapping Snooze cleared the ring", pumpUntil { machine.ringing.value == null })
        assertTrue("snooze face finished", pumpUntil { snoozeController.get().isFinishing })
        snoozeController.pause().stop().destroy()
        settle()

        // 2. Tap Dismiss on ringing alarm.
        machine.ring("touch")
        assertTrue(pumpUntil { machine.ringing.value?.id == "touch" })
        val dismissController = Robolectric.buildActivity(RingingActivity::class.java).setup()
        assertTrue(pumpUntil { present(str(R.string.ringing_action_dismiss)) })
        composeRule.onNodeWithText(str(R.string.ringing_action_dismiss)).performClick()
        settle()
        assertTrue("tapping Dismiss cleared the ring", pumpUntil { machine.ringing.value == null })
        assertTrue("dismiss face finished", pumpUntil { dismissController.get().isFinishing })
        dismissController.pause().stop().destroy()
        settle()

        // 3. Tap any-key hint on ringing timer.
        val timerId = machine.startTimer(durationMs = 50)
        assertTrue(pumpUntil { machine.ringing.value?.id == timerId })
        val timerController = Robolectric.buildActivity(RingingActivity::class.java).setup()
        assertTrue(pumpUntil { present(str(R.string.ringing_any_key_dismiss)) })
        composeRule.onNodeWithText(str(R.string.ringing_any_key_dismiss)).performClick()
        settle()
        assertTrue("tapping timer hint dismissed timer", pumpUntil { machine.ringing.value == null })
        assertTrue("timer face finished", pumpUntil { timerController.get().isFinishing })
        timerController.pause().stop().destroy()
    }

    // -- ClockService ACTION_FIRE_TIMER delivery -------------------------------

    @Test
    fun serviceFireTimerIntentPromotesExpiredTimerToRinging() {
        composeRule.waitForIdle()
        val service = startClockService()
        val timerId = machine.startTimer(durationMs = 50)

        val fireTimerIntent = Intent(context, ClockService::class.java)
            .setAction(AlarmScheduler.ACTION_FIRE_TIMER)
        service.onStartCommand(fireTimerIntent, 0, 1)

        assertTrue(
            "expired timer promoted to ringing",
            pumpUntil { machine.ringing.value?.id == timerId && machine.ringing.value?.isAlarm == false },
        )
        assertTrue(
            "service foregrounded the ringing notification",
            pumpUntil { shadowOf(service).lastForegroundNotificationId == Notifications.ID_RINGING },
        )
        assertNotNull(shadowOf(service).lastForegroundNotification)
    }
}
