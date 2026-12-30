# Nova Browser â Blood migration programme

**Status:** Phases 1–2 are merged. The Phase 3/4 ARM64 runtime integration and selected production policy adoption are in PR #281 and under final validation. Phase 7–9 architecture, retirement guards and optimization closure criteria are documented in [BLOOD_PHASE7_9_CLOSURE.md](BLOOD_PHASE7_9_CLOSURE.md). Selected deterministic policy callers use Blood-first dispatch with Kotlin fallback; this is not a full application migration.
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

### Phase 1 â compiler and policy spike (this PR)

- Pin Blood 0.0.27 and add an isolated, capability-free Blood package.
- Add a small Guest Tor fail-closed policy primitive and executable tests.
- Add a checksum-verified Linux x86_64 compiler CI job.
- Do not wire this prototype into the Android app yet.

**Exit:** the Blood compiler checksum verifies, blood check passes, and the Blood tests pass on CI. This proves the host compiler/test path only, not Android support.

### Phase 2 â Android ABI feasibility

- Build minimal Blood shared/static outputs for arm64-v8a, armeabi-v7a, and x86_64 using documented and reproducible toolchain support.
- Prove JNI calls, callback/thread attachment, exception propagation, cancellation and memory ownership in a minimal Android instrumentation host.
- Verify APK packaging, ABI splits, 4 GB device memory behaviour and reproducible clean builds.
- If Blood cannot target an Android ABI, retain a minimal NDK/C ABI bridge and document the exact boundary; do not claim an all-Blood Android binary.

**Exit:** real Android instrumentation tests pass for every shipped ABI. A Linux ARM64 compiler binary alone does not satisfy this gate.

### Phase 3 â shared domain core

- Port pure URL, navigation, session-mode and policy logic from Rust/Kotlin into Blood.
- Use differential tests against the current Rust/Kotlin implementation before switching call sites.
- Keep public C ABI stable while replacing one subsystem at a time.

**Exit:** parity tests, fuzz/property tests and ABI tests pass; the old implementation remains available for rollback until parity is established.

### Phase 4 â services and persistence

- Port repositories, serialization, history/bookmarks/reading-list models, download state and non-secret data services.
- Preserve database schema compatibility and migration rollback.
- Keep secrets in Android Keystore-backed code until Blood integration is audited and independently reviewed.

**Exit:** persistence compatibility, corruption/recovery tests and data-isolation tests pass.

### Phase 5 â network, privacy and Tor orchestration

- Port policy/orchestration only after explicit capability and failure semantics are proven.
- Keep production TLS/crypto on audited Android/OS-backed implementations; Blood 0.0.27 explicitly warns its crypto/TLS are unaudited.
- Prove relay authentication, identity rotation, request isolation, timeout/cancellation and fail-closed behaviour with adversarial tests.

**Exit:** security review and regression suite pass. No security-critical migration based solely on compilation.

### Phase 6 â AI orchestration and browser features

- Port provider-neutral AI task/state logic, page summarization orchestration, tab groups, reading list, discover/RSS and other pure application services.
- Keep provider secrets in secure platform storage and preserve explicit user consent for page-data transmission.

**Exit:** feature parity and privacy tests pass across Normal, Private and Guest modes.

### Phase 7 â Android UI and lifecycle

- Keep Activities, intents, permissions, IME, accessibility, file picker, media, notifications and process recreation in the proven Android/Kotlin layer until Blood demonstrates equivalent framework and lifecycle semantics.
- Keep Cefrium and GeckoView as external engine integrations behind their existing adapters.
- Port only presentation-independent policy to Blood after differential parity; do not translate Android framework calls into untested wrappers.

**Status:** Android ownership boundaries and explicit non-migration decision are documented in `docs/BLOOD_PHASE7_9_CLOSURE.md`. Full UI replacement is not approved because equivalent lifecycle/accessibility support and device acceptance have not been demonstrated.

### Phase 8 â remove legacy application code

- Remove Kotlin/Java/C++/Rust only after all production call sites are migrated, parity is proven, rollback works and every supported ABI has runtime coverage.
- Keep Gradle, Android manifest, platform APIs, NDK glue and vendor engine adapters wherever technically required.
- Retain existing implementations as compatibility paths for unsupported Blood ABIs.
- Keep password-manager, vault credential handling, autofill, encryption and credential database code entirely outside the migration.

**Status:** Retirement criteria and an automated boundary guard are added. Legacy code deletion is deliberately deferred: production callers remain unchanged and all-ABI runtime parity is not established.

### Phase 9 â optimization, cleanup and migration closure

- Benchmark migrated modules against retained references using identical browser workloads.
- Measure cold-start, p50/p95 latency, allocations, JNI overhead, native memory, APK size and low-memory behaviour.
- Remove duplicated legacy policy only after differential tests, ABI coverage, rollback and release acceptance pass.
- Document platform/security exceptions rather than shipping untested rewrites.

**Status:** Measurement protocol and closure checklist are documented. Benchmark and release evidence remains outstanding; no performance improvement or physical-device acceptance is claimed.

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
- PR #281 now targets main and consolidates the Phase 3 optional JNI/APK integration with the Phase 4 policy adoption. PR #278 is the earlier packaging slice and is superseded by the consolidated PR.
- PR #281 consolidates portable policy ports for find-in-page, navigation input/search encoding, memory budget, engine eviction, PiP, safe engine handoff and Data Saver. It now also contains pure Blood policy ports and tests for Split View admission, offline snapshot response eligibility and engine selection.
- The new Phase 5 additions are policy-only. They do not replace TLS, crypto, Tor control, relay authentication or the production network stack.
- PR #270 contains the module-boundary rules and this roadmap. Its CI is rerunning after synchronization with main.
- Selected production Kotlin policy callers use Blood-first dispatch with retained Kotlin fallback. URL resolution and search URL encoding remain in the existing Rust/Kotlin layers. Existing implementations remain the compatibility path on unsupported ABIs.
- The password manager, vault credential handling, autofill, encryption, database schema and related logic are outside this migration and must remain untouched.
- Physical-device acceptance has not been performed or claimed.


## Phase 7â9 closure artefacts

- `docs/BLOOD_PHASE7_9_CLOSURE.md` records Android platform ownership, legacy retirement criteria, optimization protocol and the remaining evidence gates.
- `scripts/verify-blood-migration-boundaries.sh` allowlists only audited fallback-wrapped policy callers, requires runtime-optional Blood loading, and prevents unvalidated ABI packaging.
- `.github/workflows/blood-migration-boundaries.yml` runs that guard in CI.
