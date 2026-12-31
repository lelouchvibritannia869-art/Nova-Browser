# Blood Android integration

**Status:** Staged production adoption of portable policy logic. Blood is an optional Android ARM64 policy runtime; Kotlin remains the compatibility and recovery implementation.

## Runtime boundary

- Nova's existing Rust core remains built for every currently packaged Android ABI.
- Blood 0.0.27 is cross-compiled for Android ARM64 and packaged as `libnova_policy.so` only in `arm64-v8a`.
- `nova_jni` does **not** link against the Blood library. It uses `dladdr` on its own loaded library to derive the absolute sibling path to `libnova_policy.so`, then calls `dlopen` on that path with `RTLD_NOW | RTLD_LOCAL` and resolves exports with `dlsym`. This avoids relying on a bare soname inside Android's linker namespace. A missing or unloadable Blood library therefore does not prevent Nova's existing JNI library from loading.
- JNI methods return `-1` when the optional library or export is unavailable. Kotlin dispatch treats missing, invalid, linkage-failed, or runtime-failed results as unavailable and executes the retained Kotlin implementation.
- Other shipped ABIs continue to use the existing Kotlin/Rust paths. No ABI is removed or claimed as Blood-supported without a native build and runtime test.

## Production policy call sites

Blood-first dispatch is wired for deterministic policy decisions:

- Guest Tor request readiness and fail-closed routing gate.
- Normal/Private/Guest engine preference.
- Live-engine memory budget and inactive Normal-tab eviction.
- Picture-in-Picture eligibility and safe engine handoff.
- Split View eligibility.
- AI browser-agent permission decisions and task-start input/context bounds.
- Data Saver resource classes (images, media, and prefetches).
- Offline snapshot response-status and GET-body rules.
- Isolated GeckoView Find-in-Page restart decisions.

The original Kotlin implementations remain as fallback and platform-level guardrails. AI permission dispatch is conservative: Blood may strengthen a decision but cannot relax the Kotlin decision. Guest Tor remains fail-closed. Private and Guest remain GeckoView-only with isolated profiles and storage.

## Build and validation

The Android CI, Android Release, and APK packaging workflows share `scripts/build-blood-android-arm64.sh`, which runs `blood check` and `blood test`, compiles the ARM64 cdylib, stages it for debug and release APK builds, and asserts the complete exported-symbol set. Both CI and the actual Android Release workflow verify the Blood library is present in the ARM64 release APK before signing/publishing. The existing Rust core is still built for arm64-v8a, armeabi-v7a, and x86_64; Blood is packaged only for ARM64.

Host policy tests, cross-compilation, exported-symbol checks, APK packaging, and instrumentation tests are distinct gates. The instrumentation test skips only when the emulator primary ABI is not ARM64; on an ARM64 APK, an unavailable Blood library or export fails the test. A successful cross-build or APK packaging check is not proof of physical-device runtime behavior or support for another ABI. Physical-device, chipset-specific, lifecycle/process-death, and performance acceptance remain separate release gates.

## Deliberately retained outside Blood

- Android framework/UI, lifecycle, permissions, IME, accessibility, media, notifications, and process recreation remain Kotlin/AndroidX.
- Cefrium and GeckoView upstream/vendor internals remain unchanged.
- Existing Rust URL resolution and Kotlin search URL encoding remain in their current layers until a compatible, parity-tested cross-ABI interface is established.
- TLS, cryptographic primitives, password-manager storage and encryption, vault credentials, credential key management, and authentication cryptography are excluded. The existing password manager is not part of this migration.

## Retirement criteria

Do not delete a Kotlin/Rust fallback merely because the Blood implementation compiles. Retire an individual fallback only after differential parity tests, supported-ABI coverage, runtime availability/recovery tests, regression tests, and measured performance evidence pass for every shipped configuration. Until then, Blood remains an optional implementation with the existing code as the compatibility path.


The Cefrium load-start callback classifier is exposed as `nova_cefrium_load_start_action`. It returns a small decision code. The Kotlin caller accepts only codes `0..3`, treats an accepted code as authoritative, and falls back to Kotlin when the native result is unavailable or out of range. Generation counters remain owned by Kotlin.
