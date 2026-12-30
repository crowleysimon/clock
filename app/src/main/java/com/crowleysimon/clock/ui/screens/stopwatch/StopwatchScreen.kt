package com.crowleysimon.clock.ui.screens.stopwatch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.stopwatch.StopwatchRules
import com.crowleysimon.clock.stopwatch.StopwatchState
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.Softkey
import com.crowleysimon.family.ui.components.SoftkeyBar
import com.crowleysimon.family.ui.theme.FamilyTheme
import com.crowleysimon.clock.ui.format.Formatters
import com.crowleysimon.clock.ui.format.nowTicker

/** The stopwatch's contextual control set: what the state can do right now. */
internal enum class StopwatchAction(val label: Int) {
    Start(R.string.stopwatch_start),
    Pause(R.string.stopwatch_pause),
    Resume(R.string.stopwatch_resume),
    Lap(R.string.stopwatch_lap),
    Reset(R.string.stopwatch_reset),
}

/** One row of the stopwatch tab: a control or a recorded lap. */
internal sealed interface StopwatchRow {
    data class Control(val action: StopwatchAction) : StopwatchRow
    data class Lap(val index: Int, val splitMs: Long) : StopwatchRow
}

/**
 * Contextual control rows: Start when stopped, Pause + Lap while running,
 * Resume when paused — Reset is always there (numbered 1..3 in list order).
 */
internal fun controlsFor(state: StopwatchState): List<StopwatchAction> =
    if (state.running) {
        listOf(StopwatchAction.Pause, StopwatchAction.Lap, StopwatchAction.Reset)
    } else if (state.baseMs > 0 || state.laps.isNotEmpty()) {
        listOf(StopwatchAction.Resume, StopwatchAction.Reset)
    } else {
        listOf(StopwatchAction.Start, StopwatchAction.Reset)
    }

/**
 * The Stopwatch tab: a big readout derived from the state and a 100 ms local
 * ticker (centiseconds in the UI only — the service ticks 1 Hz), the
 * contextual control rows and the lap list below them, newest lap first so
 * the just-recorded split stays in view. OK activates the focused row.
 */
@Composable
fun StopwatchScreen(
    connection: ClockConnection,
    onSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val stopwatch by connection.stopwatch.collectAsStateWithLifecycle()
    val clock = LocalClock.current
    val now by remember { nowTicker({ clock.millis() }, 100L) }
        .collectAsStateWithLifecycle(initialValue = clock.millis())

    var selected by rememberSaveable { mutableIntStateOf(0) }
    val listFocus = remember { FocusRequester() }

    val controls = remember(stopwatch) { controlsFor(stopwatch) }
    val rows = remember(controls, stopwatch.laps) {
        controls.map { StopwatchRow.Control(it) } +
            stopwatch.laps.indices.reversed().map { index ->
                StopwatchRow.Lap(index, stopwatch.laps[index])
            }
    }
    LaunchedEffect(rows.size) {
        selected = selected.coerceIn(0, rows.lastIndex)
    }

    val activate: (StopwatchRow) -> Unit = { row ->
        if (row is StopwatchRow.Control) {
            when (row.action) {
                StopwatchAction.Start -> connection.stopwatchStart()
                StopwatchAction.Pause -> connection.stopwatchPause()
                StopwatchAction.Resume -> connection.stopwatchResume()
                StopwatchAction.Lap -> connection.stopwatchLap()
                StopwatchAction.Reset -> connection.stopwatchReset()
            }
        }
    }

    val colors = FamilyTheme.colors
    val cardShape = RoundedCornerShape(10.dp)

    Column(modifier = modifier.fillMaxSize().testTag("stopwatch-tab")) {
        Text(
            text = Formatters.stopwatch(StopwatchRules.elapsed(stopwatch, now)),
            style = MaterialTheme.typography.displayMedium.copy(
                fontWeight = FontWeight.Bold,
            ),
            color = if (stopwatch.running) colors.accent else colors.textPrimary,
            textAlign = TextAlign.Center,
            autoSize = TextAutoSize.StepBased(
                minFontSize = 24.sp,
                maxFontSize = 36.sp,
            ),
            softWrap = false,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .background(
                    color = colors.surfaceSubtle,
                    shape = cardShape,
                )
                .padding(horizontal = 12.dp, vertical = 14.dp)
                .testTag("stopwatch-elapsed"),
            maxLines = 1,
        )
        DpadList(
            items = rows,
            keyOf = { row ->
                when (row) {
                    is StopwatchRow.Control -> "control-${row.action.name}"
                    is StopwatchRow.Lap -> "lap-${row.index}"
                }
            },
            selectedIndex = selected,
            onSelectedIndexChange = { selected = it },
            onConfirm = activate,
            numberedItems = controls.size,
            modifier = Modifier.weight(1f),
            focusRequester = listFocus,
        ) { row, focused ->
            val ordinal = if (row is StopwatchRow.Control) controls.indexOf(row.action) + 1 else null
            FocusableRow(
                focused = focused,
                shortcutNumber = ordinal,
                hideShortcutSemantics = true,
                onClick = if (row is StopwatchRow.Control) ({ activate(row) }) else null,
            ) {
                when (row) {
                    is StopwatchRow.Control -> Text(
                        text = stringResource(row.action.label),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = if (ordinal == 1) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = colors.textPrimary,
                    )

                    is StopwatchRow.Lap -> Text(
                        text = lapRowText(row.index, row.splitMs, stopwatch.laps),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (focused) colors.textSecondaryFocused else colors.textSecondary,
                        autoSize = TextAutoSize.StepBased(
                            minFontSize = 10.sp,
                            maxFontSize = 12.sp,
                        ),
                        softWrap = false,
                        maxLines = 1,
                    )
                }
            }
        }
        SoftkeyBar(
            center = Softkey(
                key = "*",
                label = stringResource(R.string.hint_settings),
                onClick = onSettings,
            ),
        )
    }
}

/** `Lap 1 · 00:01.23 · +00:01.23` — split, then the delta since the previous lap. */
@Composable
private fun lapRowText(index: Int, splitMs: Long, laps: List<Long>): String =
    stringResource(
        R.string.stopwatch_lap_row,
        index + 1,
        Formatters.stopwatch(splitMs),
        StopwatchRules.lapDelta(laps, index).let(Formatters::stopwatch),
    )
