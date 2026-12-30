package com.crowleysimon.clock.ui.screens.alarm

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.clock.R
import com.crowleysimon.clock.alarm.AlarmRules
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.family.ui.components.ConfirmDialog
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.ScreenHeader
import com.crowleysimon.family.ui.components.SoftkeyBar
import com.crowleysimon.family.ui.input.numberedSemantics
import com.crowleysimon.family.ui.input.shortcutNumberFor
import com.crowleysimon.family.ui.theme.FamilyTheme

/** One action row of the alarm's More menu. */
private data class AlarmAction(val key: String, val label: String, val action: () -> Unit)

/**
 * The alarms tab's `*` menu: Edit pushes the editor for this alarm, Delete
 * confirms and removes it, and New alarm serves as the fallback entry point
 * alongside the `Call` shortcut.
 */
@Composable
fun AlarmMoreScreen(
    connection: ClockConnection,
    navigator: Navigator,
    alarmId: String,
) {
    val alarms by connection.alarms.collectAsStateWithLifecycle()
    val alarm = remember(alarms, alarmId) { alarms.firstOrNull { it.id == alarmId } }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var confirmDelete by remember { mutableStateOf(false) }

    val actions = listOf(
        AlarmAction("edit", stringResource(R.string.alarm_more_edit)) {
            navigator.push(Screen.AlarmEdit(alarmId = alarmId))
        },
        AlarmAction("delete", stringResource(R.string.alarm_more_delete)) {
            confirmDelete = true
        },
        AlarmAction("new", stringResource(R.string.alarm_new_row)) {
            navigator.push(Screen.AlarmEdit(alarmId = null))
        },
    )
    val numbered = actions.mapIndexed { index, action -> index to action }
    val colors = FamilyTheme.colors

    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(
            title = stringResource(R.string.alarm_options_title),
            subtitle = alarm?.let { AlarmRules.display(it.hour, it.minute) },
        )
        DpadList(
            items = numbered,
            keyOf = { (_, action) -> action.key },
            selectedIndex = selected,
            onSelectedIndexChange = { selected = it },
            onConfirm = { (_, action) -> action.action() },
            numberedItems = numbered.size.coerceAtMost(9),
            modifier = Modifier.weight(1f),
        ) { (index, item), focused ->
            FocusableRow(
                focused = focused,
                shortcutNumber = shortcutNumberFor(index),
                hideShortcutSemantics = true,
                onClick = item.action,
            ) {
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (item.key == "delete") colors.danger else colors.textPrimary,
                    modifier = Modifier.numberedSemantics(index, item.label),
                )
            }
        }
        SoftkeyBar()
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.alarm_delete_title),
            message = stringResource(R.string.alarm_delete_message),
            confirmLabel = stringResource(R.string.alarm_delete_confirm),
            cancelLabel = stringResource(R.string.common_cancel),
            onConfirm = {
                confirmDelete = false
                connection.deleteAlarm(alarmId)
                navigator.pop()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}
