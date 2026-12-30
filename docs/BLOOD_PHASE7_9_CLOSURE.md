# Blood migration: Android boundaries and Phases 7â9 closure

**Scope:** complete the safe engineering work for Android UI/lifecycle, legacy retirement, and optimization/closure without claiming unsupported platform replacement or deleting working code prematurely.

## Phase 7 â Android UI and lifecycle boundary

### Decision

The Android application shell remains Kotlin/AndroidX. Blood 0.0.27 has not demonstrated a production-equivalent Android framework binding for the complete set of Activity lifecycle, intents, IME, accessibility, file picker, media, notifications, process recreation and browser-engine view embedding required by Nova. Therefore this phase does **not** replace Activities or UI screens with Blood.

This is an explicit compatibility decision, not an unfinished attempt to translate Android framework calls into Blood.

### Ownership map

| Responsibility | Retained implementation | Blood role |
|---|---|---|
| Activity, Fragment, lifecycle, intents, permissions | Kotlin / Android framework | None until parity is proven |
| Views, Compose/UI widgets, IME, accessibility | Android UI toolkit | Pure presentation-independent policy only |
| File chooser, downloads, media, notifications | Android framework + Kotlin adapters | Portable decision logic only |
| Cefrium and GeckoView view/session APIs | Vendor engine APIs + Kotlin adapters | Never reimplement vendor internals |
| Cross-component portable decisions | Existing Kotlin/Rust reference | Blood candidate after differential parity |
| Native ABI and library loading | C/C++ JNI + Gradle packaging | Blood exports stable C ABI for supported ABI only |

### Exit assessment

- [x] Platform ownership boundaries documented.
- [x] Third-party browser engines explicitly retained behind adapters.
- [x] Private/Guest GeckoView isolation and Normal-tab engine policy preserved as invariants.
- [x] Production UI migration explicitly blocked until lifecycle, accessibility and process-recreation parity can be demonstrated.
- [ ] Full Android instrumentation, manual accessibility and process-death acceptance on supported devices.
- [ ] Physical-device acceptance on the low-memory target.

**Phase 7 status:** architecture decision and safe boundary definition complete; full UI replacement is intentionally not approved. Release acceptance remains open.

## Phase 8 â legacy code retirement

### Retirement rule

Legacy Kotlin, Java, C++ or Rust may be removed only when all of the following are true for the exact module being retired:

1. Every production caller uses the replacement through a stable interface.
2. Differential tests cover normal, boundary, malformed and failure inputs.
3. Runtime tests pass on every shipped ABI where the replacement is enabled.
4. Unsupported ABIs retain a working implementation with no feature loss.
5. Database, storage, session and security behaviour is unchanged.
6. Rollback to the retained implementation is tested.
7. Full release build, privacy/security regression and performance checks pass.

### Current disposition

- Keep Kotlin Android shell, AndroidX and Gradle integration.
- Keep C/C++ JNI bridge and Rust compatibility implementation where required by the current ABI matrix.
- Keep GeckoView and Cefrium vendor integrations and their Kotlin adapters.
- Keep all current implementations as rollback/reference paths while Blood remains an optional policy backend.
- Do not remove code merely because a Blood policy equivalent compiles.
- Do not alter the password manager, vault credential handling, autofill, credential storage, encryption or database schema as part of this programme.

### Automated guard

`scripts/verify-blood-migration-boundaries.sh` allows only an explicit set of production policy adapters that use `BloodPolicyRuntime` fallback dispatch, verifies Blood is runtime-loaded rather than linked into `nova_jni`, and rejects packaging the Blood library into ABIs other than `arm64-v8a`.

**Phase 8 status:** retirement criteria and automated guard complete; legacy deletion is correctly deferred because the production migration and all-ABI runtime parity gates are not met. This is not a release-ready legacy-removal claim.

## Phase 9 â optimization, cleanup and closure

### Measurement protocol

Do not use compiler throughput, source-line count or microbenchmarks alone to justify a production switch. Compare Blood and the retained implementation on identical inputs and devices/build configurations.

| Metric | Required measurement |
|---|---|
| Cold start | Time from process start to first usable browser surface |
| Navigation | Median and p95 policy/decision overhead on representative page loads |
| Memory | Java heap, native heap, RSS/PSS and peak during tab churn |
| Allocation | Allocation count/bytes and JNI crossing overhead |
| APK | Per-ABI and universal APK size, compressed and installed |
| Low-memory behaviour | Engine eviction, background process pressure, tab restore |
| Correctness | Differential corpus, fuzz/property tests, error and cancellation parity |
| Stability | Repeated navigation, process recreation and long-session soak |

### Optimization order

1. Establish baseline measurements on the retained implementation.
2. Measure Blood policy execution and JNI crossing overhead separately.
3. Compare identical workloads with warm and cold process states.
4. Profile allocations and native memory before considering pooling or caching.
5. Verify no performance change violates the 4 GB target or increases APK size beyond the project budget.
6. Remove duplicate code only after all parity and rollback gates pass.
7. Record regressions and retain the faster/safer implementation per module; Blood adoption is not a goal in itself.

### Closure checklist

- [x] Compiler version and host-test boundary pinned/documented.
- [x] ARM64 Blood build and APK packaging path represented in CI.
- [x] Existing Rust build remains responsible for other currently supported Android ABIs.
- [x] Approved production policy caller allowlist and fallback requirement are guarded by an automated check.
- [x] Platform and security exceptions are explicit.
- [ ] Full differential parity for every migrated module.
- [ ] Emulator/runtime instrumentation for every shipped ABI.
- [ ] Reproducible performance baseline and comparison report.
- [ ] Release, privacy/security and long-session regression acceptance.
- [ ] Physical-device validation on the low-memory target.

**Phase 9 status:** optimization protocol, compatibility guard and closure criteria complete; benchmark and release acceptance evidence remains outstanding. No performance improvement is claimed before measurement.

## Overall Phase 7â9 result

The architecture and retirement work that can be completed safely without a proven all-ABI Blood runtime is now specified and guarded. The remaining unchecked items are evidence gates, not tasks that can be honestly completed by writing placeholder code. Phases 7â9 must not be marked fully release-complete until those tests and measurements exist.

## Non-negotiable invariants

- Normal tabs retain the established Cefrium-preferred policy and fallback.
- Private and Guest remain GeckoView-only with isolated profiles/storage.
- Guest Tor remains fail-closed; no Tor Browser equivalence claim.
- 1VPN remains browser-proxy-only.
- No cross-engine cookie, profile or storage sharing.
- No unaudited Blood crypto/TLS for credentials, vault, Tor relay authentication or transport security.
- No password-manager or autofill migration.
- No ABI is dropped to make Blood adoption appear complete.
