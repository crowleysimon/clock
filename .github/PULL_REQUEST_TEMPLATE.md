## Summary

<!-- Describe what this PR changes and why. Link any related issue. -->

## Target branch

- Targets `main`

## Verification

Run Android Lint and Robolectric unit tests as separate Gradle invocations (co-running K2 FIR lint analysis with test sources can intermittently crash):

- [ ] `./gradlew :app:lintDebug --console=plain` passes
- [ ] `./gradlew :app:testDebugUnitTest --console=plain` passes
- [ ] `./gradlew :app:assembleDebug --console=plain` passes
- [ ] `./gradlew :benchmark:assemble --console=plain` passes
- [ ] New or changed behavior has tests and every new action is reachable with the D-pad/keypad
- [ ] Documentation updated where needed
