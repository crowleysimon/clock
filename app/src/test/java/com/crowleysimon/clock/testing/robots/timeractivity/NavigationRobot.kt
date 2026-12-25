package com.crowleysimon.clock.testing.robots.timeractivity

import com.crowleysimon.clock.data.AlarmDao
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.ui.nav.HomeTab
import com.crowleysimon.clock.ui.nav.Screen
import kotlinx.coroutines.runBlocking

/** Activity lifecycle, dispatcher, navigator and real-Room navigation support. */

val TimerActivityRobot.activeTab: HomeTab
    get() = clockApp.activity.navigator.activeTab

val TimerActivityRobot.currentScreen: Screen
    get() = clockApp.activity.navigator.current

fun TimerActivityRobot.pressBackDispatcher() {
    clockApp.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    settle()
}

fun TimerActivityRobot.recreateActivity() {
    clockApp.recreateActivity()
    settle()
}

fun TimerActivityRobot.popNavigator() {
    runOnUiThread { clockApp.activity.navigator.pop() }
}

fun TimerActivityRobot.seedAlarms(dao: AlarmDao, vararg alarms: AlarmEntity) {
    runBlocking { alarms.forEach { dao.upsert(it) } }
    waitForIdle()
}
