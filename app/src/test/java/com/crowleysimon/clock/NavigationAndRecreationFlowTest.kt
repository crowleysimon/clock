package com.crowleysimon.clock

import android.view.KeyEvent
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.robots.AlarmsRobot
import com.crowleysimon.clock.testing.robots.ClockAppRobot
import com.crowleysimon.clock.testing.robots.HomeRobot
import com.crowleysimon.clock.testing.robots.SettingsRobot
import com.crowleysimon.clock.testing.robots.StopwatchRobot
import com.crowleysimon.clock.testing.robots.TimerEntryRobot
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
    val app = ClockAppRobot(defaultTimeoutMillis = 10_000)

    private val home = HomeRobot(app)
    private val alarms = AlarmsRobot(app)
    private val timerEntry = TimerEntryRobot(app)
    private val stopwatch = StopwatchRobot(app)
    private val settings = SettingsRobot(app)

    @Inject lateinit var dao: AlarmDao

    @Inject lateinit var repository: AlarmRepository

    @Inject lateinit var machine: ClockStateMachine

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
        stopwatch.open(checkAlarmsTab = true)

        settings.open()

        settings.selectRow(7) // Licences
        assertTrue("Licences opened", settings.awaitLicenceEntry("Dagger/Hilt"))

        app.pressBack()
        assertTrue("first Back returned to Settings", settings.awaitOpen())
        assertFalse("Licences is gone", settings.showsLicenceEntry("Dagger/Hilt"))

        app.pressBack()
        assertTrue("second Back returned to Stopwatch tab", stopwatch.awaitStartShown())
        assertEquals(HomeTab.STOPWATCH, app.activeTab)
        assertEquals(Screen.Home, app.currentScreen)
    }

    @Test
    fun backDispatcherUnwindsAlarmEditAndMoreBackToAlarmsTab() {
        alarms.seed(dao, alarm("dawn", 6, 30, repeat = Repeat.WEEKDAYS.name))

        alarms.openTab()
        assertTrue("seeded alarm loaded", alarms.awaitRow("1 06:30 Weekdays ✓"))

        alarms.openMoreMenu()
        assertTrue("Alarm options opened", alarms.awaitMoreMenuOpen())

        alarms.openEditFromMore()
        assertTrue("Edit alarm opened", app.pumpUntil { alarms.isEditorTitleShown() && alarms.showsEditorTime("06:30") })

        app.pressBack()
        assertTrue("Back popped Edit to Alarm options", alarms.awaitMoreMenuOpen())

        app.pressBack()
        assertTrue("Back popped Alarm options to Alarms tab", alarms.awaitRow("1 06:30 Weekdays ✓"))
        assertEquals(Screen.Home, app.currentScreen)
        assertEquals(HomeTab.ALARMS, app.activeTab)
    }

    // -- Activity recreation (config change) -----------------------------------

    @Test
    fun activeTabSurvivesActivityRecreation() {
        app.waitForIdle()
        home.openAlarmsTab()

        app.recreate()
        assertTrue("Alarms tab survived recreation", home.awaitAlarmsTab())
        assertEquals(HomeTab.ALARMS, app.activeTab)

        app.press(KeyEvent.KEYCODE_DPAD_RIGHT) // Stopwatch
        assertTrue(stopwatch.awaitStartShown())

        app.recreate()
        assertTrue("Stopwatch tab survived recreation", stopwatch.awaitStartShown())
        assertEquals(HomeTab.STOPWATCH, app.activeTab)
    }

    @Test
    fun deepSettingsBackStackSurvivesRecreationAndUnwindsCleanly() {
        settings.open()
        settings.selectRow(7) // Licences
        assertTrue(settings.awaitLicenceEntry("Dagger/Hilt"))

        app.recreate()

        assertTrue("Licences survived recreation", settings.awaitLicenceEntry("Dagger/Hilt"))
        assertEquals(Screen.Licences, app.currentScreen)

        app.pressBack()
        assertTrue("Back after recreation reaches Settings", settings.awaitOpen())
        assertEquals(Screen.Settings, app.currentScreen)

        app.pressBack()
        assertTrue("second Back reaches Home Timers", home.awaitTimersTab())
        assertEquals(Screen.Home, app.currentScreen)
    }

    @Test
    fun editingExistingAlarmPreservesChangesAcrossRecreationAndSavesToRoom() {
        alarms.seed(dao, alarm("work", 6, 30, repeat = Repeat.WEEKDAYS.name))

        alarms.openTab()
        assertTrue(alarms.awaitRow("1 06:30 Weekdays ✓"))

        alarms.openMoreMenu()
        assertTrue(alarms.awaitMoreMenuOpen())
        alarms.openEditFromMore()
        assertTrue(app.pumpUntil { alarms.isEditorTitleShown() && alarms.showsEditorTime("06:30") })

        // Replace stored 06:30 with 08:15 and cycle repeat Weekdays -> Weekends.
        alarms.typeTime(0, 8, 1, 5)
        assertTrue("08:15 typed", alarms.showsEditorTime("08:15"))
        alarms.cycleRepeatNext() // Weekdays -> Weekends
        assertTrue("repeat moved to Weekends", alarms.awaitRepeat(app.string(R.string.repeat_weekends)))

        app.recreate()

        assertTrue("edited time survived recreation", alarms.awaitEditorTime("08:15"))
        assertTrue("edited repeat survived recreation", alarms.awaitRepeat(app.string(R.string.repeat_weekends)))

        // Save after recreation and verify real Room + unwind to Alarms tab.
        alarms.save()
        assertTrue(
            "saved edit reached Room",
            app.pumpUntil {
                val saved = runBlocking { repository.findById("work") }
                saved?.hour == 8 && saved.minute == 15 && saved.repeat == Repeat.WEEKENDS.name
            },
        )
        assertTrue("popped back to Alarm options", alarms.awaitMoreMenuOpen())

        app.pressBack()
        assertTrue("Alarms tab reflects updated row", alarms.awaitRow("1 08:15 Weekends ✓"))
    }

    @Test
    fun timerEntryDigitsSurviveRecreationAndOkStartsRealTimer() {
        app.waitForIdle()
        timerEntry.openViaCall()

        timerEntry.typeDigits(1, 2, 5) // 1:25 = 85s
        assertTrue("125 grouped as 1:25", timerEntry.showsDuration("1:25"))

        app.recreate()

        assertTrue("typed duration survived recreation", timerEntry.awaitDuration("1:25"))
        assertEquals(Screen.TimerEntry, app.currentScreen)

        timerEntry.confirm()
        assertTrue("timer started in real machine", app.pumpUntil { machine.timers.value.size == 1 })
        assertEquals(85_000L, machine.timers.value.single().durationMs)
        assertTrue("returned to Timers tab", home.awaitTimerRow())
    }

    // -- focus memory & clamping -----------------------------------------------

    @Test
    fun alarmsTabFocusMemorySurvivesTabRoundTripAndClampsAfterDeletingLastAlarm() {
        alarms.seed(
            dao,
            alarm("a1", 6, 0),
            alarm("a2", 8, 0),
            alarm("a3", 12, 0),
        )

        alarms.openTab()
        assertTrue(app.pumpUntil { alarms.hasRow("1 06:00 Daily ✓") && alarms.hasRow("3 12:00 Daily ✓") })

        // Move focus from first alarm (06:00) down twice to third alarm (12:00).
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)
        app.press(KeyEvent.KEYCODE_DPAD_DOWN)

        // Leave to Stopwatch and return to Alarms.
        app.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(stopwatch.awaitStartShown())
        app.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue(alarms.awaitRow("3 12:00 Daily ✓"))

        // `*` must open More for the remembered 12:00 alarm.
        alarms.openMoreMenu()
        assertTrue(
            "More opened for remembered 12:00 alarm",
            app.pumpUntil { alarms.isMoreMenuOpen() && alarms.showsMoreSubtitle("12:00") },
        )

        // Delete 12:00 and return to Alarms tab.
        alarms.requestDeleteByDigit()
        assertTrue(alarms.awaitDeleteDialog())
        alarms.confirmDelete()

        assertTrue("a3 deleted from Room", app.pumpUntil { runBlocking { repository.findById("a3") } == null })
        assertTrue(
            "returned to Alarms tab with a3 removed from UI",
            app.pumpUntil { alarms.hasRow("2 08:00 Daily ✓") && !alarms.hasRow("3 12:00 Daily ✓") },
        )
        app.settle()
        assertNull(runBlocking { repository.findById("a3") })

        // Focus must clamp to the new last alarm (08:00), verified via `*`.
        alarms.openMoreMenu()
        assertTrue(
            "clamped focus now targets 08:00",
            app.pumpUntil { alarms.isMoreMenuOpen() && alarms.showsMoreSubtitle("08:00") },
        )
    }

    @Test
    fun alarmsTabLeadingNewAlarmRowOpensSettingsOnStarAndEditorOnOk() {
        alarms.seed(dao, alarm("a1", 6, 0))

        alarms.openTab()
        assertTrue(alarms.awaitRow("1 06:00 Daily ✓"))

        // Move up from first alarm onto the leading "New alarm" row.
        app.press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("hint bar switches to Settings on New alarm row", home.awaitSettingsHint())

        // `*` on the New alarm row delegates to Home's Settings, not AlarmMore.
        settings.open()
        app.pressBack()
        assertTrue("returned to Alarms tab", alarms.awaitRow("1 06:00 Daily ✓"))

        // Focus is still on the leading New alarm row; OK pushes New alarm editor.
        app.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue("New alarm editor opened", app.pumpUntil { alarms.isEditorTitleShown() && alarms.showsEditorTime("07:00") })
    }
}
