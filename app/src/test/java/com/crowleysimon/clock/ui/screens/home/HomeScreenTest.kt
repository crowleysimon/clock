package com.crowleysimon.clock.ui.screens.home

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.R
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.data.AlarmRepository
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeAlarmDao
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
import com.crowleysimon.clock.testing.robots.commonscreens.HomeScreenRobot
import com.crowleysimon.clock.testing.testSettingsStore
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.Navigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Home shell rendered on its own: the app title, the three tab labels with
 * the selected one marked, Left/Right cycling with wrap, and each tab's own
 * content actually replacing the last.
 */
@RunWith(RobolectricTestRunner::class)
class HomeScreenTest {
    @get:Rule
    val harness = ScreenTestHarness()
    private val home = HomeScreenRobot(harness)

    private val clock = MutableClock(nowMillis = 1_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dao = FakeAlarmDao()
    private val machine = ClockStateMachine(
        scope = scope,
        clock = clock,
        ringer = FakeRinger(),
        tickIntervalMs = 10,
        alarmRepository = AlarmRepository(dao, clock),
        settings = testSettingsStore(context(), scope),
    )
    private val connection = ClockConnection(
        context = context(),
        machine = machine,
        launchService = { /* no service in UI tests */ },
    )
    private val navigator = Navigator()
    private val controller = AppController(navigator)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun str(id: Int): String = context().getString(id)

    private fun setHome() {
        dao.rows.value = listOf(
            AlarmEntity(
                id = "morning",
                hour = 7,
                minute = 30,
                repeat = Repeat.DAILY.name,
                enabled = true,
                createdAt = 0L,
                updatedAt = 0L,
            ),
        )
        home.render(
            clock = clock,
            navigator = navigator,
            controller = controller,
            connection = connection,
            timersTabTitle = str(R.string.tab_timers),
        )
    }

    @Test
    fun `home opens on the Timers tab with the app title above the tab bar`() {
        setHome()

        home.assertAppTitleIsDisplayed(str(R.string.app_name))
        home.assertTabIsSelected(str(R.string.tab_timers))
        // The Timers tab is the one showing: its "New timer" row is on screen.
        home.assertNewTimerRowIsDisplayed(str(R.string.timer_new_row))
    }

    @Test
    fun `the selected tab is the only one marked selected`() {
        setHome()

        // Exactly one tab carries the selected state; the other two do not.
        home.assertTabIsSelected(str(R.string.tab_timers))
        home.assertTabIsNotSelected(str(R.string.tab_alarms))
        home.assertTabIsNotSelected(str(R.string.tab_stopwatch))
    }

    @Test
    fun `Right cycles to Alarms then Stopwatch and wraps back to Timers`() {
        setHome()

        home.selectNextTab()
        home.assertTabIsSelected(str(R.string.tab_alarms))
        home.assertTabIsNotSelected(str(R.string.tab_timers))

        home.selectNextTab()
        home.assertTabIsSelected(str(R.string.tab_stopwatch))

        home.selectNextTab()
        home.assertTabIsSelected(str(R.string.tab_timers))
    }

    @Test
    fun `Left from the first tab wraps to the last`() {
        setHome()

        home.selectPreviousTab()

        home.assertTabIsSelected(str(R.string.tab_stopwatch))
        home.assertStopwatchElapsedExists()
    }

    @Test
    fun `each tab renders its own content`() {
        setHome()

        home.assertNewTimerRowIsDisplayed(str(R.string.timer_new_row))

        home.selectNextTab()
        home.assertAlarmRowIsDisplayed()
        // The timers tab's row is gone now that the alarms tab is showing.
        home.assertNewTimerRowIsAbsent(str(R.string.timer_new_row))

        home.selectNextTab()
        home.awaitStopwatch()
        home.assertAlarmRowIsAbsent()
    }

    @Test
    fun `the home hint bars advertise only non-obvious shortcuts`() {
        setHome()

        // Timers: Call and `*` are non-obvious; OK and ◀▶ Tabs are omitted.
        home.assertTimerHintsAreDisplayed(
            newTimerHint = str(R.string.hint_new_timer),
            settingsHint = str(R.string.hint_settings),
        )

        // Stopwatch: `*` Settings stays; 1-3 are already printed as Keycaps on rows.
        home.selectStopwatchFromTimers()
        home.assertStopwatchHintsAreDisplayed(str(R.string.hint_settings))
    }
}
