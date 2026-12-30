# Nova Browser — Blood migration programme

**Status:** Phase 1 foundation merged; Phase 2 ARM64 feasibility and Phase 3 Android JNI/APK integration are under review. Several pure policy ports are in separate validation PRs. No production navigation or application call site has been switched to Blood.
**Target compiler:** Blood 0.0.27 (pinned in blood/workspace.blood).
**Target strategy:** attempt a Blood-first rewrite of Nova-owned code, while preserving working product behaviour and retaining platform/third-party adapters wherever the toolchain cannot replace them.

## Why this is staged

Nova is currently an Android application whose production shell is Kotlin and whose browser engines are platform integrations: Cefrium and GeckoView. It also contains C++/JNI glue, a Rust shared core, Gradle build logic, and separate Swift/JavaScript prototypes. Replacing file extensions or translating code mechanically would not constitute a working migration.

Blood 0.0.27 is explicitly pre-alpha and warns that its crypto and TLS packages are unaudited. The published Linux ARM64 compiler archive is not proof that Blood can emit and link Android NDK targets. The Blood FFI guide documents native targets, but the listed Linux ARM64 static-library target is not an Android ABI. The first-party pkg/ui/android host is evidence of Android integration work, not proof that Nova can replace an Android Activity, GeckoView, Cefrium, or the complete Android application lifecycle today.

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

### Phase 1 — compiler and policy spike (this PR)

- Pin Blood 0.0.27 and add an isolated, capability-free Blood package.
- Add a small Guest Tor fail-closed policy primitive and executable tests.
- Add a checksum-verified Linux x86_64 compiler CI job.
- Do not wire this prototype into the Android app yet.

**Exit:** the Blood compiler checksum verifies, blood check passes, and the Blood tests pass on CI. This proves the host compiler/test path only, not Android support.

### Phase 2 — Android ABI feasibility

- Build minimal Blood shared/static outputs for arm64-v8a, armeabi-v7a, and x86_64 using documented and reproducible toolchain support.
- Prove JNI calls, callback/thread attachment, exception propagation, cancellation and memory ownership in a minimal Android instrumentation host.
- Verify APK packaging, ABI splits, 4 GB device memory behaviour and reproducible clean builds.
- If Blood cannot target an Android ABI, retain a minimal NDK/C ABI bridge and document the exact boundary; do not claim an all-Blood Android binary.

**Exit:** real Android instrumentation tests pass for every shipped ABI. A Linux ARM64 compiler binary alone does not satisfy this gate.

### Phase 3 — shared domain core

- Port pure URL, navigation, session-mode and policy logic from Rust/Kotlin into Blood.
- Use differential tests against the current Rust/Kotlin implementation before switching call sites.
- Keep public C ABI stable while replacing one subsystem at a time.

**Exit:** parity tests, fuzz/property tests and ABI tests pass; the old implementation remains available for rollback until parity is established.

### Phase 4 — services and persistence

- Port repositories, serialization, history/bookmarks/reading-list models, download state and non-secret data services.
- Preserve database schema compatibility and migration rollback.
- Keep secrets in Android Keystore-backed code until Blood integration is audited and independently reviewed.

**Exit:** persistence compatibility, corruption/recovery tests and data-isolation tests pass.

### Phase 5 — network, privacy and Tor orchestration

- Port policy/orchestration only after explicit capability and failure semantics are proven.
- Keep production TLS/crypto on audited Android/OS-backed implementations; Blood 0.0.27 explicitly warns its crypto/TLS are unaudited.
- Prove relay authentication, identity rotation, request isolation, timeout/cancellation and fail-closed behaviour with adversarial tests.

**Exit:** security review and regression suite pass. No security-critical migration based solely on compilation.

### Phase 6 — AI orchestration and browser features

- Port provider-neutral AI task/state logic, page summarization orchestration, tab groups, reading list, discover/RSS and other pure application services.
- Keep provider secrets in secure platform storage and preserve explicit user consent for page-data transmission.

