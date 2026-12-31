# Blood compatibility matrix for Nova

This matrix records what is proven, not what is merely hoped to work. Update it only with reproducible build/test evidence.

| Area | Current implementation | Blood migration status | Required proof |
|---|---|---|---|
| Pure session/navigation policy | Kotlin + Rust | Phase 1 host prototype | Differential tests and property tests |
| Shared core ABI | Rust rlib/cdylib/staticlib + JNI | Blood cdylib spike | Android ABI output and JNI instrumentation |
| Android app shell | Kotlin + AndroidX + Gradle | Not replaced | Activity, lifecycle, IME, intents, accessibility and process recreation tests |
| Cefrium | External Android engine integration | Retain adapter | Supported native binding and navigation parity |
| GeckoView | External Android engine integration | Retain adapter | Supported native binding and private/Guest isolation parity |
| Tor control/relay | Existing Android/native integration | Not migrated | Adversarial fail-closed, auth, identity and cancellation tests |
| Vault and credentials | Android Keystore-backed implementation | Do not migrate crypto yet | Independent security audit and secure platform key custody |
| TLS/cryptography | Platform-backed dependencies | Blocked | Audited implementation; Blood 0.0.27 warns its crypto/TLS are unaudited |
| AI orchestration | Kotlin | Candidate after core | Provider, consent and session-isolation parity tests |
| UI | Android native UI | Experimental Blood UI path | Full Android instrumentation and accessibility tests |
| Build metadata | Gradle, NDK, manifests | Retain as needed | Reproducible Android release packaging |

## Evidence for Phase 1

- Compiler version: Blood 0.0.27.
- Compiler distribution: Linux x86_64 release archive, SHA-256 pinned in .github/workflows/blood-core.yml.
- Source package: blood/nova-policy.
- Automated checks: blood check and blood test on Linux x86_64.

## Evidence added in Phase 2

- Target: android-arm64, API 28+.
- Output: cdylib with generated C header.
- CI: Android NDK 27.2.12479018 and ELF/export verification.
- Not covered: APK packaging, JNI runtime invocation, emulator/device execution, GeckoView, Cefrium, Tor network behaviour, x86_64 or armeabi-v7a Android builds.
