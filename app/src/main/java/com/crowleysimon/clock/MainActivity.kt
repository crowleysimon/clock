package com.crowleysimon.clock

import android.Manifest
import android.app.UiModeManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.crowleysimon.clock.service.Notifications
import com.crowleysimon.clock.ui.screens.ringing.RingingActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crowleysimon.clock.settings.HintBarStyle
import com.crowleysimon.clock.settings.SettingsStore
import com.crowleysimon.clock.settings.toFamily
import com.crowleysimon.clock.intent.AlarmClockIntents
import com.crowleysimon.clock.intent.AlarmClockRequest
import com.crowleysimon.clock.service.ClockConnection
import com.crowleysimon.clock.ui.ClockRoot
import com.crowleysimon.clock.ui.LocalAppController
import com.crowleysimon.family.ui.components.LocalFamilyHintBarStyle
import com.crowleysimon.clock.ui.nav.AppController
import com.crowleysimon.clock.ui.nav.HardwareKey
import com.crowleysimon.clock.ui.nav.HomeTab
import com.crowleysimon.clock.ui.nav.Navigator
import com.crowleysimon.clock.ui.nav.Screen
import com.crowleysimon.clock.ui.theme.ClockTheme
import dagger.hilt.android.AndroidEntryPoint
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.launch

