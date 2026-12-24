package com.crowleysimon.clock.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.clock.R
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.SnoozeLength
import com.crowleysimon.clock.settings.ThemeMode
import com.crowleysimon.family.ui.components.DpadList
import com.crowleysimon.family.ui.components.FocusableRow
import com.crowleysimon.family.ui.components.Hint
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.components.ScreenHeader
import com.crowleysimon.family.ui.input.isInitialPress
import com.crowleysimon.family.ui.input.numberShortcut
import com.crowleysimon.family.ui.input.numberedSemantics
import com.crowleysimon.family.ui.input.shortcutNumberFor
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen

/**
 * The Browser settings-wave pattern, screen-built: simple rows (text + action
 * + Left/Right adjust) rendered by one DpadList. Theme, snooze length,
 * exact-alarm grant state (+ jump to grant), the hint bar style and the
 * licences entry.
 */
@Composable
fun SettingsScreen(
    connection: ClockConnection,
    navigator: Navigator,
) {
    val snoozeMinutes by connection.snoozeMinutes.collectAsStateWithLifecycle()
    val hintBarStyle by connection.hintBarStyle.collectAsStateWithLifecycle()
    val themeMode by connection.themeMode.collectAsStateWithLifecycle()
    val hasAppearanceOverride by connection.hasAppearanceOverride.collectAsStateWithLifecycle()
    val scheduleHealth by connection.scheduleHealth.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var exactGranted by remember { mutableStateOf(connection.canScheduleExactAlarms()) }
    var notificationsGranted by remember { mutableStateOf(connection.notificationsGranted()) }
    var fsiGranted by remember { mutableStateOf(connection.canUseFullScreenIntent()) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, connection) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                exactGranted = connection.canScheduleExactAlarms()
                notificationsGranted = connection.notificationsGranted()
                fsiGranted = connection.canUseFullScreenIntent()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hintStyleNames = listOf(
        stringResource(R.string.hint_style_default),
        stringResource(R.string.hint_style_compact),
        stringResource(R.string.hint_style_off),
    )
    // Order must match ThemeMode.entries (labels come from resources).
    val themeNames = listOf(
        stringResource(R.string.theme_auto),
        stringResource(R.string.theme_light),
        stringResource(R.string.theme_dark),
    )
    val context = LocalContext.current
    val rows = buildList {
        add(
            SettingsRow(
                key = "theme",
                text = stringResource(
                    R.string.settings_theme,
                    themeNames[themeMode.ordinal.coerceIn(0, themeNames.lastIndex)],
                ),
                adjust = { direction ->
                    val values = ThemeMode.entries
                    val next = values[(themeMode.ordinal + direction).mod(values.size)]
                    connection.setThemeMode(next)
                },
            ),
        )
        add(
            SettingsRow(
                key = "snooze",
                text = stringResource(
                    R.string.settings_snooze_length,
                    context.resources.getQuantityString(
                        R.plurals.settings_snooze_minutes,
                        snoozeMinutes.toInt(),
                        snoozeMinutes,
                    ),
                ),
                adjust = { direction ->
                    connection.setSnoozeMinutes(SnoozeLength.cycle(snoozeMinutes, direction))
                },
            ),
        )
        add(
            SettingsRow(
                key = "exact",
                text = stringResource(
                    R.string.settings_exact_alarms,
                    stringResource(
                        if (exactGranted) R.string.exact_alarm_granted else R.string.exact_alarm_denied,
                    ),
                ),
                action = { connection.requestExactAlarmsGrant() },
            ),
        )
        add(
            SettingsRow(
                key = "notifications",
                text = stringResource(
                    R.string.settings_notifications,
                    stringResource(
                        if (notificationsGranted) R.string.exact_alarm_granted else R.string.exact_alarm_denied,
                    ),
                ),
                action = { connection.requestNotificationsGrant() },
            ),
        )
        add(
            SettingsRow(
                key = "fullscreen",
                text = stringResource(
                    R.string.settings_full_screen,
                    stringResource(
                        if (fsiGranted) R.string.exact_alarm_granted else R.string.exact_alarm_denied,
                    ),
                ),
                action = { connection.requestFullScreenIntentGrant() },
            ),
        )
        add(
            SettingsRow(
                key = "hint",
                text = stringResource(
                    R.string.settings_hint_bar,
                    hintStyleNames[hintBarStyle.ordinal.coerceIn(0, hintStyleNames.lastIndex)],
                ),
                adjust = { direction ->
                    val values = HintBarStyle.entries
                    val next = values[(hintBarStyle.ordinal + direction).mod(values.size)]
                    connection.setHintBarStyle(next)
                },
            ),
        )
        add(
            SettingsRow(
                key = "licences",
                text = stringResource(R.string.settings_licences),
                action = { navigator.push(Screen.Licences) },
            ),
        )
        if (scheduleHealth.failed) {
            add(
                SettingsRow(
                    key = "retry_scheduling",
                    text = stringResource(R.string.settings_retry_scheduling),
                    action = { connection.retryScheduling() },
                ),
            )
        }
        if (hasAppearanceOverride) {
            add(
                SettingsRow(
                    key = "follow_family",
                    text = stringResource(R.string.settings_follow_family),
                    action = { connection.clearAppearanceOverrides() },
                ),
            )
        }
    }
    val numbered = rows.mapIndexed { index, row -> index to row }
    val activate: (SettingsRow) -> Unit = { row ->
        row.action?.invoke() ?: row.adjust?.invoke(1)
    }

    LaunchedEffect(numbered.size) {
        selected = selected.coerceIn(0, numbered.lastIndex.coerceAtLeast(0))
    }

    val numberedItems = numbered.size.coerceAtMost(9)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val number = event.key.numberShortcut() ?: return@onPreviewKeyEvent false
                if (!isInitialPress(event.nativeKeyEvent.repeatCount)) return@onPreviewKeyEvent true
                if (number > numberedItems) return@onPreviewKeyEvent false
                val row = numbered.getOrNull(number - 1)?.second ?: return@onPreviewKeyEvent false
                selected = number - 1
                // Digits select adjustable rows (Left/Right then adjusts once);
                // action rows still run their action immediately.
                row.action?.invoke()
                true
            },
    ) {
        ScreenHeader(title = stringResource(R.string.settings_title))
        DpadList(
            items = numbered,
            keyOf = { (_, row) -> row.key },
            selectedIndex = selected,
            onSelectedIndexChange = { selected = it },
            onConfirm = { (_, row) -> activate(row) },
            numberedItems = numberedItems,
            modifier = Modifier.weight(1f),
            onHorizontal = { direction ->
                val adjust = numbered.getOrNull(selected)?.second?.adjust
                if (adjust != null) {
                    adjust(direction)
                    true
                } else {
                    false
                }
            },
        ) { (index, item), focused ->
            FocusableRow(
                focused = focused,
                shortcutNumber = shortcutNumberFor(index),
                hideShortcutSemantics = true,
                onClick = { activate(item) },
            ) {
                Text(
                    text = item.text,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.numberedSemantics(index, item.text),
                )
            }
        }
        val adjust = numbered.getOrNull(selected)?.second?.adjust
        HintBar(
            hints = if (adjust != null) {
                listOf(
                    Hint(
                        key = "◀▶",
                        label = stringResource(R.string.hint_adjust),
                        onClick = { adjust(1) },
                    ),
                )
            } else {
                emptyList()
            },
        )
    }
}

/** A settings row as the screen builds it (Browser's SettingsDisplayRow shape). */
private data class SettingsRow(
    val key: String,
    val text: String,
    val action: (() -> Unit)? = null,
    val adjust: ((direction: Int) -> Unit)? = null,
)
