package com.crowleysimon.clock.ui.screens.alarm

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.crowleysimon.family.ui.input.isInitialPress
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.clock.R
import com.crowleysimon.clock.alarm.AlarmRules
import com.crowleysimon.clock.alarm.Repeat
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.timer.DurationInput
import com.crowleysimon.clock.ui.screens.timer.DurationInputSaver
import com.crowleysimon.clock.ui.UnitLabelledDigits
import com.crowleysimon.family.ui.components.ScreenHeader
import com.crowleysimon.family.ui.components.Softkey
import com.crowleysimon.family.ui.components.SoftkeyBar
import com.crowleysimon.family.ui.icons.FamilyIcons
import com.crowleysimon.family.ui.theme.FamilyTheme
import com.crowleysimon.clock.ui.nav.Navigator

private fun Repeat.labelRes(): Int = when (this) {
    Repeat.ONCE -> R.string.repeat_once
    Repeat.DAILY -> R.string.repeat_daily
    Repeat.WEEKDAYS -> R.string.repeat_weekdays
    Repeat.WEEKENDS -> R.string.repeat_weekends
}

/**
 * The alarm editor: digits type the time as hhmm (microwave entry, right
 * aligned `07:30`/`7:30` with hh/mm labels), Left/Right cycle the repeat, OK
 * saves (store + re-schedule) and pops, Back erases before it pops (Review
 * Focus 4). A new alarm opens showing the 07:00 default; an existing one opens
 * with its stored time. That seed is displayed, not typed input, so the first
 * digit pressed replaces it and starts a fresh entry (the four-digit cap would
 * otherwise reject that digit).
 */
@Composable
fun AlarmEditScreen(
    connection: ClockConnection,
    navigator: Navigator,
    alarmId: String?,
) {
    val alarms by connection.alarms.collectAsStateWithLifecycle()
    val existing = remember(alarms, alarmId) {
        alarmId?.let { id -> alarms.firstOrNull { it.id == id } }
    }

    // Visit state: rememberSaveable keeps typed edits across configuration
    // changes while ClockRoot evicts popped screens from SaveableStateHolder
    // so a freshly pushed New alarm still starts on 07:00 / Once.
    var initialized by rememberSaveable { mutableStateOf(alarmId == null) }
    // True while the face still shows only the programmatic seed (the 07:00
    // default for a new alarm, the stored time for an edit): the first digit
    // pressed then replaces the seed rather than appending to it.
    var pristine by rememberSaveable { mutableStateOf(alarmId == null) }
    var input by rememberSaveable(stateSaver = DurationInputSaver) {
        mutableStateOf(
            if (alarmId == null) {
                DurationInput(AlarmRules.digits(AlarmRules.DEFAULT_HOUR, AlarmRules.DEFAULT_MINUTE))
            } else {
                DurationInput()
            },
        )
    }
    var repeat by rememberSaveable { mutableStateOf(Repeat.ONCE.name) }

    LaunchedEffect(existing?.id) {
        if (!initialized && existing != null) {
            input = DurationInput(AlarmRules.digits(existing.hour, existing.minute))
            repeat = existing.repeat
            initialized = true
            pristine = true
        }
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun currentRepeat(): Repeat = Repeat.entries.firstOrNull { it.name == repeat } ?: Repeat.ONCE

    val save: () -> Unit = save@{
        val time = AlarmRules.toHourMinute(input) ?: return@save
        val entity = existing?.copy(hour = time.first, minute = time.second, repeat = repeat)
            ?: connection.newAlarm().copy(hour = time.first, minute = time.second, repeat = repeat)
        connection.saveAlarm(entity)
        navigator.pop()
    }
    val erase: () -> Unit = {
        // Back erases before it navigates (Review Focus 4). A pristine seed
        // was never typed, so the first press clears the whole entry to the
        // empty face (0:00): dropping one digit would leave 070, whose 70
        // minutes carry to the surprising 1:10. After that, one press drops
        // one typed digit; only an already-empty entry pops.
        when {
            pristine -> {
                input = DurationInput()
                pristine = false
            }

            input.digits.isEmpty() -> navigator.pop()
            else -> input = AlarmRules.eraseDigit(input)
        }
    }
    val cycleRepeat: (Int) -> Unit = { direction ->
        repeat = AlarmRules.cycleRepeat(currentRepeat(), direction).name
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val digit = event.key.digitOrNull()
                when {
                    digit != null -> {
                        // A pristine face shows the seed, not typed digits: the
                        // first digit replaces it and starts a fresh entry.
                        input = if (pristine) {
                            DurationInput(listOf(digit))
                        } else {
                            AlarmRules.appendDigit(input, digit)
                        }
                        pristine = false
                        true
                    }

                    event.key == Key.Back -> {
                        erase()
                        true
                    }

                    event.key == Key.DirectionLeft -> {
                        cycleRepeat(-1)
                        true
                    }

                    event.key == Key.DirectionRight -> {
                        cycleRepeat(+1)
                        true
                    }

                    event.key == Key.DirectionCenter || event.key == Key.Enter -> {
                        // Saving the alarm is an action, so a held OK must not save twice
                        if (!isInitialPress(event.nativeKeyEvent.repeatCount)) {
                            return@onPreviewKeyEvent true
                        }
                        save()
                        true
                    }

                    else -> false
                }
            },
    ) {
        ScreenHeader(
            title = if (alarmId == null) {
                stringResource(R.string.alarm_new_title)
            } else {
                stringResource(R.string.alarm_edit_title)
            },
        )
        Spacer(modifier = Modifier.weight(1f))
        TimeEntryFace(
            display = AlarmRules.display(input),
            hasDigits = input.digits.isNotEmpty(),
        )
        Spacer(modifier = Modifier.height(12.dp))
        RepeatRow(label = stringResource(currentRepeat().labelRes()))
        Spacer(modifier = Modifier.weight(1f))
        SoftkeyBar(
            left = if (input.digits.isNotEmpty()) {
                Softkey(
                    key = "OK",
                    label = stringResource(R.string.hint_save),
                    onClick = save,
                )
            } else {
                null
            },
            center = Softkey(
                key = "←→",
                label = stringResource(R.string.hint_repeat),
                onClick = { cycleRepeat(+1) },
            ),
            right = if (input.digits.isNotEmpty()) {
                Softkey(
                    key = "Back",
                    label = stringResource(R.string.hint_erase),
                    onClick = erase,
                )
            } else {
                null
            },
        )
    }
}

