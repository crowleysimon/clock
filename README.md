<div align="center">

# Clock

**Keypad-first timers, alarms, and stopwatch for compact Android phones.**

[![CI](https://github.com/crowleysimon/clock/actions/workflows/ci.yml/badge.svg)](https://github.com/crowleysimon/clock/actions/workflows/ci.yml)
![Android 14+](https://img.shields.io/badge/Android-14%2B-3DDC84?logo=android&logoColor=white)
![Kotlin · Jetpack Compose](https://img.shields.io/badge/Kotlin_%C2%B7_Jetpack_Compose-7F52FF?logo=kotlin&logoColor=white)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)

</div>

<p align="center"><img src="docs/screenshots/timers-light.png" width="240" alt="Clock active countdown timers with wavy progress bars in light theme" />&nbsp;&nbsp;<img src="docs/screenshots/alarms-dark.png" width="240" alt="Clock alarms list in dark theme" /></p>

Setting a countdown on a physical keypad should feel like punching numbers into a kitchen timer: hit `Call`, key in `1·2·3` for 1 m 23 s, and press `OK`. Clock puts concurrent timers front and centre alongside `hhmm` keypad alarms and a lap-tracking stopwatch, with every screen built for the D-pad and number keys while touch still works when you want it.

## Highlights

- **Timers (core)** — multiple concurrent countdown timers entered with microwave digits (`1·2·3` = 1 m 23 s, `1·0·0·0·0` = 1 h; up to six digits, capped at `99:59:59`). Rows count down at 1 Hz; a live notification runs while the app is closed.
- **Alarms** — Room-backed, one-shot or repeating (`ONCE`, `DAILY`, `WEEKDAYS`, `WEEKENDS`), scheduled with exact `AlarmManager` (+ inexact fallback when exact-alarm access is missing), re-armed after reboot or time/time-zone changes, and snoozable for 5/10/15 minutes.
- **Stopwatch** — centisecond readout, laps as split + delta, start/pause/resume/reset, and elapsed time in the running notification.
- **Lock-screen ringing** — full-screen ring face over the lock screen (`RingingActivity`); the system default alarm sound loops and vibration repeats until dismissed.
- **Cross-app integration & intents** — handles `SET_ALARM`, `SET_TIMER`, `SHOW_ALARMS`, and `SHOW_TIMERS`, and exposes a read-only `ContentProvider` (`content://com.crowleysimon.clock.status/summary`) for Launcher's status strip.
- **Settings** — theme mode and hint-bar style (following shared Panel preferences unless overridden locally, with **Follow family** reset), snooze length, exact-alarm, notification, and full-screen intent grant status/jumps, and licences.

### Deliberate scope boundaries

No standalone clock face (the status bar already shows the time on a narrow screen), no world clock, and no per-alarm sound/volume pickers (the system default alarm sound rings).

### Background behaviour

A foreground `ClockService` (type `specialUse`) hosts the app-wide state machine:

- While timers count down or the stopwatch runs, the low-importance `running` notification updates at 1 Hz even when the UI is closed.
- When a timer or alarm fires, the high-importance `alarm` notification takes over the foreground slot with a full-screen intent (plus Snooze/Dismiss actions for alarms).
- `BootReceiver` and `TimeChangeReceiver` re-arm enabled alarms and active timers after reboot, clock changes, or time-zone changes.

## Keypad controls

| Screen | Keys |
|---|---|
| Home (all tabs) | Left/Right cycle Timers / Alarms / Stopwatch tabs (wrap); Up/Down move list; `1`–`9` jump to and activate first nine rows; Call = new timer entry; `*` = Settings |
| Timers tab | OK on **New timer** → entry; OK on a running row → cancel-confirm dialog |
| Timer entry | Digits append (`h`/`m`/`s` left-to-right); Back erases one digit, empty Back pops; OK starts timer and returns home |
| Alarms tab | OK toggles alarm enabled/disabled; `*` → More (Edit, Delete with confirm); Call = new alarm |
| Alarm edit | Digits = `hhmm` (`730` = 7:30); Left/Right cycle repeat schedule; OK saves; Back erases a digit / pops |
| Stopwatch | OK activates focused control row (Start / Pause·Lap / Resume·Reset, numbered `1`–`3`); Left/Right cycle tabs |
| Settings | OK selects; ◀▶ adjusts theme, snooze length, and hint-bar style; OK on permission rows opens system grant settings |
| Ringing face | Alarm: Call = snooze, OK/Back = dismiss; Timer: any key dismisses |

Every shortcut has an on-screen equivalent in the pinned `HintBar`, and focus/selection survive push/pop navigation cycles.

## Privacy & permissions

- **No accounts, no analytics, no tracking, and no outbound network requests of its own** (`android:allowBackup="false"` and `android:usesCleartextTraffic="false"` in `app/src/main/AndroidManifest.xml`).
- **Local permissions only.** `app/src/main/AndroidManifest.xml` declares no `INTERNET` permission (`POST_NOTIFICATIONS`, `USE_EXACT_ALARM`, `USE_FULL_SCREEN_INTENT`, `VIBRATE`, `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE`, and `FOREGROUND_SERVICE_SPECIAL_USE` only). `sentry-android` merges `INTERNET` into the final APK manifest for optional release crash reporting.
- **Optional release crash reporting.** Release builds support optional Sentry crash, ANR, and app-start reporting configured via gitignored `local.properties` (`sentry.dsn`), disabled by default when left empty (and skipped in debug builds; auto-session tracking and bytecode tracing instrumentation are disabled).
- **App-private storage.** Timers, alarms, and preferences live in app-private storage; `ClockStatusProvider` exposes only a read-only summary string, kind, target timestamp, and label locally on the device.

## Building from source

Requires JDK 21 and Android SDK (`minSdk` 34, `compileSdk` 37.1, `targetSdk` 37).

Clone [`crowleysimon/family-ui`](https://github.com/crowleysimon/family-ui) next to this repository (`../family-ui`), or pass `-PfamilyUiDir=/path/to/family-ui` / set `FAMILY_UI_DIR`:

```sh
git clone https://github.com/crowleysimon/family-ui.git
git clone https://github.com/crowleysimon/clock.git
cd clock
```

Create a gitignored `local.properties` with `sdk.dir=/path/to/Android/Sdk` if `ANDROID_HOME` is not set. To enable release APK signing, copy `keystore.properties.example` to `keystore.properties` (gitignored) and point it at your keystore; without `keystore.properties`, `:app:assembleRelease` builds an **unsigned** APK (it does not fall back to debug signing).

Run Android Lint and Robolectric unit tests as **separate** Gradle invocations (co-running K2 FIR lint analysis with test sources can intermittently crash):

```sh
./gradlew :app:lintDebug --console=plain
./gradlew :app:testDebugUnitTest --console=plain
./gradlew :app:assembleDebug --console=plain
./gradlew :benchmark:assemble --console=plain
```

Baseline and startup profiles are stored under `app/src/main/generated/baselineProfiles/` and exercised via `:benchmark`.

### Project layout

```text
app/src/main/java/com/crowleysimon/clock/
├── ClockApplication.kt   Application entry point and release-only Sentry init
├── MainActivity.kt       Single activity, intent dispatch, hardware key routing
├── alarm/                AlarmRules (next-fire/snooze + hhmm keypad entry)
├── data/                 Room store (AlarmEntity/Dao/Database/Repository) and Licences
├── di/                   Hilt modules
├── intent/               Standard Android alarm/timer intent parser
├── service/              ClockStateMachine, ClockService, ClockConnection, Notifications, AlarmScheduler, Boot/Time receivers, Ringer
├── settings/             DataStore settings store and shared FamilyPreferences bridge
├── status/               ClockStatusProvider (read-only status provider for Launcher)
├── stopwatch/            StopwatchRules (elapsed time and laps)
├── timer/                DurationEntry (microwave digits), TimerRules, TimerStore
└── ui/                   ClockRoot, Navigator/AppController, formatters, theme, and screens
benchmark/                Macrobenchmark and baseline profile generator
```

## Part of the keypad suite

Built for compact Android keypad phones (such as the Doov R77 Pro and Qin F25) — touch still works when you want it, but every screen is designed to be 100% usable with the physical keypad alone. All twelve apps share [`family-ui`](https://github.com/crowleysimon/family-ui):

- [Browser](https://github.com/crowleysimon/browser) — WebView browser with host ad-blocking & reader mode
- [Clock](https://github.com/crowleysimon/clock) — Alarms, timers, and stopwatch
- [Contacts](https://github.com/crowleysimon/contacts) — System address book with T9 search
- [Files](https://github.com/crowleysimon/files) — Local file manager and document picker
- [Gallery](https://github.com/crowleysimon/gallery) — Local photo and video gallery
- [Games](https://github.com/crowleysimon/games) — Offline keypad games shelf (Sudoku, 2048)
- [Launcher](https://github.com/crowleysimon/launcher) — 9-slot home screen launcher
- [Notes](https://github.com/crowleysimon/notes) — Voice-first local notes and checklists
- [Panel](https://github.com/crowleysimon/panel) — Notification & quick-settings panel
- [Podcasts](https://github.com/crowleysimon/podcasts) — Offline-capable podcast player
- [RSS](https://github.com/crowleysimon/rss) — Local RSS/Atom feed reader
- [Weather](https://github.com/crowleysimon/weather) — Local-first forecasts and radar

## License

Licensed under the Apache License, Version 2.0. See [LICENSE](LICENSE) for the full text.

- [CONTRIBUTING.md](CONTRIBUTING.md)
- [SECURITY.md](SECURITY.md)
- [THIRD_PARTY.md](THIRD_PARTY.md)
