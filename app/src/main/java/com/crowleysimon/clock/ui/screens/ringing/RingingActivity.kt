package com.crowleysimon.clock.ui.screens.ringing

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.crowleysimon.clock.R
import com.crowleysimon.clock.service.ClockStateMachine
import com.crowleysimon.clock.service.RingingState
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.SettingsStore
import com.crowleysimon.clock.settings.toFamily
import com.crowleysimon.family.ui.components.Hint
import com.crowleysimon.family.ui.components.HintBar
import com.crowleysimon.family.ui.components.LocalFamilyHintBarStyle
import com.crowleysimon.clock.ui.theme.ClockTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

/**
 * Full-screen ringing over the lock screen (spec §4/§6): a big "Time's up",
 * the alarm's set time or the timer's duration, plus the label
 * ("Timer"/"Alarm"). Keys: an alarm snoozes on Call and
 * dismisses on OK/Back; a timer dismisses on any key. Launched by the
 * ringing notification's full-screen intent (screen off/locked) and by
 * MainActivity while the app is visible; finishes when the ring clears.
 */
@AndroidEntryPoint
class RingingActivity : ComponentActivity() {
    @Inject lateinit var machine: ClockStateMachine

    @Inject lateinit var settings: SettingsStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The face is its own window: it has to switch to edge-to-edge itself
        // (like MainActivity) so the HintBar's background can own the bottom
        // inset and reach behind the navigation bar.
        enableEdgeToEdge()
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                machine.ringing.collect { state ->
                    if (state == null) finish()
                }
            }
        }
        setContent {
            val hintBarStyle by settings.hintBarStyle
                .collectAsStateWithLifecycle(initialValue = HintBarStyle.DEFAULT)
            val darkTheme = isSystemInDarkTheme()
            LaunchedEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                )
            }
            CompositionLocalProvider(LocalFamilyHintBarStyle provides hintBarStyle.toFamily()) {
                ClockTheme {
                    RingingFace(
                        state = machine.ringing.collectAsStateWithLifecycle().value,
                        onSnooze = machine::snoozeRinging,
                        onDismiss = machine::dismissRinging,
                    )
                }
            }
        }
    }

    /**
     * The ringing screen owns the keypad (a separate activity, no app
     * controller): each event maps through §4's map; any key is consumed
     * while something rings. Overriding ComponentActivity.dispatchKeyEvent is
     * flagged RestrictedApi; this is the deliberate interception point, same
     * as MainActivity.
     */
    @Suppress("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val ringing = machine.ringing.value
            if (ringing != null) {
                when (RingingKeys.onKey(ringing.isAlarm, event.keyCode)) {
                    RingingAction.Snooze -> machine.snoozeRinging()
                    RingingAction.Dismiss -> machine.dismissRinging()
                    null -> {}
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }
}

@Composable
private fun RingingFace(
    state: RingingState?,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        // The root pads Top + Horizontal only (the HintBar owns the bottom
        // inset, as in ClockRoot), and the hint bar sits outside the padded
        // content so its background fills the width and the bottom edge.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                    ),
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(24.dp),
                // The high-importance "Time's up" heads-up covers the top of
                // this face, so keep the title and label in the middle.
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .background(
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(999.dp),
                        )
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (state?.isAlarm == true) R.string.ringing_alarm_text else R.string.timer_row_label,
                        ),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
                Text(
                    text = stringResource(R.string.ringing_timer_title),
                    style = MaterialTheme.typography.displayLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
                state?.detail?.takeIf { it.isNotEmpty() }?.let { detail ->
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
            when {
                state == null -> {}
                state.isAlarm -> HintBar(
                    hints = listOf(
                        Hint(
                            key = "Call",
                            label = stringResource(R.string.ringing_action_snooze),
                            onClick = onSnooze,
                        ),
                        Hint(
                            key = "OK",
                            label = stringResource(R.string.ringing_action_dismiss),
                            onClick = onDismiss,
                        ),
                    ),
                )

                else -> HintBar(
                    hints = listOf(
                        Hint(
                            key = "Any",
                            label = stringResource(R.string.ringing_any_key_dismiss),
                            onClick = onDismiss,
                        ),
                    ),
                )
            }
        }
    }
}
