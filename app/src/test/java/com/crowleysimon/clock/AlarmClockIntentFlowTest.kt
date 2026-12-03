package com.crowleysimon.clock

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.provider.AlarmClock
import androidx.test.core.app.ApplicationProvider
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.service.ClockService
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.ui.nav.HomeTab
import com.crowleysimon.clock.ui.nav.Screen
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.util.Calendar
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class AlarmClockIntentFlowTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject lateinit var machine: ClockStateMachine

    @Inject lateinit var dao: AlarmDao

    private val appShadow
        get() = shadowOf(ApplicationProvider.getApplicationContext<Application>())

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    private fun launch(intent: Intent): ActivityController<MainActivity> =
        Robolectric.buildActivity(MainActivity::class.java, intent).setup()

    private fun pumpUntil(timeoutMillis: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
        return condition()
    }

    @Test
    fun showAlarmsNavigatesToAlarmsTab() {
        val controller = launch(Intent(AlarmClock.ACTION_SHOW_ALARMS))
        val activity = controller.get()

        assertEquals(Screen.Home, activity.navigator.current)
        assertEquals(HomeTab.ALARMS, activity.navigator.activeTab)
        assertFalse(activity.isFinishing)
    }

    @Test
    fun showTimersNavigatesToTimersTabAndPopsPushedScreensOnNewIntent() {
        val controller = launch(Intent(AlarmClock.ACTION_SHOW_ALARMS))
        val activity = controller.get()
        activity.navigator.push(Screen.Settings)
        assertEquals(Screen.Settings, activity.navigator.current)

        controller.newIntent(Intent(AlarmClock.ACTION_SHOW_TIMERS))

        assertEquals(Screen.Home, activity.navigator.current)
        assertEquals(HomeTab.TIMERS, activity.navigator.activeTab)
    }

    @Test
    fun setTimerWithValidLengthStartsTimerAndShowsTimersTab() {
        appShadow.clearStartedServices()
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, 120)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "Pasta")

        val controller = launch(intent)
        val activity = controller.get()

        assertEquals(Screen.Home, activity.navigator.current)
        assertEquals(HomeTab.TIMERS, activity.navigator.activeTab)
        assertFalse(activity.isFinishing)
        assertEquals(1, machine.timers.value.size)
        assertEquals(120_000L, machine.timers.value.single().durationMs)
        assertEquals(
            ClockService::class.java.name,
            appShadow.nextStartedService?.component?.className,
        )
    }

    @Test
    fun setTimerWithSkipUiStartsTimerAndFinishesActivity() {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, 45)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)

        val controller = launch(intent)
        val activity = controller.get()

        assertTrue(activity.isFinishing)
        assertEquals(1, machine.timers.value.size)
        assertEquals(45_000L, machine.timers.value.single().durationMs)
    }

    @Test
    fun setTimerWithoutValidLengthOpensTimerEntryWithoutStarting() {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)

        val controller = launch(intent)
        val activity = controller.get()

        assertFalse(activity.isFinishing)
        assertTrue(machine.timers.value.isEmpty())
        assertEquals(HomeTab.TIMERS, activity.navigator.activeTab)
        assertEquals(Screen.TimerEntry, activity.navigator.current)
    }

    @Test
    fun setAlarmWithValidTimeCreatesEnabledAlarmAndShowsAlarmsTab() {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, 6)
            .putExtra(AlarmClock.EXTRA_MINUTES, 30)
            .putIntegerArrayListExtra(
                AlarmClock.EXTRA_DAYS,
                arrayListOf(
                    Calendar.MONDAY,
                    Calendar.TUESDAY,
                    Calendar.WEDNESDAY,
                    Calendar.THURSDAY,
                    Calendar.FRIDAY,
                ),
            )

        val controller = launch(intent)
        val activity = controller.get()

        assertEquals(Screen.Home, activity.navigator.current)
        assertEquals(HomeTab.ALARMS, activity.navigator.activeTab)
        assertFalse(activity.isFinishing)
        assertTrue(
            "alarm persisted to Room",
            pumpUntil { runBlocking { dao.observeAll().first().size == 1 } },
        )
        val saved = runBlocking { dao.observeAll().first().single() }
        assertEquals(6, saved.hour)
        assertEquals(30, saved.minute)
        assertEquals(Repeat.WEEKDAYS.name, saved.repeat)
        assertTrue(saved.enabled)
    }

    @Test
    fun setAlarmWithSkipUiSavesAlarmAndFinishesActivity() {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, 8)
            .putExtra(AlarmClock.EXTRA_MINUTES, 15)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)

        val controller = launch(intent)
        val activity = controller.get()

        assertTrue(activity.isFinishing)
        assertTrue(
            "alarm persisted to Room",
            pumpUntil { runBlocking { dao.observeAll().first().size == 1 } },
        )
        val saved = runBlocking { dao.observeAll().first().single() }
        assertEquals(8, saved.hour)
        assertEquals(15, saved.minute)
        assertEquals(Repeat.ONCE.name, saved.repeat)
        assertTrue(saved.enabled)
    }

    @Test
    fun setAlarmWithoutTimeOpensAlarmEditorOnAlarmsTab() {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)

        val controller = launch(intent)
        val activity = controller.get()

        assertFalse(activity.isFinishing)
        assertEquals(HomeTab.ALARMS, activity.navigator.activeTab)
        assertEquals(Screen.AlarmEdit(alarmId = null), activity.navigator.current)
        assertEquals(0, runBlocking { dao.count() })
    }

    @Test
    fun savedInstanceStatePreventsReprocessingIntentOnRecreation() {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, 60)

        val controller = launch(intent)
        assertEquals(1, machine.timers.value.size)

        val savedState = Bundle()
        controller.saveInstanceState(savedState)
        controller.destroy()

        val recreated = Robolectric.buildActivity(MainActivity::class.java, intent)
            .create(savedState)
            .start()
            .resume()
            .get()

        assertEquals(1, machine.timers.value.size)
        assertEquals(HomeTab.TIMERS, recreated.navigator.activeTab)
    }

    @Test
    fun onNewIntentHandlesSetAlarmWhileActivityIsRunning() {
        val controller = launch(Intent(Intent.ACTION_MAIN))
        val activity = controller.get()
        assertEquals(HomeTab.TIMERS, activity.navigator.activeTab)

        controller.newIntent(
            Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, 9)
                .putExtra(AlarmClock.EXTRA_MINUTES, 0),
        )

        assertEquals(Screen.Home, activity.navigator.current)
        assertEquals(HomeTab.ALARMS, activity.navigator.activeTab)
        assertTrue(
            "alarm persisted to Room",
            pumpUntil { runBlocking { dao.observeAll().first().size == 1 } },
        )
        val saved = runBlocking { dao.observeAll().first().single() }
        assertEquals(9, saved.hour)
        assertEquals(0, saved.minute)
    }
}