**Exit:** feature parity and privacy tests pass across Normal, Private and Guest modes.

### Phase 7 — Android UI and lifecycle

- Evaluate Blood native Android UI against Nova's actual requirements: Activities, intents, IME, accessibility, file picker, media, notifications, WebView/engine embedding and process recreation.
- Port UI only where Blood supports equivalent lifecycle and accessibility semantics.
- Preserve GeckoView and Cefrium as third-party/platform engine integrations unless their vendors provide a supported Blood binding.

**Exit:** Android instrumentation and manual accessibility/lifecycle tests pass; no black-screen or missing-control regressions.

### Phase 8 — remove legacy application code

- Remove Kotlin/Java/C++/Rust only after all production call sites are migrated and parity is demonstrated.
- Gradle, Android manifest and platform packaging may still be required as platform build metadata; “Blood everywhere” cannot mean deleting mandatory Android toolchain files.
- Keep third-party engine code and platform-required adapters outside the rewrite scope where legally/technically required.

**Exit:** clean release build, full CI, ABI matrix, privacy/security regression, performance and physical-device acceptance all pass.

### Phase 9 — optimization, cleanup and migration closure

- Benchmark migrated Blood modules against the retained Kotlin/Rust reference implementations using representative browser workloads; compiler throughput alone is not application performance evidence.
- Measure cold-start cost, steady-state latency, allocations, native memory, APK size and 4 GB device pressure before selecting Blood for production call sites.
- Remove duplicated legacy policy only after differential tests, every supported ABI, rollback and release acceptance pass.
- Keep Gradle, Android manifests, NDK glue, platform APIs and external Cefrium/GeckoView integrations where required; do not treat these compatibility boundaries as failed migration.
- Record any module that cannot safely move to Blood as a documented platform/security exception rather than shipping an untested rewrite.

**Exit:** every production module is either migrated with parity evidence or explicitly retained behind a justified platform/security boundary; all shipped ABIs and platforms remain supported; release, privacy, performance and device acceptance evidence is complete.

## Current known blockers

1. Blood 0.0.27 is pre-alpha and does not promise compatibility before 1.0.
2. Android target triples and NDK linking are not yet demonstrated by this repository's build.
3. Native UI support does not by itself establish full Android framework/API coverage.
4. Blood's crypto and TLS are unaudited; they cannot replace Nova's security-critical primitives.
5. Cefrium and GeckoView are external engines and cannot realistically be rewritten as Nova-owned Blood modules.

## Working rules

- One focused PR per phase/subsystem; never combine a broad rewrite with unrelated feature changes.
- Every port has old-vs-new differential tests and a rollback path.
- No deletion of the old implementation until the new one passes CI and Android instrumentation.
- PR descriptions must distinguish host tests, Android emulator tests and physical-device tests.
- A green host compiler job is not a release-readiness claim.


## Verified work in progress (2026-12-30)

- Phase 1 foundation is merged in PR #265.
- Phase 2 ARM64 cross-compilation and APK packaging checks passed in PR #272, which is merged. This is CI build/packaging evidence, not physical-device runtime validation or proof of Blood support for other Android ABIs.
- Phase 3 JNI/APK integration is in PR #278, now based on main after PR #272 merged. CI is rerunning against the updated base.
- PR #281 consolidates portable policy ports for find-in-page, navigation input/search encoding, memory budget, engine eviction, PiP, safe engine handoff and Data Saver. It now also contains pure Blood policy ports and tests for Split View admission, offline snapshot response eligibility and engine selection.
- The new Phase 5 additions are policy-only. They do not replace TLS, crypto, Tor control, relay authentication or the production network stack.
- PR #270 contains the module-boundary rules and this roadmap. Its CI is rerunning after synchronization with main.
- Production Kotlin callers remain unchanged pending differential parity and Android runtime validation. Existing implementations remain the compatibility path on unsupported ABIs.
- The password manager, vault credential handling, autofill, encryption, database schema and related logic are outside this migration and must remain untouched.
- Physical-device acceptance has not been performed or claimed.
