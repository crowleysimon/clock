package com.crowleysimon.clock.ui.screens.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.crowleysimon.clock.R
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.family.ui.components.HomeTabs
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.HomeTab
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.clock.ui.screens.alarm.AlarmTabScreen
import com.crowleysimon.clock.ui.screens.stopwatch.StopwatchScreen
import com.crowleysimon.clock.ui.screens.timer.TimerScreen

private const val TAB_COUNT = 3

/**
 * Home shell: the three tabs live here (podcasts HomeTabs pattern) and cycle
 * with Left/Right wherever focus sits inside the screen. Each tab's content is
 * wrapped in this screen's own saveable state provider, keyed by tab, so a
 * tab's `rememberSaveable` selection survives leaving composition — the root's
 * provider is keyed once per `Screen.Home` and would otherwise drop it.
 */
@Composable
fun HomeScreen(
    navigator: Navigator,
    controller: AppController,
    connection: ClockConnection,
) {
    val activeTab = navigator.activeTab.index
    val tabState = rememberSaveableStateHolder()
    val cycleTab: (Int) -> Unit = { step ->
        navigator.selectTab(HomeTab.fromIndex((activeTab + step + TAB_COUNT) % TAB_COUNT))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    (event.key == Key.DirectionLeft || event.key == Key.DirectionRight)
                ) {
                    cycleTab(if (event.key == Key.DirectionRight) 1 else -1)
                    true
                } else {
                    false
                }
            },
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        HomeTabs(
            labels = listOf(
                stringResource(R.string.tab_timers),
                stringResource(R.string.tab_alarms),
                stringResource(R.string.tab_stopwatch),
            ),
            selectedIndex = activeTab,
            onSelect = { index -> navigator.selectTab(HomeTab.fromIndex(index)) },
        )
        when (activeTab) {
            0 -> tabState.SaveableStateProvider("timers") {
                TimerScreen(
                    connection = connection,
                    navigator = navigator,
                    modifier = Modifier.weight(1f),
                )
            }

            1 -> tabState.SaveableStateProvider("alarms") {
                AlarmTabScreen(
                    connection = connection,
                    navigator = navigator,
                    controller = controller,
                    modifier = Modifier.weight(1f),
                )
            }

            else -> tabState.SaveableStateProvider("stopwatch") {
                StopwatchScreen(
                    connection = connection,
                    onSettings = { navigator.push(Screen.Settings) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
