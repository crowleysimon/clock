# Security policy

## Supported versions

Fixes are applied to the `main` branch. There are no maintained release branches.

## Reporting a vulnerability

Please report security issues privately through GitHub's
[security advisories](../../security/advisories/new) for this repository rather than
opening a public issue. Include the app version, device and Android version, and steps
to reproduce.

## Scope

Clock is local-first with no accounts, no analytics, and no outbound network requests
of its own (`android:allowBackup="false"`, `android:usesCleartextTraffic="false"`).
`app/src/main/AndroidManifest.xml` declares `POST_NOTIFICATIONS`, `USE_EXACT_ALARM`,
`USE_FULL_SCREEN_INTENT`, `VIBRATE`, `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE`,
and `FOREGROUND_SERVICE_SPECIAL_USE`, and declares no `INTERNET` permission, though
`sentry-android` merges `INTERNET` into the final APK manifest.

Areas worth scrutinising include:

- **Status provider (`ClockStatusProvider`)**: exported read-only `ContentProvider` at
  `content://com.crowleysimon.clock.status/summary` exposing only the formatted next
  timer/alarm summary, kind, target timestamp, and label (`insert`, `update`, and
  `delete` throw `UnsupportedOperationException`).
- **Alarm/timer intent entry points (`MainActivity`, `AlarmClockIntents`)**: accepts
  standard `SET_ALARM`, `SET_TIMER`, `SHOW_ALARMS`, and `SHOW_TIMERS` actions.
- **Broadcast receivers & foreground service (`BootReceiver`, `TimeChangeReceiver`,
  `ClockService`, `RingingActivity`)**: `BootReceiver` and `TimeChangeReceiver` listen
  only for protected system broadcasts (`BOOT_COMPLETED`, `TIME_SET`,
  `TIMEZONE_CHANGED`); `ClockService` and `RingingActivity` are non-exported
  (`exported="false"`).
- **Optional release crash reporting (`sentry-android-gradle`)**: release builds only
  (skipped when `FLAG_DEBUGGABLE` is set), crash/ANR/app-start timing only
  (`isEnableAutoSessionTracking = false`, bytecode tracing instrumentation and auto
  integrations disabled). `sentry.dsn` and mapping upload credentials (`sentry.org`,
  `sentry.authToken`) are read from gitignored `local.properties` or Gradle properties
  and never committed; an empty `sentry.dsn` leaves Sentry disabled.