val LocalClock = staticCompositionLocalOf<Clock> { error("No clock") }

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var navigator: Navigator
    @Inject lateinit var clock: Clock
    @Inject lateinit var connection: ClockConnection
    @Inject lateinit var settings: SettingsStore

    private val controller: AppController by lazy { AppController(navigator) }

    /**
     * The night mode this instance last applied, so a re-emission of the store's
     * value (or the null placeholder) cannot repeat or precede the real write.
     */
    private var appliedNightMode: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        navigator.restoreState(savedInstanceState)
        if (savedInstanceState == null && handleAlarmClockIntent(intent)) {
            return
        }
        enableEdgeToEdge()
        requestNotificationsIfNeeded()
        presentRingingWhileVisible()
        setContent {
            // No default: a SYSTEM placeholder write before the store loads
            // bounces a persisted LIGHT through MODE_NIGHT_AUTO on every
            // creation, relaunch-looping the app until force-stop.
            val themeMode by settings.themeMode
                .collectAsStateWithLifecycle(initialValue = null)
            val darkTheme = isSystemInDarkTheme()
            val hintBarStyle by settings.hintBarStyle
                .collectAsStateWithLifecycle(initialValue = HintBarStyle.DEFAULT)
            LaunchedEffect(themeMode) {
                val nightMode = themeMode?.toUiNightMode() ?: return@LaunchedEffect
                if (nightMode == appliedNightMode) return@LaunchedEffect
                appliedNightMode = nightMode
                getSystemService(UiModeManager::class.java)
                    .setApplicationNightMode(nightMode)
            }
            // Bars stay transparent but the icon style follows the theme
            // (mirrors podcasts MainActivity).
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
            ClockTheme {
                CompositionLocalProvider(
                    LocalClock provides clock,
                    LocalFamilyHintBarStyle provides hintBarStyle.toFamily(),
                    LocalAppController provides controller,
                ) {
                    ClockRoot(
                        navigator = navigator,
                        controller = controller,
                        connection = connection,
                    )
                }
            }
        }
    }

    /**
     * Android 14 default-denies POST_NOTIFICATIONS for sideloaded apps; ask
     * once at the first Home launch (re-asking is harmless — the system
     * suppresses permanently denied requests). The Settings rows surface the
     * live state afterwards.
     */
    /**
     * While this activity is visible, the ringing face must be ON SCREEN when
     * anything rings — a timer running out while the user watches the app
     * pops the face over the app. The system's full-screen intent only fires
     * with the screen off/locked (and the FSI grant), so the foreground case
     * belongs to the app. Collecting under STARTED means the app never tries
     * to launch activities from the background (the FSI owns that path); a
     * cold open while still ringing also pops the face via the initial
     * emission.
     */
    private fun presentRingingWhileVisible() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                connection.ringing.collect { state ->
                    if (state != null) {
                        startActivity(
                            Intent(this@MainActivity, RingingActivity::class.java)
                                .setAction(Notifications.ACTION_SHOW_RINGING),
                        )
                    }
                }
            }
        }
    }

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT < 33) return
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            REQUEST_NOTIFICATIONS,
        )
    }

    private companion object {
        const val REQUEST_NOTIFICATIONS = 47
    }

    /**
     * Dispatch is the reliable interception point for keypad events. Hardware
     * shortcuts (Call/`*`/`#`) follow the podcasts pattern (first press only,
     * gated on the IME flag); D-pad/OK only reach a screen when it has
     * registered a dpad override — otherwise they fall through to super so
     * the Compose focus system drives the lists. Overriding
     * ComponentActivity.dispatchKeyEvent is flagged RestrictedApi; this is
     * the deliberate interception point for the keypad clock.
     */
    @Suppress("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_CALL -> {
                    if (event.repeatCount == 0 && controller.hardwareShortcutsEnabled) {
                        controller.handleKey(HardwareKey.Call)
                    }
                    return true
                }

                KeyEvent.KEYCODE_STAR -> {
                    if (event.repeatCount == 0 && controller.hardwareShortcutsEnabled) {
                        controller.handleKey(HardwareKey.Star)
                        return true
                    }
                }

                KeyEvent.KEYCODE_POUND -> {
                    if (event.repeatCount == 0 && controller.hardwareShortcutsEnabled) {
                        controller.handleKey(HardwareKey.Pound)
                        return true
                    }
                }

                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                -> {
                    // Repeats are allowed here (no repeat filter); the
                    // handler receives firstPress so screens can decide.
                    if (controller.dpadHandler?.invoke(event.keyCode, event.repeatCount == 0) == true) {
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAlarmClockIntent(intent)
    }

    /**
     * Applies an incoming standard `AlarmClock` intent. Returns true when
     * `EXTRA_SKIP_UI` completed the action headlessly and called [finish],
     * letting `onCreate` return before composing UI.
     */
    private fun handleAlarmClockIntent(intent: Intent?): Boolean {
        return when (val request = AlarmClockIntents.parse(intent)) {
            null -> false

            AlarmClockRequest.ShowAlarms -> {
                navigator.popToRoot()
                navigator.selectTab(HomeTab.ALARMS)
                false
            }

            AlarmClockRequest.ShowTimers -> {
                navigator.popToRoot()
                navigator.selectTab(HomeTab.TIMERS)
                false
            }

            is AlarmClockRequest.SetTimer -> {
                if (request.durationMs != null) {
                    connection.startTimer(request.durationMs)
                    if (request.skipUi) {
                        finish()
                        return true
                    }
                    navigator.popToRoot()
                    navigator.selectTab(HomeTab.TIMERS)
                } else {
                    navigator.popToRoot()
                    navigator.selectTab(HomeTab.TIMERS)
                    navigator.push(Screen.TimerEntry)
                }
                false
            }

            is AlarmClockRequest.SetAlarm -> {
                if (request.hasValidTime) {
                    val alarm = connection.newAlarm().copy(
                        hour = request.hour!!,
                        minute = request.minute!!,
                        repeat = request.repeat.name,
                        enabled = true,
                    )
                    connection.saveAlarm(alarm)
                    if (request.skipUi) {
                        finish()
                        return true
                    }
                    navigator.popToRoot()
                    navigator.selectTab(HomeTab.ALARMS)
                } else {
                    navigator.popToRoot()
                    navigator.selectTab(HomeTab.ALARMS)
                    navigator.push(Screen.AlarmEdit(alarmId = null))
                }
                false
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        navigator.saveState(outState)
    }
}