/** Centered `07:30` framed in a compact v2 `surfaceSubtle` card with hh/mm unit labels beneath. */
@Composable
private fun TimeEntryFace(display: String, hasDigits: Boolean) {
    val colors = FamilyTheme.colors
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .background(colors.surfaceSubtle, shape)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        UnitLabelledDigits(
            display = display,
            units = listOf(
                stringResource(R.string.alarm_unit_hours),
                stringResource(R.string.alarm_unit_minutes),
            ),
            digitStyle = MaterialTheme.typography.displayLarge.copy(
                fontWeight = FontWeight.Bold,
            ),
            digitColor = if (hasDigits) {
                colors.textPrimary
            } else {
                colors.textSecondary.copy(alpha = 0.55f)
            },
            textAlign = TextAlign.Center,
        )
    }
}

/** The current repeat, cycled with Left/Right — centered compact selector. */
@Composable
private fun RepeatRow(label: String) {
    val colors = FamilyTheme.colors
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .background(colors.accentSoft, shape)
                .border(1.dp, colors.accent.copy(alpha = 0.35f), shape)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = FamilyIcons.ChevronLeft,
                contentDescription = null,
                tint = colors.accent.copy(alpha = 0.75f),
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colors.accent,
            )
            Icon(
                imageVector = FamilyIcons.ChevronRight,
                contentDescription = null,
                tint = colors.accent.copy(alpha = 0.75f),
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

private fun Key.digitOrNull(): Int? = when (this) {
    Key.Zero -> 0
    Key.One -> 1
    Key.Two -> 2
    Key.Three -> 3
    Key.Four -> 4
    Key.Five -> 5
    Key.Six -> 6
    Key.Seven -> 7
    Key.Eight -> 8
    Key.Nine -> 9
    else -> null
}
