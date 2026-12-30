package com.crowleysimon.clock.ui.screens.timer

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.clock.LocalClock
import com.crowleysimon.clock.R
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.timer.TimerRules
import com.crowleysimon.clock.timer.TimerState
import com.crowleysimon.clock.ui.format.Formatters
import com.crowleysimon.clock.ui.format.nowTicker
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.family.ui.components.ConfirmDialog
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.EmptyState
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.HardwareProgressBar
import com.crowleysimon.family.ui.components.Softkey
import com.crowleysimon.family.ui.components.SoftkeyBar
import com.crowleysimon.family.ui.icons.FamilyIcons
import com.crowleysimon.family.ui.input.numberedLabel
import com.crowleysimon.family.ui.input.shortcutNumberFor
import com.crowleysimon.family.ui.theme.FamilyTheme

/**
 * The Timers tab (v2 Flush Tonal Rail): displays running timers directly with
 * `1–9` shortcuts and compact [HardwareProgressBar] tracks. Creating a new
 * timer uses `Call` (never duplicated as a list row).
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
    val emptyFocus = remember { FocusRequester() }

    LaunchedEffect(timers.size) {
        selected = selected.coerceIn(0, timers.lastIndex.coerceAtLeast(0))
    }

    LaunchedEffect(timers.isEmpty()) {
        if (timers.isEmpty()) {
            emptyFocus.requestFocus()
        }
    }

    val colors = FamilyTheme.colors

    Column(modifier = modifier.fillMaxSize().testTag("timers-tab")) {
        if (timers.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.home_empty),
                subtitle = stringResource(R.string.timers_empty_hint),
                icon = FamilyIcons.Timer,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(emptyFocus)
                    .focusable(),
            )
        } else {
            val indexById = remember(timers) {
                timers.mapIndexed { idx, timer -> timer.id to idx }.toMap()
            }
            DpadList(
                items = timers,
                keyOf = { it.id },
                selectedIndex = selected,
                onSelectedIndexChange = { selected = it },
                onConfirm = { timer -> pendingCancel = timer },
                numberedItems = timers.size.coerceAtMost(9),
                firstNumberedIndex = 0,
                modifier = Modifier.weight(1f),
                focusRequester = listFocus,
            ) { timer, focused ->
                val position = indexById[timer.id] ?: -1
                val remaining = TimerRules.remaining(timer, now)
                val fraction = if (timer.durationMs > 0L) {
                    (remaining.toFloat() / timer.durationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val semantic = numberedLabel(position, rowText(remaining))
                FocusableRow(
                    focused = focused,
                    shortcutNumber = shortcutNumberFor(position),
                    hideShortcutSemantics = true,
                    onClick = { pendingCancel = timer },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clearAndSetSemantics { text = AnnotatedString(semantic) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.timer_row_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (focused) colors.textSecondaryFocused else colors.textSecondary,
                            )
                            Text(
                                text = Formatters.countdown(remaining),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = colors.textPrimary,
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        HardwareProgressBar(progress = fraction)
                    }
                }
            }
        }
        SoftkeyBar(
            left = Softkey(
                key = "Call",
                label = stringResource(R.string.hint_new_timer),
                onClick = { navigator.push(Screen.TimerEntry) },
            ),
            center = Softkey(
                key = "*",
                label = stringResource(R.string.hint_settings),
                onClick = { navigator.push(Screen.Settings) },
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
