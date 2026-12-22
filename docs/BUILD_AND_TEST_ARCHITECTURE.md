# Build and test architecture

## Version ownership

`gradle/libs.versions.toml` is the single source of truth for Android Gradle Plugin, Kotlin style/static-analysis plugins, Cefrium, and application/test libraries. Build scripts should reference catalog aliases rather than embedding dependency versions. Keep native toolchain versions (NDK and CMake) in the Android build configuration because they are part of the Android toolchain rather than Maven coordinates.

## Module boundaries

Nova currently has one Android application module. Do not split it into Gradle modules until dependency direction and Android framework ownership are explicit: `:app` owns the manifest, Android lifecycle, engine adapters, UI composition, and Android-specific storage. The `data`, `engine`, `security`, and feature-owned `ui` packages are source boundaries today, not independently buildable modules. A future extraction should proceed from pure policies/contracts to storage implementations, then engine adapters, and only then UI, with one-way dependencies and no reverse dependency from data or engine into UI.

## Test layers

- `app/src/test` contains fast JVM tests for deterministic policy, serialization, merge, and lifecycle state decisions.
- `app/src/androidTest` contains Android-backed persistence, Keystore, service, and Activity smoke tests.
- `testDebugUnitTest` is the required fast feedback loop for every PR.
- `connectedDebugAndroidTest` is device/emulator validation and must be reported separately; a green JVM suite does not prove Android framework behavior.
- CI should preserve test reports and fail on test failures. Lint/static-analysis adoption remains report-only until the existing baseline is triaged; do not hide findings by broad suppressions.

## Change discipline

Do not move storage, UI, or engine code across boundaries in the same change as a behavior change unless tests cover the boundary. Preserve the distinction between browser-scoped 1VPN, Guest-only Tor, Private direct routing, and normal-tab DNS/firewall policy. Never treat an unavailable engine or privacy service as a successful secure route.
