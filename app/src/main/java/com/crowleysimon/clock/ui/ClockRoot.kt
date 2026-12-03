package com.crowleysimon.clock.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.clock.ui.nav.saveKey
import com.crowleysimon.clock.ui.screens.alarm.AlarmEditScreen
import com.crowleysimon.clock.ui.screens.alarm.AlarmMoreScreen
import com.crowleysimon.clock.ui.screens.alarm.AlarmTabScreen
import com.crowleysimon.clock.ui.screens.home.HomeScreen
import com.crowleysimon.clock.ui.screens.licences.LicencesScreen
import com.crowleysimon.clock.ui.screens.settings.SettingsScreen
import com.crowleysimon.clock.ui.screens.timer.TimerEntryScreen

/** The app-wide controller, provided once in MainActivity. */
val LocalAppController = staticCompositionLocalOf<AppController> { error("No app controller") }

/**
 * Root of the single Compose tree (mirrors PodcastsRoot): one Back handler
 * pops one screen, and the top screen renders inside a per-screen saveable
 * state provider (keyed by Screen.saveKey()) so focus memory
 * (rememberSaveable) survives being pushed over. A popped screen's saved
 * state is dropped with it, so the next visit starts fresh.
 */
@Composable
fun ClockRoot(
    navigator: Navigator,
    controller: AppController,
    connection: ClockConnection,
) {
    BackHandler(enabled = navigator.canGoBack) { navigator.pop() }

    val stateHolder = rememberSaveableStateHolder()
    // A popped screen's saved state must go with it: the next visit starts
    // fresh instead of restoring the previous visit's selection/digits.
    DisposableEffect(navigator, stateHolder) {
        navigator.onPop = { popped -> stateHolder.removeState(popped.saveKey()) }
        onDispose { navigator.onPop = null }
    }
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        // Edge-to-edge is enabled in MainActivity; pad the content once at
        // the root so screens stay inside the status bar, side cutouts and
        // the top of the screen. The bottom (navigation bar) inset is left
        // to the HintBar, whose background owns it so its colour runs all
        // the way down to the bottom of the screen; the Surface stays
        // full-bleed so the bars show the theme background.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                    ),
                ),
        ) {
            when (val screen = navigator.current) {
                Screen.Home -> stateHolder.SaveableStateProvider(screen.saveKey()) {
                    HomeScreen(
                        navigator = navigator,
                        controller = controller,
                        connection = connection,
                    )
                }

                Screen.TimerEntry -> stateHolder.SaveableStateProvider(screen.saveKey()) {
                    TimerEntryScreen(connection = connection, navigator = navigator)
                }

                is Screen.AlarmMore -> stateHolder.SaveableStateProvider(screen.saveKey()) {
                    AlarmMoreScreen(
                        connection = connection,
                        navigator = navigator,
                        alarmId = screen.alarmId,
                    )
                }

                is Screen.AlarmEdit -> stateHolder.SaveableStateProvider(screen.saveKey()) {
                    AlarmEditScreen(
                        connection = connection,
                        navigator = navigator,
                        alarmId = screen.alarmId,
                    )
                }

                Screen.Settings -> stateHolder.SaveableStateProvider(screen.saveKey()) {
                    SettingsScreen(connection = connection, navigator = navigator)
                }

                Screen.Licences -> stateHolder.SaveableStateProvider(screen.saveKey()) {
                    LicencesScreen()
                }
            }
        }
    }
}
