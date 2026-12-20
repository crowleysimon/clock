package com.crowleysimon.clock

import android.content.Context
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
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.dispatchKey
import com.crowleysimon.clock.ui.nav.HomeTab
import com.crowleysimon.clock.ui.nav.Screen
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer-4 navigation, Back-dispatcher, focus-memory, and Activity-recreation
 * flows over the REAL Hilt graph and real Room (guidelines §6 tier 4).
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class NavigationAndRecreationFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Inject lateinit var dao: AlarmDao

    @Inject lateinit var repository: AlarmRepository

    @Inject lateinit var machine: ClockStateMachine

    private val activity get() = composeRule.activity

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context.getString(id)

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    // -- pumping & input -------------------------------------------------------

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
            Thread.sleep(5)
        }
        return condition()
    }

    private fun present(text: String, substring: Boolean = false): Boolean =
        composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun press(keyCode: Int) {
        composeRule.runOnUiThread { activity.dispatchKey(keyCode, 0) }
        settle()
    }

    private fun pressBackDispatcher() {
        composeRule.activityRule.scenario.onActivity {
            it.onBackPressedDispatcher.onBackPressed()
        }
        settle()
    }

    private fun digit(d: Int): Int = KeyEvent.KEYCODE_0 + d

    private fun seedAlarms(vararg alarms: AlarmEntity) {
        runBlocking { alarms.forEach { dao.upsert(it) } }
        composeRule.waitForIdle()
    }

    private fun alarm(
        id: String,
        hour: Int,
        minute: Int,
        repeat: String = Repeat.DAILY.name,
        enabled: Boolean = true,
    ) = AlarmEntity(id, hour, minute, repeat, enabled, 0L, 0L)

    // -- Back dispatcher unwinding ---------------------------------------------

    @Test
    fun backDispatcherUnwindsSettingsAndLicencesBackToOriginTab() {
        composeRule.waitForIdle()
        // Move to Stopwatch tab before opening Settings.
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(pumpUntil { present(str(R.string.alarm_new_row)) })
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(pumpUntil { present(str(R.string.stopwatch_start)) })

        press(KeyEvent.KEYCODE_STAR)
        assertTrue("Settings opened", pumpUntil { present("Snooze length", substring = true) })

        press(digit(7)) // Licences
        assertTrue("Licences opened", pumpUntil { present("Dagger/Hilt", substring = true) })

        pressBackDispatcher()
        assertTrue("first Back returned to Settings", pumpUntil { present("Snooze length", substring = true) })
        assertFalse("Licences is gone", present("Dagger/Hilt", substring = true))

        pressBackDispatcher()
        assertTrue("second Back returned to Stopwatch tab", pumpUntil { present(str(R.string.stopwatch_start)) })
        assertEquals(HomeTab.STOPWATCH, activity.navigator.activeTab)
        assertEquals(Screen.Home, activity.navigator.current)
    }

    @Test
    fun backDispatcherUnwindsAlarmEditAndMoreBackToAlarmsTab() {
        seedAlarms(alarm("dawn", 6, 30, repeat = Repeat.WEEKDAYS.name))
        composeRule.waitForIdle()

        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("seeded alarm loaded", pumpUntil { present("1 06:30 Weekdays ✓") })

        press(KeyEvent.KEYCODE_STAR)
        assertTrue("Alarm options opened", pumpUntil { present(str(R.string.alarm_options_title)) })

        press(KeyEvent.KEYCODE_DPAD_CENTER) // Edit
        assertTrue("Edit alarm opened", pumpUntil { present(str(R.string.alarm_edit_title)) && present("06:30") })

        pressBackDispatcher()
        assertTrue("Back popped Edit to Alarm options", pumpUntil { present(str(R.string.alarm_options_title)) })

        pressBackDispatcher()
        assertTrue("Back popped Alarm options to Alarms tab", pumpUntil { present("1 06:30 Weekdays ✓") })
        assertEquals(Screen.Home, activity.navigator.current)
        assertEquals(HomeTab.ALARMS, activity.navigator.activeTab)
    }

    // -- Activity recreation (config change) -----------------------------------

    @Test
    fun activeTabSurvivesActivityRecreation() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Alarms
        assertTrue(pumpUntil { present(str(R.string.alarm_new_row)) })

        composeRule.activityRule.scenario.recreate()
        settle()
        assertTrue("Alarms tab survived recreation", pumpUntil { present(str(R.string.alarm_new_row)) })
        assertEquals(HomeTab.ALARMS, activity.navigator.activeTab)

        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Stopwatch
        assertTrue(pumpUntil { present(str(R.string.stopwatch_start)) })

        composeRule.activityRule.scenario.recreate()
        settle()
        assertTrue("Stopwatch tab survived recreation", pumpUntil { present(str(R.string.stopwatch_start)) })
        assertEquals(HomeTab.STOPWATCH, activity.navigator.activeTab)
    }

    @Test
    fun deepSettingsBackStackSurvivesRecreationAndUnwindsCleanly() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_STAR)
        assertTrue(pumpUntil { present("Snooze length", substring = true) })
        press(digit(7)) // Licences
        assertTrue(pumpUntil { present("Dagger/Hilt", substring = true) })

        composeRule.activityRule.scenario.recreate()
        settle()

        assertTrue("Licences survived recreation", pumpUntil { present("Dagger/Hilt", substring = true) })
        assertEquals(Screen.Licences, activity.navigator.current)

        pressBackDispatcher()
        assertTrue("Back after recreation reaches Settings", pumpUntil { present("Snooze length", substring = true) })
        assertEquals(Screen.Settings, activity.navigator.current)

        pressBackDispatcher()
        assertTrue("second Back reaches Home Timers", pumpUntil { present(str(R.string.timer_new_row)) })
        assertEquals(Screen.Home, activity.navigator.current)
    }

    @Test
    fun editingExistingAlarmPreservesChangesAcrossRecreationAndSavesToRoom() {
        seedAlarms(alarm("work", 6, 30, repeat = Repeat.WEEKDAYS.name))
        composeRule.waitForIdle()

        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(pumpUntil { present("1 06:30 Weekdays ✓") })

        press(KeyEvent.KEYCODE_STAR)
        assertTrue(pumpUntil { present(str(R.string.alarm_options_title)) })
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(pumpUntil { present(str(R.string.alarm_edit_title)) && present("06:30") })

        // Replace stored 06:30 with 08:15 and cycle repeat Weekdays -> Weekends.
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("seed cleared", pumpUntil { present("0:00") })
        listOf(0, 8, 1, 5).forEach { press(digit(it)) }
        assertTrue("08:15 typed", present("08:15"))
        press(KeyEvent.KEYCODE_DPAD_RIGHT) // Weekdays -> Weekends
        assertTrue("repeat moved to Weekends", pumpUntil { present(str(R.string.repeat_weekends)) })

        composeRule.activityRule.scenario.recreate()
        settle()

        assertTrue("edited time survived recreation", pumpUntil { present("08:15") })
        assertTrue("edited repeat survived recreation", pumpUntil { present(str(R.string.repeat_weekends)) })

        // Save after recreation and verify real Room + unwind to Alarms tab.
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(
            "saved edit reached Room",
            pumpUntil {
                val saved = runBlocking { repository.findById("work") }
                saved?.hour == 8 && saved.minute == 15 && saved.repeat == Repeat.WEEKENDS.name
            },
        )
        assertTrue("popped back to Alarm options", pumpUntil { present(str(R.string.alarm_options_title)) })

        pressBackDispatcher()
        assertTrue("Alarms tab reflects updated row", pumpUntil { present("1 08:15 Weekends ✓") })
    }

    @Test
    fun timerEntryDigitsSurviveRecreationAndOkStartsRealTimer() {
        composeRule.waitForIdle()
        press(KeyEvent.KEYCODE_CALL)
        assertTrue(pumpUntil { present("0:00") })

        listOf(1, 2, 5).forEach { press(digit(it)) } // 1:25 = 85s
        assertTrue("125 grouped as 1:25", present("1:25"))

        composeRule.activityRule.scenario.recreate()
        settle()

        assertTrue("typed duration survived recreation", pumpUntil { present("1:25") })
        assertEquals(Screen.TimerEntry, activity.navigator.current)

        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("timer started in real machine", pumpUntil { machine.timers.value.size == 1 })
        assertEquals(85_000L, machine.timers.value.single().durationMs)
        assertTrue("returned to Timers tab", pumpUntil { present("Timer · ", substring = true) })
    }

    // -- focus memory & clamping -----------------------------------------------

    @Test
    fun alarmsTabFocusMemorySurvivesTabRoundTripAndClampsAfterDeletingLastAlarm() {
        seedAlarms(
            alarm("a1", 6, 0),
            alarm("a2", 8, 0),
            alarm("a3", 12, 0),
        )
        composeRule.waitForIdle()

        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(pumpUntil { present("1 06:00 Daily ✓") && present("3 12:00 Daily ✓") })

        // Move focus from first alarm (06:00) down twice to third alarm (12:00).
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_DOWN)

        // Leave to Stopwatch and return to Alarms.
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(pumpUntil { present(str(R.string.stopwatch_start)) })
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue(pumpUntil { present("3 12:00 Daily ✓") })

        // `*` must open More for the remembered 12:00 alarm.
        press(KeyEvent.KEYCODE_STAR)
        assertTrue(
            "More opened for remembered 12:00 alarm",
            pumpUntil { present(str(R.string.alarm_options_title)) && present("12:00", substring = true) },
        )

        // Delete 12:00 and return to Alarms tab.
        press(digit(2)) // Delete
        assertTrue(pumpUntil { present(str(R.string.alarm_delete_title)) })
        composeRule.onNodeWithText(str(R.string.alarm_delete_confirm)).performClick()
        settle()

        assertTrue("a3 deleted from Room", pumpUntil { runBlocking { repository.findById("a3") } == null })
        assertTrue(
            "returned to Alarms tab with a3 removed from UI",
            pumpUntil { present("2 08:00 Daily ✓") && !present("3 12:00 Daily ✓") },
        )
        settle()
        assertNull(runBlocking { repository.findById("a3") })

        // Focus must clamp to the new last alarm (08:00), verified via `*`.
        press(KeyEvent.KEYCODE_STAR)
        assertTrue(
            "clamped focus now targets 08:00",
            pumpUntil { present(str(R.string.alarm_options_title)) && present("08:00", substring = true) },
        )
    }

    @Test
    fun alarmsTabLeadingNewAlarmRowOpensSettingsOnStarAndEditorOnOk() {
        seedAlarms(alarm("a1", 6, 0))
        composeRule.waitForIdle()

        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(pumpUntil { present("1 06:00 Daily ✓") })

        // Move up from first alarm onto the leading "New alarm" row.
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("hint bar switches to Settings on New alarm row", pumpUntil { present(str(R.string.hint_settings)) })

        // `*` on the New alarm row delegates to Home's Settings, not AlarmMore.
        press(KeyEvent.KEYCODE_STAR)
        assertTrue("Settings opened", pumpUntil { present("Snooze length", substring = true) })
        pressBackDispatcher()
        assertTrue("returned to Alarms tab", pumpUntil { present("1 06:00 Daily ✓") })

        // Focus is still on the leading New alarm row; OK pushes New alarm editor.
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("New alarm editor opened", pumpUntil { present(str(R.string.alarm_new_title)) && present("07:00") })
    }
}
