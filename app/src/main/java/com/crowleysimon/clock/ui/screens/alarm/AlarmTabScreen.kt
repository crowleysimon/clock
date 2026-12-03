package com.crowleysimon.clock.ui.screens.alarm

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.Hint
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.components.Keycap
import com.crowleysimon.family.ui.icons.FamilyIcons
import com.crowleysimon.family.ui.input.numberedLabel
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.HardwareKey
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import java.time.Instant

/**
 * The Alarms tab: a leading "New alarm" row (the Timers tab's affordance,
 * mirrored) above the alarm rows `07:30 Daily ✓` (muted when disabled), which
 * keep their own 1-9 numbers and their 1-9 digit shortcuts. The tab opens on
 * the first alarm so OK still toggles immediately — toggling is this tab's
 * job; with no alarms the leading row is the only row and holds focus. OK on
 * the leading row pushes the editor, `*` opens the focused alarm's More menu
 * (Settings while the leading row is focused) and Call starts a NEW alarm.
 * The key overrides live here while composed — they win over the controller's
 * Home defaults (Call → timer entry, `*` → settings).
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
    // Freezes the open-on-the-first-alarm rule the moment the user navigates
    // themselves, so a placement they chose is clamped, never overridden.
    var moved by rememberSaveable { mutableStateOf(false) }
    val listFocus = remember { FocusRequester() }
    val overrideOwner = remember { Any() }

    val rows = remember(alarms) {
        listOf(AlarmDisplayRow()) +
            alarms.mapIndexed { index, alarm -> AlarmDisplayRow(alarm, index) }
    }

    LaunchedEffect(alarms.size) {
        selected = if (moved) {
            selected.coerceIn(0, rows.lastIndex)
        } else {
            minOf(1, alarms.size)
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
                    val alarm = rows.getOrNull(selected)?.alarm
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

    val activate: (AlarmDisplayRow) -> Unit = { row ->
        val alarm = row.alarm
        if (alarm == null) {
            navigator.push(Screen.AlarmEdit(alarmId = null))
        } else {
            connection.setAlarmEnabled(alarm.id, enabled = !alarm.enabled)
        }
    }

    // The row that decides what OK and `*` mean right now: an alarm row, or
    // the leading New alarm row (which has no alarm behind it).
    val focusedAlarm = rows.getOrNull(selected)?.alarm

    Column(modifier = modifier.fillMaxSize().testTag("alarms-tab")) {
        DpadList(
            items = rows,
            keyOf = { row -> row.alarm?.id ?: "new" },
            selectedIndex = selected,
            onSelectedIndexChange = { selected = it; moved = true },
            onConfirm = activate,
            numberedItems = alarms.size.coerceAtMost(9),
            // Row 0 is the unnumbered "New alarm" row, so digit 1 is alarm 1.
            firstNumberedIndex = 1,
            modifier = Modifier.weight(1f),
            focusRequester = listFocus,
        ) { row, focused ->
            FocusableRow(focused = focused, onClick = { activate(row) }) {
                val alarm = row.alarm
                if (alarm == null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                        ) {
                            Icon(
                                imageVector = FamilyIcons.Add,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = stringResource(R.string.alarm_new_row),
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                } else {
                    val label = numberedLabel(row.position, rowText(alarm))
                    val semantic = if (alarm.enabled) {
                        stringResource(R.string.alarm_row_enabled, label)
                    } else {
                        label
                    }
                    val timeText = AlarmRules.display(alarm.hour, alarm.minute)
                    val scheduleText = scheduleSubtitle(alarm)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clearAndSetSemantics { text = AnnotatedString(semantic) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (row.position in 0..8) {
                            Keycap(
                                label = (row.position + 1).toString(),
                                muted = !alarm.enabled,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = timeText,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = if (alarm.enabled) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                            )
                            if (scheduleText != null) {
                                Text(
                                    text = scheduleText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        val pillShape = RoundedCornerShape(999.dp)
                        Box(
                            modifier = Modifier
                                .background(
                                    color = if (alarm.enabled) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    },
                                    shape = pillShape,
                                )
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = stringResource(
                                    if (alarm.enabled) R.string.common_on else R.string.common_off,
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = if (alarm.enabled) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        HintBar(
            hints = listOf(
                Hint(
                    key = "Call",
                    label = stringResource(R.string.hint_new_alarm),
                    onClick = { navigator.push(Screen.AlarmEdit(alarmId = null)) },
                ),
                Hint(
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
            ),
        )
    }
}

/**
 * One row in the alarms list: the leading "New alarm" row (`alarm == null`,
 * carrying no number) or an alarm plus the 0-based position that both prints
 * its `1`-`9` label and picks it out of the digit shortcuts.
 */
private data class AlarmDisplayRow(val alarm: AlarmEntity? = null, val position: Int = -1)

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
