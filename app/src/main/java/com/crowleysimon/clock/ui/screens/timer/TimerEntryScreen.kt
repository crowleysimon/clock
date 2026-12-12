package com.crowleysimon.clock.ui.screens.timer

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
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
import androidx.compose.ui.unit.sp
import com.crowleysimon.clock.R
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.timer.DurationEntry
import com.crowleysimon.clock.timer.DurationInput
import com.crowleysimon.clock.ui.UnitLabelledDigits
import com.crowleysimon.family.ui.components.Hint
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.components.ScreenHeader
import com.crowleysimon.clock.ui.nav.Navigator

/**
 * Microwave entry: the focused screen owns the keys directly — digits 0–9
 * append, Back erases (and pops when empty), OK starts the timer. No IME is
 * involved, so onPreviewKeyEvent consuming the keys is the whole story; the
 * system-Back path is a device-checklist item (predictive back on the GSI).
 */
@Composable
fun TimerEntryScreen(
    connection: ClockConnection,
    navigator: Navigator,
) {
    // The digits are visit state: `rememberSaveable` keeps a typed duration
    // across a configuration change, while the root's SaveableStateHolder
    // drops a popped screen's saved state so the next visit starts fresh.
    var input by rememberSaveable(stateSaver = DurationInputSaver) {
        mutableStateOf(DurationInput())
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    val startTimer: () -> Unit = {
        val millis = DurationEntry.toMillis(input)
        // A typed 0 reads as 0:00 but is still zero length: only a positive
        // duration may start, or OK would ring instantly.
        if (millis != null && millis > 0) {
            connection.startTimer(millis)
            navigator.pop()
        }
    }
    val erase: () -> Unit = {
        // Back erases before it navigates: with digits present one press erases
        // one digit; only an already-empty entry pops (Review Focus 4).
        if (input.digits.isEmpty()) navigator.pop() else input = DurationEntry.erase(input)
    }
    val canStart = DurationEntry.toMillis(input)?.let { it > 0 } == true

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
                        input = DurationEntry.append(input, digit)
                        true
                    }

                    event.key == Key.Back -> {
                        erase()
                        true
                    }

                    event.key == Key.DirectionCenter || event.key == Key.Enter -> {
                        // Starting the timer is an action, so a held OK must not start it twice
                        if (!isInitialPress(event.nativeKeyEvent.repeatCount)) {
                            return@onPreviewKeyEvent true
                        }
                        startTimer()
                        true
                    }

                    else -> false
                }
            },
    ) {
        ScreenHeader(title = stringResource(R.string.timer_new_row))
        Spacer(modifier = Modifier.weight(1f))
        DigitGroups(
            millis = DurationEntry.toMillis(input) ?: 0L,
            hasDigits = input.digits.isNotEmpty(),
        )
        Spacer(modifier = Modifier.weight(1f))
        HintBar(
            hints = buildList {
                if (canStart) {
                    add(
                        Hint(
                            key = "OK",
                            label = stringResource(R.string.hint_start),
                            onClick = startTimer,
                        ),
                    )
                }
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

/** Saves the typed digits (and nothing else) for [rememberSaveable]. */
internal val DurationInputSaver = Saver<DurationInput, String>(
    save = { it.digits.joinToString("") },
    restore = { digits -> DurationInput(digits.map { it - '0' }) },
)

/** Right-aligned digits (`1:23` / `1:00:00`) framed in a subtle card with unit labels beneath. */
@Composable
private fun DigitGroups(millis: Long, hasDigits: Boolean) {
    val display = DurationEntry.display(millis)
    val units = if (display.split(':').size == 3) {
        listOf(R.string.timer_unit_hours, R.string.timer_unit_minutes, R.string.timer_unit_seconds)
    } else {
        listOf(R.string.timer_unit_minutes, R.string.timer_unit_seconds)
    }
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
            units = units.map { stringResource(it) },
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
            // Step the size down so even the six-digit face fits cleanly on 200 dp.
            autoSize = TextAutoSize.StepBased(
                minFontSize = 24.sp,
                maxFontSize = 54.sp,
            ),
            softWrap = false,
        )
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
