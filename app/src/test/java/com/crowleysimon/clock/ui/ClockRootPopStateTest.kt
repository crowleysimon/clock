package com.crowleysimon.clock.ui

import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.testing.FakeRinger
import com.crowleysimon.clock.testing.MutableClock
import com.crowleysimon.clock.testing.robots.ClockRootRobot
import com.crowleysimon.clock.testing.robots.ScreenTestHarness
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
 * A pushed screen owns a rememberSaveable selection; popping it must drop
 * that saved state so the next visit starts fresh, not on the row left behind.
 */
@RunWith(RobolectricTestRunner::class)
class ClockRootPopStateTest {
    @get:Rule
    val harness = ScreenTestHarness()

    private val clock = MutableClock(nowMillis = 1_000)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val machine = ClockStateMachine(
        scope = scope,
        clock = clock,
        ringer = FakeRinger(),
        tickIntervalMs = 10,
    )
    private val connection = ClockConnection(
        context = androidx.test.core.app.ApplicationProvider.getApplicationContext(),
        machine = machine,
        launchService = { /* no service in UI tests */ },
    )
    private val navigator = Navigator()
    private val controller = AppController(navigator)
    private val robot = ClockRootRobot(harness)

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun settingsSelectionIsDroppedWhenPopped() {
        robot.showRoot(
            clock = clock,
            connection = connection,
            controller = controller,
            navigator = navigator,
        )
        robot.awaitTimerHome()

        robot.openSettings(controller)

        // Move to Exact alarms: the adjust hint disappears and records selection.
        robot.pressDownWithIdle()
        robot.pressDownWithIdle()
        robot.assertAdjustHintAbsent()

        robot.systemBack()
        robot.awaitTimerHome()

        robot.openSettings(controller)
        // A fresh visit restores row 1 and its visible adjust hint.
        robot.assertAdjustHintDisplayed()
    }
}
