package com.crowleysimon.clock.ui.screens.timer

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.timer.TimerRules
import com.crowleysimon.clock.timer.TimerState
import com.crowleysimon.family.ui.components.ConfirmDialog
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.EmptyState
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.Hint
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.components.Keycap
import com.crowleysimon.family.ui.icons.FamilyIcons
import com.crowleysimon.family.ui.input.numberedLabel
import com.crowleysimon.clock.ui.format.Formatters
import com.crowleysimon.clock.ui.format.nowTicker
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen

/**
 * One row in the Timers tab: the "New timer" row (`timer == null`, carrying no
 * number) or a running timer plus the 0-based position that both prints its
 * `1`-`9` label and picks it out of the digit shortcuts.
 */
data class TimerRow(val timer: TimerState?, val position: Int = -1)

/**
 * The Timers tab: "New timer" first, then running rows (label · remaining,
 * derived 1 Hz from the timestamps via TimerRules — the rows never mutate).
 * OK on New timer pushes the entry; OK on a running row asks to cancel.
 */
@Composable
fun TimerScreen(
    connection: ClockConnection,
    navigator: Navigator,
    modifier: Modifier = Modifier,
) {
    val timers by connection.timers.collectAsStateWithLifecycle()
    val clock = LocalClock.current
    val now by remember { nowTicker({ clock.millis() }, 1_000L) }
        .collectAsStateWithLifecycle(initialValue = clock.millis())

    var selected by rememberSaveable { mutableIntStateOf(0) }
    var pendingCancel by remember { mutableStateOf<TimerState?>(null) }
    val listFocus = remember { FocusRequester() }

    val rows = remember(timers) {
        listOf(TimerRow(null)) + timers.mapIndexed { index, timer -> TimerRow(timer, index) }
    }
    LaunchedEffect(rows.size) {
        selected = selected.coerceIn(0, rows.lastIndex)
    }

    val activate: (TimerRow) -> Unit = { row ->
        val timer = row.timer
        if (timer == null) {
            navigator.push(Screen.TimerEntry)
        } else {
            pendingCancel = timer
        }
    }

    Column(modifier = modifier.fillMaxSize().testTag("timers-tab")) {
        Column(modifier = Modifier.weight(1f)) {
            DpadList(
                items = rows,
                keyOf = { row -> row.timer?.id ?: "new" },
                selectedIndex = selected,
                onSelectedIndexChange = { selected = it },
                onConfirm = activate,
                numberedItems = timers.size.coerceAtMost(9),
                // Row 0 is the unnumbered "New timer" row, so digit 1 is timer 1.
                firstNumberedIndex = 1,
                modifier = if (timers.isEmpty()) Modifier.fillMaxWidth() else Modifier.weight(1f),
                focusRequester = listFocus,
            ) { row, focused ->
                FocusableRow(focused = focused, onClick = { activate(row) }) {
                    val timer = row.timer
                    if (timer == null) {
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
                                text = stringResource(R.string.timer_new_row),
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    } else {
                        val remaining = TimerRules.remaining(timer, now)
                        val fraction = if (timer.durationMs > 0L) {
                            (remaining.toFloat() / timer.durationMs.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        val semantic = numberedLabel(row.position, rowText(remaining))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clearAndSetSemantics { text = AnnotatedString(semantic) },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (row.position in 0..8) {
                                Keycap(label = (row.position + 1).toString())
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.timer_row_label),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = Formatters.countdown(remaining),
                                        style = MaterialTheme.typography.headlineSmall.copy(
                                            fontWeight = FontWeight.Bold,
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                LinearWavyProgressIndicator(
                                    progress = { fraction },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(10.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    amplitude = { 0.8f },
                                    wavelength = 20.dp,
                                    waveSpeed = 12.dp,
                                )
                            }
                        }
                    }
                }
            }
            if (timers.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.home_empty),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        HintBar(
            hints = listOf(
                Hint(
                    key = "Call",
                    label = stringResource(R.string.hint_new_timer),
                    onClick = { navigator.push(Screen.TimerEntry) },
                ),
                Hint(
                    key = "*",
                    label = stringResource(R.string.hint_settings),
                    onClick = { navigator.push(Screen.Settings) },
                ),
            ),
        )
    }

    pendingCancel?.let { timer ->
        ConfirmDialog(
            title = stringResource(R.string.timer_cancel_title),
            message = stringResource(R.string.timer_cancel_message),
            confirmLabel = stringResource(R.string.timer_cancel_confirm),
            cancelLabel = stringResource(R.string.common_cancel),
            onConfirm = {
                connection.cancelTimer(timer.id)
                pendingCancel = null
            },
            onDismiss = { pendingCancel = null },
        )
    }
}

/** `Timer · 1:23` — the label is a resource, the countdown a pure formatter. */
@Composable
private fun rowText(remainingMs: Long): String =
    "${stringResource(R.string.timer_row_label)} · ${Formatters.countdown(remainingMs)}"
