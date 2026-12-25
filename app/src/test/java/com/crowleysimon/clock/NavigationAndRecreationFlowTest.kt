package com.crowleysimon.clock

import android.content.Context
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.timeractivity.TimerActivityRobot
import com.crowleysimon.clock.testing.robots.timeractivity.activeTab
import com.crowleysimon.clock.testing.robots.timeractivity.currentScreen
import com.crowleysimon.clock.testing.robots.timeractivity.pressBackDispatcher
import com.crowleysimon.clock.testing.robots.timeractivity.recreateActivity
import com.crowleysimon.clock.testing.robots.timeractivity.seedAlarms
import com.crowleysimon.clock.ui.nav.HomeTab
import com.crowleysimon.clock.ui.nav.Screen
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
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
    val app = ClockAppRobot()

    @Inject lateinit var dao: AlarmDao

    @Inject lateinit var repository: AlarmRepository

    @Inject lateinit var machine: ClockStateMachine

    private val clock = TimerActivityRobot(app, defaultTimeoutMillis = 10_000)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context.getString(id)

    @Before
    fun setUp() {
        hiltRule.inject()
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
        clock.waitForIdle()
        // Move to Stopwatch tab before opening Settings.
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(clock.pumpUntil { clock.present(str(R.string.alarm_new_row)) })
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(clock.pumpUntil { clock.present(str(R.string.stopwatch_start)) })

        clock.press(KeyEvent.KEYCODE_STAR)
        assertTrue("Settings opened", clock.pumpUntil { clock.present("Snooze length", substring = true) })

        clock.press(clock.digit(7)) // Licences
        assertTrue("Licences opened", clock.pumpUntil { clock.present("Dagger/Hilt", substring = true) })

        clock.pressBackDispatcher()
        assertTrue("first Back returned to Settings", clock.pumpUntil { clock.present("Snooze length", substring = true) })
        assertFalse("Licences is gone", clock.present("Dagger/Hilt", substring = true))

        clock.pressBackDispatcher()
        assertTrue("second Back returned to Stopwatch tab", clock.pumpUntil { clock.present(str(R.string.stopwatch_start)) })
        assertEquals(HomeTab.STOPWATCH, clock.activeTab)
        assertEquals(Screen.Home, clock.currentScreen)
    }

    @Test
    fun backDispatcherUnwindsAlarmEditAndMoreBackToAlarmsTab() {
        clock.seedAlarms(dao, alarm("dawn", 6, 30, repeat = Repeat.WEEKDAYS.name))
        clock.waitForIdle()

        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("seeded alarm loaded", clock.pumpUntil { clock.present("1 06:30 Weekdays ✓") })

        clock.press(KeyEvent.KEYCODE_STAR)
        assertTrue("Alarm options opened", clock.pumpUntil { clock.present(str(R.string.alarm_options_title)) })

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER) // Edit
        assertTrue("Edit alarm opened", clock.pumpUntil { clock.present(str(R.string.alarm_edit_title)) && clock.present("06:30") })

        clock.pressBackDispatcher()
        assertTrue("Back popped Edit to Alarm options", clock.pumpUntil { clock.present(str(R.string.alarm_options_title)) })

        clock.pressBackDispatcher()
        assertTrue("Back popped Alarm options to Alarms tab", clock.pumpUntil { clock.present("1 06:30 Weekdays ✓") })
        assertEquals(Screen.Home, clock.currentScreen)
        assertEquals(HomeTab.ALARMS, clock.activeTab)
    }

    // -- Activity recreation (config change) -----------------------------------

    @Test
    fun activeTabSurvivesActivityRecreation() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Alarms
        assertTrue(clock.pumpUntil { clock.present(str(R.string.alarm_new_row)) })

        clock.recreateActivity()
        assertTrue("Alarms tab survived recreation", clock.pumpUntil { clock.present(str(R.string.alarm_new_row)) })
        assertEquals(HomeTab.ALARMS, clock.activeTab)

        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Stopwatch
        assertTrue(clock.pumpUntil { clock.present(str(R.string.stopwatch_start)) })

        clock.recreateActivity()
        assertTrue("Stopwatch tab survived recreation", clock.pumpUntil { clock.present(str(R.string.stopwatch_start)) })
        assertEquals(HomeTab.STOPWATCH, clock.activeTab)
    }

    @Test
    fun deepSettingsBackStackSurvivesRecreationAndUnwindsCleanly() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_STAR)
        assertTrue(clock.pumpUntil { clock.present("Snooze length", substring = true) })
        clock.press(clock.digit(7)) // Licences
        assertTrue(clock.pumpUntil { clock.present("Dagger/Hilt", substring = true) })

        clock.recreateActivity()

        assertTrue("Licences survived recreation", clock.pumpUntil { clock.present("Dagger/Hilt", substring = true) })
        assertEquals(Screen.Licences, clock.currentScreen)

        clock.pressBackDispatcher()
        assertTrue("Back after recreation reaches Settings", clock.pumpUntil { clock.present("Snooze length", substring = true) })
        assertEquals(Screen.Settings, clock.currentScreen)

        clock.pressBackDispatcher()
        assertTrue("second Back reaches Home Timers", clock.pumpUntil { clock.present(str(R.string.timer_new_row)) })
        assertEquals(Screen.Home, clock.currentScreen)
    }

    @Test
    fun editingExistingAlarmPreservesChangesAcrossRecreationAndSavesToRoom() {
        clock.seedAlarms(dao, alarm("work", 6, 30, repeat = Repeat.WEEKDAYS.name))
        clock.waitForIdle()

        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(clock.pumpUntil { clock.present("1 06:30 Weekdays ✓") })

        clock.press(KeyEvent.KEYCODE_STAR)
        assertTrue(clock.pumpUntil { clock.present(str(R.string.alarm_options_title)) })
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(clock.pumpUntil { clock.present(str(R.string.alarm_edit_title)) && clock.present("06:30") })

        // Replace stored 06:30 with 08:15 and cycle repeat Weekdays -> Weekends.
        clock.press(KeyEvent.KEYCODE_BACK)
        assertTrue("seed cleared", clock.pumpUntil { clock.present("0:00") })
        listOf(0, 8, 1, 5).forEach { clock.press(clock.digit(it)) }
        assertTrue("08:15 typed", clock.present("08:15"))
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Weekdays -> Weekends
        assertTrue("repeat moved to Weekends", clock.pumpUntil { clock.present(str(R.string.repeat_weekends)) })

        clock.recreateActivity()

        assertTrue("edited time survived recreation", clock.pumpUntil { clock.present("08:15") })
        assertTrue("edited repeat survived recreation", clock.pumpUntil { clock.present(str(R.string.repeat_weekends)) })

        // Save after recreation and verify real Room + unwind to Alarms tab.
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(
            "saved edit reached Room",
            clock.pumpUntil {
                val saved = runBlocking { repository.findById("work") }
                saved?.hour == 8 && saved.minute == 15 && saved.repeat == Repeat.WEEKENDS.name
            },
        )
        assertTrue("popped back to Alarm options", clock.pumpUntil { clock.present(str(R.string.alarm_options_title)) })

        clock.pressBackDispatcher()
        assertTrue("Alarms tab reflects updated row", clock.pumpUntil { clock.present("1 08:15 Weekends ✓") })
    }

    @Test
    fun timerEntryDigitsSurviveRecreationAndOkStartsRealTimer() {
        clock.waitForIdle()
        clock.press(KeyEvent.KEYCODE_CALL)
        assertTrue(clock.pumpUntil { clock.present("0:00") })

        listOf(1, 2, 5).forEach { clock.press(clock.digit(it)) } // 1:25 = 85s
        assertTrue("125 grouped as 1:25", clock.present("1:25"))

        clock.recreateActivity()

        assertTrue("typed duration survived recreation", clock.pumpUntil { clock.present("1:25") })
        assertEquals(Screen.TimerEntry, clock.currentScreen)

        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("timer started in real machine", clock.pumpUntil { machine.timers.value.size == 1 })
        assertEquals(85_000L, machine.timers.value.single().durationMs)
        assertTrue("returned to Timers tab", clock.pumpUntil { clock.present("Timer · ", substring = true) })
    }

    // -- focus memory & clamping -----------------------------------------------

    @Test
    fun alarmsTabFocusMemorySurvivesTabRoundTripAndClampsAfterDeletingLastAlarm() {
        clock.seedAlarms(
            dao,
            alarm("a1", 6, 0),
            alarm("a2", 8, 0),
            alarm("a3", 12, 0),
        )
        clock.waitForIdle()

        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(clock.pumpUntil { clock.present("1 06:00 Daily ✓") && clock.present("3 12:00 Daily ✓") })

        // Move focus from first alarm (06:00) down twice to third alarm (12:00).
        clock.press(KeyEvent.KEYCODE_DPAD_DOWN)
        clock.press(KeyEvent.KEYCODE_DPAD_DOWN)

        // Leave to Stopwatch and return to Alarms.
        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(clock.pumpUntil { clock.present(str(R.string.stopwatch_start)) })
        clock.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue(clock.pumpUntil { clock.present("3 12:00 Daily ✓") })

        // `*` must open More for the remembered 12:00 alarm.
        clock.press(KeyEvent.KEYCODE_STAR)
        assertTrue(
            "More opened for remembered 12:00 alarm",
            clock.pumpUntil { clock.present(str(R.string.alarm_options_title)) && clock.present("12:00", substring = true) },
        )

        // Delete 12:00 and return to Alarms tab.
        clock.press(clock.digit(2)) // Delete
        assertTrue(clock.pumpUntil { clock.present(str(R.string.alarm_delete_title)) })
        clock.clickText(str(R.string.alarm_delete_confirm))
        clock.settle()

        assertTrue("a3 deleted from Room", clock.pumpUntil { runBlocking { repository.findById("a3") } == null })
        assertTrue(
            "returned to Alarms tab with a3 removed from UI",
            clock.pumpUntil { clock.present("2 08:00 Daily ✓") && !clock.present("3 12:00 Daily ✓") },
        )
        clock.settle()
        assertNull(runBlocking { repository.findById("a3") })

        // Focus must clamp to the new last alarm (08:00), verified via `*`.
        clock.press(KeyEvent.KEYCODE_STAR)
        assertTrue(
            "clamped focus now targets 08:00",
            clock.pumpUntil { clock.present(str(R.string.alarm_options_title)) && clock.present("08:00", substring = true) },
        )
    }

    @Test
    fun alarmsTabLeadingNewAlarmRowOpensSettingsOnStarAndEditorOnOk() {
        clock.seedAlarms(dao, alarm("a1", 6, 0))
        clock.waitForIdle()

        clock.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(clock.pumpUntil { clock.present("1 06:00 Daily ✓") })

        // Move up from first alarm onto the leading "New alarm" row.
        clock.press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("hint bar switches to Settings on New alarm row", clock.pumpUntil { clock.present(str(R.string.hint_settings)) })

        // `*` on the New alarm row delegates to Home's Settings, not AlarmMore.
        clock.press(KeyEvent.KEYCODE_STAR)
        assertTrue("Settings opened", clock.pumpUntil { clock.present("Snooze length", substring = true) })
        clock.pressBackDispatcher()
        assertTrue("returned to Alarms tab", clock.pumpUntil { clock.present("1 06:00 Daily ✓") })

        // Focus is still on the leading New alarm row; OK pushes New alarm editor.
        clock.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("New alarm editor opened", clock.pumpUntil { clock.present(str(R.string.alarm_new_title)) && clock.present("07:00") })
    }
}
