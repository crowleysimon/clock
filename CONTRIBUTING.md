# Contributing

Thanks for contributing to Clock. Keep changes focused, thoroughly tested, and true to
the keypad-first, privacy-first design.

## Local setup

1. Clone [`crowleysimon/family-ui`](https://github.com/crowleysimon/family-ui) and
   [`crowleysimon/clock`](https://github.com/crowleysimon/clock) as sibling
   directories:
   ```sh
   git clone https://github.com/crowleysimon/family-ui.git
   git clone https://github.com/crowleysimon/clock.git
   cd clock
   ```
   (`settings.gradle.kts` resolves `../family-ui` automatically, or you can pass
   `-PfamilyUiDir=/path/to/family-ui` / `FAMILY_UI_DIR`.)
2. Ensure JDK 21 and the Android SDK (`minSdk` 34, `compileSdk` 37.1) are available via
   `ANDROID_HOME` or a gitignored `local.properties` containing `sdk.dir=...`.

## Verification

Run Android Lint and Robolectric unit tests as **separate** Gradle invocations.
Co-running K2 FIR lint analysis with test sources can intermittently crash:

```sh
./gradlew :app:lintDebug --console=plain
./gradlew :app:testDebugUnitTest --console=plain
./gradlew :app:assembleDebug --console=plain
./gradlew :benchmark:assemble --console=plain
```

The test suite runs on the JVM with Robolectric and requires no device. Behavior
changes should include tests (and if you test on real hardware, mention the device and
Android version in your PR).

## Guidelines

- Target the `main` branch and keep pull requests focused on a single logical change.
- Design for **keypad-first UX**: every action must work with D-pad/T9 navigation and
  `1`–`9` shortcuts (no touch-only controls), targeting narrow portrait screens
  (200–320 dp wide).
- Follow Kotlin official code style and conventional commit prefixes (`feat:`, `fix:`,
  `docs:`, `chore:`).
- Respect the privacy scope: no accounts, analytics, tracking, or new permissions or
  network destinations without prior discussion.

## Reporting bugs and security issues

- Bugs: open a GitHub issue.
- Security: see [SECURITY.md](SECURITY.md) — please do not open a public issue.

## License

By contributing to Clock, you agree that your contributions will be licensed under
the [Apache License 2.0](LICENSE).
