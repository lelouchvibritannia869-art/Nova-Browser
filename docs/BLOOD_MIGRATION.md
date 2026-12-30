# Nova Browser — Blood migration programme

**Status:** Phase 2 Android ARM64 cross-build spike; production app migration has not started.
**Target compiler:** Blood 0.0.27 (pinned in blood/workspace.blood).
**Target strategy:** attempt a Blood-first rewrite of Nova-owned code, while preserving working product behaviour and retaining platform/third-party adapters wherever the toolchain cannot replace them.

## Why this is staged

Nova is an Android application whose production shell is Kotlin and whose browser engines are platform integrations: Cefrium and GeckoView. It also contains C++/JNI glue, a Rust shared core, Gradle build logic, and separate Swift/JavaScript prototypes. Replacing file extensions or translating code mechanically would not constitute a working migration.

Blood 0.0.27 is explicitly pre-alpha and warns that its crypto and TLS packages are unaudited. Its target matrix documents an Android ARM64 target (API 28+) that can emit a cdylib, but does not document Android static-library output. The published compiler archive for Linux ARM64 is a host compiler build, not the Android application target. The first-party pkg/ui/android surface driver provides a Blood UI and Android host integration path, but a native library cross-build alone does not prove a complete APK, Activity lifecycle, accessibility, or browser-engine integration.

Accordingly, the programme must prove compiler, ABI, Android packaging, lifecycle and engine interoperability before deleting any existing implementation. The existing app remains the behavioural reference throughout migration.

## Non-negotiable behaviour

- Normal tabs continue to prefer Cefrium when eligible and use the established fallback policy.
- Private and Guest sessions remain GeckoView-only and keep separate profiles/storage.
- Guest Tor remains fail-closed: no control-channel readiness means no Guest Tor navigation. Do not claim Tor Browser equivalence.
- 1VPN remains a browser proxy, not an Android-wide VPNService.
- No cross-engine cookie, profile, or storage migration/sharing.
- Vault encryption, TLS, Tor control, protected DNS and credential handling must not be weakened or replaced by unaudited Blood crypto.
- No placeholder toggles, fake success states, or silent direct-network fallback.
- Keep the low-memory Android target viable; test on CI and later on the actual 4 GB device before claiming acceptance.

## Phase plan and exit gates

### Phase 1 — compiler and policy spike

- Pin Blood 0.0.27 and add an isolated, capability-free Blood package.
- Add a small Guest Tor fail-closed policy primitive and executable tests.
- Add a checksum-verified Linux x86_64 compiler CI job.

**Exit:** the compiler checksum verifies, blood check passes, and the Blood tests pass on CI. Host compiler/test path proven.

### Phase 2 — Android ARM64 ABI feasibility (this PR)

- Export the tested Guest Tor policy through a narrow C ABI.
- Install a pinned Android NDK in CI and cross-compile the Blood package to android-arm64 (API 28+) as a cdylib.
- Verify the output is an AArch64 ELF shared library, the generated C header exists, and the expected export is present.
- Keep the C ABI adapter minimal and do not connect it to production navigation yet.

**Exit:** host Blood tests and Android ARM64 cross-build checks pass in CI. This does not yet prove APK packaging, JNI invocation, Activity lifecycle, engine integration, or x86_64/armeabi-v7a support.

### Phase 3 — Android host, JNI and packaging

- Build a minimal Android app harness that loads the Blood cdylib and invokes the C ABI from Java/Kotlin.
- Verify exception/trap handling, thread ownership, callback cancellation, memory lifetime and process recreation.
- Evaluate BloodView versus the existing Android Activity shell. Blood's ui.android documentation describes a NativeActivity host and a BloodView Java wrapper; choose only after instrumented comparison.
- Keep Gradle/manifest and platform glue where required.

**Exit:** an installable debug APK runs on an ARM64 emulator/device with instrumentation tests and no regressions.

### Phase 4 — shared domain core

- Port pure URL, navigation, session-mode and policy logic from Rust/Kotlin into Blood.
- Use differential tests against the current Rust/Kotlin implementation before switching call sites.
- Keep public C ABI stable while replacing one subsystem at a time.

**Exit:** parity tests, fuzz/property tests and ABI tests pass; the old implementation remains available for rollback until parity is established.

### Phase 5 — services and persistence

- Port repositories, serialization, history/bookmarks/reading-list models, download state and non-secret data services.
- Preserve database schema compatibility and migration rollback.
- Keep secrets in Android Keystore-backed code until Blood integration is audited and independently reviewed.

**Exit:** persistence compatibility, corruption/recovery tests and data-isolation tests pass.

### Phase 6 — network, privacy and Tor orchestration

- Port policy/orchestration only after explicit capability and failure semantics are proven.
- Keep production TLS/crypto on audited Android/OS-backed implementations; Blood 0.0.27 explicitly warns its crypto/TLS are unaudited.
- Prove relay authentication, identity rotation, request isolation, timeout/cancellation and fail-closed behaviour with adversarial tests.

**Exit:** security review and regression suite pass. No security-critical migration based solely on compilation.

### Phase 7 — AI orchestration and browser features

- Port provider-neutral AI task/state logic, page summarization orchestration, tab groups, reading list, discover/RSS and other pure application services.
- Keep provider secrets in secure platform storage and preserve explicit user consent for page-data transmission.

**Exit:** feature parity and privacy tests pass across Normal, Private and Guest modes.

### Phase 8 — Android UI and lifecycle

- Evaluate Blood native Android UI against Nova's actual requirements: Activities, intents, IME, accessibility, file picker, media, notifications, WebView/engine embedding and process recreation.
- Port UI only where Blood supports equivalent lifecycle and accessibility semantics.
- Preserve GeckoView and Cefrium as third-party/platform engine integrations unless their vendors provide a supported Blood binding.

**Exit:** Android instrumentation and manual accessibility/lifecycle tests pass; no black-screen or missing-control regressions.

### Phase 9 — remove legacy application code

- Remove Kotlin/Java/C++/Rust only after all production call sites are migrated and parity is demonstrated.
- Gradle, Android manifest and platform packaging may still be required as platform build metadata; “Blood everywhere” cannot mean deleting mandatory Android toolchain files.
- Keep third-party engine code and platform-required adapters outside the rewrite scope where legally/technically required.

**Exit:** clean release build, full CI, ABI matrix, privacy/security regression, performance and physical-device acceptance all pass.

## Current known blockers

1. Blood 0.0.27 is pre-alpha and does not promise compatibility before 1.0.
2. The documented Android target is android-arm64 (API 28+) with cdylib output; Android staticlib and Android x86_64 are not in the documented target matrix.
3. Blood's ui.android integration needs a native host or Java BloodView embedding path; this is not a drop-in replacement for Nova's current Activity and engine embedding.
4. Blood's crypto and TLS are unaudited; they cannot replace Nova's security-critical primitives.
5. Cefrium and GeckoView are external engines and cannot realistically be rewritten as Nova-owned Blood modules.

## Working rules

- One focused PR per phase/subsystem; never combine a broad rewrite with unrelated feature changes.
- Every port has old-vs-new differential tests and a rollback path.
- No deletion of the old implementation until the new one passes CI and Android instrumentation.
- PR descriptions must distinguish host tests, Android cross-build tests, emulator tests and physical-device tests.
- A green cross-compiler job is not a release-readiness claim.
