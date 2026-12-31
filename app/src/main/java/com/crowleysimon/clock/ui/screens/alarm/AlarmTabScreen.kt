package com.crowleysimon.clock.ui.screens.alarm

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.alarm.AlarmRules
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.data.AlarmEntity
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.HardwareKey
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.EmptyState
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.HardwareSwitch
import com.crowleysimon.family.ui.components.Softkey
import com.crowleysimon.family.ui.components.SoftkeyBar
import com.crowleysimon.family.ui.icons.FamilyIcons
import com.crowleysimon.family.ui.input.numberedLabel
import com.crowleysimon.family.ui.input.shortcutNumberFor
import com.crowleysimon.family.ui.theme.FamilyTheme
import java.time.Instant

/**
 * The Alarms tab (v2 Flush Tonal Rail): displays alarm rows directly with `1–9`
 * shortcuts and compact [HardwareSwitch] toggles. Creating a new alarm uses
 * `Call` (never duplicated as a list row); `*` opens the focused alarm's More
 * menu (or Settings when the list is empty).
 */
@Composable
fun AlarmTabScreen(
    connection: ClockConnection,
    navigator: Navigator,
    controller: AppController,
    modifier: Modifier = Modifier,
) {
    val alarms by connection.alarms.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val listFocus = remember { FocusRequester() }
    val emptyFocus = remember { FocusRequester() }
    val overrideOwner = remember { Any() }

    LaunchedEffect(alarms.size) {
        selected = selected.coerceIn(0, alarms.lastIndex.coerceAtLeast(0))
    }

    LaunchedEffect(alarms.isEmpty()) {
        if (alarms.isEmpty()) {
            emptyFocus.requestFocus()
        }
    }

    DisposableEffect(controller, selected, alarms) {
        controller.setKeyOverride(overrideOwner) { key ->
            when (key) {
                HardwareKey.Call -> {
                    navigator.push(Screen.AlarmEdit(alarmId = null))
                    true
                }

                HardwareKey.Star -> {
                    val alarm = alarms.getOrNull(selected)
                    if (alarm != null) {
                        navigator.push(Screen.AlarmMore(alarmId = alarm.id))
                        true
                    } else {
                        false
                    }
                }

                else -> false
            }
        }
        onDispose { controller.clearKeyOverride(overrideOwner) }
    }

    val toggleAlarm: (AlarmEntity) -> Unit = { alarm ->
        connection.setAlarmEnabled(alarm.id, enabled = !alarm.enabled)
    }

    val focusedAlarm = alarms.getOrNull(selected)
    val colors = FamilyTheme.colors

    Column(modifier = modifier.fillMaxSize().testTag("alarms-tab")) {
        if (alarms.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.alarms_empty),
                subtitle = stringResource(R.string.alarms_empty_hint),
                icon = FamilyIcons.Alarm,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(emptyFocus)
                    .focusable(),
            )
        } else {
            val indexById = remember(alarms) {
                alarms.mapIndexed { idx, alarm -> alarm.id to idx }.toMap()
            }
            DpadList(
                items = alarms,
                keyOf = { it.id },
                selectedIndex = selected,
                onSelectedIndexChange = { selected = it },
                onConfirm = toggleAlarm,
                numberedItems = alarms.size.coerceAtMost(9),
                firstNumberedIndex = 0,
                modifier = Modifier.weight(1f),
                focusRequester = listFocus,
            ) { alarm, focused ->
                val position = indexById[alarm.id] ?: -1
                val label = numberedLabel(position, rowText(alarm))
                val semantic = if (alarm.enabled) {
                    stringResource(R.string.alarm_row_enabled, label)
                } else {
                    label
                }
                val timeText = AlarmRules.display(alarm.hour, alarm.minute)
                val scheduleText = scheduleSubtitle(alarm)
                FocusableRow(
                    focused = focused,
                    shortcutNumber = shortcutNumberFor(position),
                    hideShortcutSemantics = true,
                    onClick = { toggleAlarm(alarm) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clearAndSetSemantics { text = AnnotatedString(semantic) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = timeText,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = if (alarm.enabled) {
                                    colors.textPrimary
                                } else {
                                    colors.textSecondary
                                },
                                maxLines = 1,
                            )
                            if (scheduleText != null) {
                                Text(
                                    text = scheduleText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (focused) {
                                        colors.textSecondaryFocused
                                    } else {
                                        colors.textSecondary
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        HardwareSwitch(
                            checked = alarm.enabled,
                            onCheckedChange = null,
                        )
                    }
                }
            }
        }
        SoftkeyBar(
            left = Softkey(
                key = "Call",
                label = stringResource(R.string.hint_new_alarm),
                onClick = { navigator.push(Screen.AlarmEdit(alarmId = null)) },
            ),
            center = Softkey(
                key = "*",
                label = stringResource(
                    if (focusedAlarm == null) R.string.hint_settings else R.string.hint_more,
                ),
                onClick = {
                    val alarm = focusedAlarm
                    if (alarm != null) {
                        navigator.push(Screen.AlarmMore(alarmId = alarm.id))
                    } else {
                        navigator.push(Screen.Settings)
                    }
                },
            ),
        )
    }
}

/** `07:30 Daily`, or `08:45 Today · Once` for a one-shot alarm. */
@Composable
private fun rowText(alarm: AlarmEntity): String {
    val repeatLabel = repeatLabelRes(alarm.repeat)?.let { stringResource(it) }
    val time = AlarmRules.display(alarm.hour, alarm.minute)
    val onceDay = if (alarm.repeat == Repeat.ONCE.name) {
        val clock = LocalClock.current
        val now = clock.instant().atZone(clock.zone)
        val nextDay = AlarmRules.nextFire(alarm.hour, alarm.minute, Repeat.ONCE, now)
            ?.let { Instant.ofEpochMilli(it).atZone(clock.zone).toLocalDate() }
        when (nextDay) {
            now.toLocalDate() -> stringResource(R.string.alarm_day_today)
            now.toLocalDate().plusDays(1) -> stringResource(R.string.alarm_day_tomorrow)
            else -> null
        }
    } else {
        null
    }
    return when {
        repeatLabel == null -> time
        onceDay != null -> stringResource(R.string.alarm_row_once, time, onceDay, repeatLabel)
        else -> stringResource(R.string.alarm_row, time, repeatLabel)
    }
}

/** Schedule subtitle rendered beneath the bold time (`Daily`, `Today · Once`). */
@Composable
private fun scheduleSubtitle(alarm: AlarmEntity): String? {
    val repeatLabel = repeatLabelRes(alarm.repeat)?.let { stringResource(it) } ?: return null
    val onceDay = if (alarm.repeat == Repeat.ONCE.name) {
        val clock = LocalClock.current
        val now = clock.instant().atZone(clock.zone)
        val nextDay = AlarmRules.nextFire(alarm.hour, alarm.minute, Repeat.ONCE, now)
            ?.let { Instant.ofEpochMilli(it).atZone(clock.zone).toLocalDate() }
        when (nextDay) {
            now.toLocalDate() -> stringResource(R.string.alarm_day_today)
            now.toLocalDate().plusDays(1) -> stringResource(R.string.alarm_day_tomorrow)
            else -> null
        }
    } else {
        null
    }
    return if (onceDay != null) "$onceDay · $repeatLabel" else repeatLabel
}

/** The repeat label's resource, or null for an unknown stored value. */
@Composable
internal fun repeatLabelRes(repeat: String): Int? = when (repeat) {
    Repeat.ONCE.name -> R.string.repeat_once
    Repeat.DAILY.name -> R.string.repeat_daily
    Repeat.WEEKDAYS.name -> R.string.repeat_weekdays
    Repeat.WEEKENDS.name -> R.string.repeat_weekends
    else -> null
}
