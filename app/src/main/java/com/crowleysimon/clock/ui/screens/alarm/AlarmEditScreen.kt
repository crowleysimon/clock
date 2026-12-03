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
import com.crowleysimon.clock.ui.UnitLabelledDigits
import com.crowleysimon.family.ui.components.Hint
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.icons.FamilyIcons
import com.crowleysimon.family.ui.components.ScreenHeader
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

    // The editor's digits, pristine flag and repeat are visit state:
    // `remember`, not `rememberSaveable`. ClockRoot keeps a SaveableStateProvider
    // per screen, so saveable state survived the pop: the next New alarm
    // reopened on the last visit's time and repeat (and an abandoned edit came
    // back too) instead of the 07:00/Once defaults. `initialized` is part of
    // the same visit, or a restored true would skip loading an existing alarm
    // into the fresh entry.
    var initialized by remember { mutableStateOf(alarmId == null) }
    // True while the face still shows only the programmatic seed (the 07:00
    // default for a new alarm, the stored time for an edit): the first digit
    // pressed then replaces the seed rather than appending to it.
    var pristine by remember { mutableStateOf(alarmId == null) }
    var input by remember {
        mutableStateOf(
            if (alarmId == null) {
                DurationInput(AlarmRules.digits(AlarmRules.DEFAULT_HOUR, AlarmRules.DEFAULT_MINUTE))
            } else {
                DurationInput()
            },
        )
    }
    var repeat by remember { mutableStateOf(Repeat.ONCE.name) }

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
        HintBar(
            hints = buildList {
                if (input.digits.isNotEmpty()) {
                    add(
                        Hint(
                            key = "OK",
                            label = stringResource(R.string.hint_save),
                            onClick = save,
                        ),
                    )
                }
                add(
                    Hint(
                        key = "◀▶",
                        label = stringResource(R.string.hint_repeat),
                        onClick = { cycleRepeat(+1) },
                    ),
                )
                if (input.digits.isNotEmpty()) {
                    add(
                        Hint(
                            key = "Back",
                            label = stringResource(R.string.hint_erase),
                            onClick = erase,
                        ),
                    )
                }
            },
        )
    }
}

/** Right-aligned `07:30` framed in a subtle card with hh/mm unit labels beneath. */
@Composable
private fun TimeEntryFace(display: String, hasDigits: Boolean) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerLow, shape)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.End,
    ) {
        UnitLabelledDigits(
            display = display,
            units = listOf(
                stringResource(R.string.alarm_unit_hours),
                stringResource(R.string.alarm_unit_minutes),
            ),
            digitStyle = MaterialTheme.typography.displayLarge.copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum",
            ),
            digitColor = if (hasDigits) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
            },
            textAlign = TextAlign.End,
        )
    }
}

/** The current repeat, cycled with Left/Right — labels are resources. */
@Composable
private fun RepeatRow(label: String) {
    val pillShape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .background(MaterialTheme.colorScheme.primaryContainer, pillShape)
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), pillShape)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = FamilyIcons.ChevronLeft,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Icon(
                imageVector = FamilyIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                modifier = Modifier.size(16.dp),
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
