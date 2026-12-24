# Nova Browser Architecture Maturity Roadmap

This roadmap moves Nova from basic modular boundaries to advanced, testable, production-grade behavior. A level is complete only when its acceptance evidence exists; a source change or passing compile alone does not qualify.

## Maturity levels

- **Basic — separated:** responsibilities have explicit owners; no placeholder behavior or cross-engine state leakage.
- **Standard — reliable:** lifecycle, errors, cleanup, and fallback paths are deterministic and covered by JVM tests.
- **Advanced — enforceable:** security boundaries fail closed, concurrency/resource limits are explicit, and regression tests exercise adversarial and failure paths.
- **Production-grade — evidenced:** physical-device, performance, privacy-leak, recovery, and release evidence exists for supported Android devices.

## Five workstreams

### 1. Guest Tor isolation

- **Basic:** Guest-only GeckoView path; embedded Tor SOCKS endpoint; authenticated loopback HTTP CONNECT relay; no direct-network or 1VPN fallback.
- **Standard:** per-site Tor isolation identity; remote DNS through Tor; verified Tor readiness/exit before use; control-state coordination; deterministic startup and teardown.
- **Advanced:** bounded handshake admission and tunnel capacity; strict HTTP framing and hop-by-hop header removal; validated WebSocket-only upgrades; exact body-byte limits; navigation identity transactions with commit/rollback; active-tunnel readiness polling; cancellation-safe Tor-control queries.
- **Production-grade:** physical-device DNS/IPv6/UDP/QUIC/WebRTC leak tests, process-death and service-restart recovery, captive-portal behavior, exit verification, and sustained multi-tab load tests.

**Current evidence:** the relay/control hardening and JVM regression suite are being validated in PR #215. Physical-device acceptance remains outstanding. This is not a Tor Browser-equivalence claim.

### 2. GeckoView private and Guest lifecycle

- **Basic:** Private and Guest use GeckoView-only isolated runtimes/profiles; no cookie, cache, or profile migration from Cefrium.
- **Standard:** session creation/destruction, delegate ownership, downloads, permissions, and Tor lifecycle are explicit and independently testable.
- **Advanced:** lifecycle coordinators own agent/session/Tor transitions; navigation callbacks commit or roll back site identity; memory pressure, process loss, and repeated start/stop are idempotent.
- **Production-grade:** device tests for background/foreground transitions, process recreation, storage isolation, permission prompts, downloads, and long-session memory stability.

**Current evidence:** coordinator extraction is in PR #209; Tor navigation transaction changes are in PR #215. These overlapping Activity changes must be reconciled before either is treated as fully integrated.

### 3. Cefrium normal-tab engine

- **Basic:** Cefrium is the default for eligible Normal tabs; GeckoView is the controlled fallback.
- **Standard:** a single adapter owns browser instances, callbacks, lifecycle, and resource cleanup; route state is browser-scoped.
- **Advanced:** proxy/1VPN failures are classified and fail closed; engine eligibility, fallback, memory eviction, site cleanup, and handoff policies are explicit and covered by JVM tests.
- **Production-grade:** real-device compatibility, crash recovery, renderer-process pressure, proxy reconnect, and performance comparisons across the supported Android baseline.

**Current evidence:** the adapter, route controller, failure registry, and focused JVM tests already exist on `main`. Do not rewrite them without a demonstrated missing invariant.

### 4. Core browser infrastructure

- **Basic:** engine selection and tab/session ownership are explicit rather than hidden in Activity conditionals.
- **Standard:** routing, memory eviction, safe handoff, PiP, tab groups, and Split View use focused controllers/policies with lifecycle tests.
- **Advanced:** state transitions are deterministic under concurrent navigation, tab closure, engine failure, process recreation, and memory pressure; resource budgets are measurable.
- **Production-grade:** stress/chaos tests, performance budgets on 4 GB Android devices, crash telemetry, and long-running regression evidence.

**Current evidence:** engine/routing/eviction/memory/PiP/Split View/handoff policies and JVM tests are already present on `main`. Continue by strengthening invariants, not duplicating policy classes.

### 5. Quality and review automation

- **Basic:** Android build, unit tests, YAML validation, and GitHub Actions checks run on pull requests.
- **Standard:** Qodo PR-Agent (the open-source `the-pr-agent/pr-agent` GitHub Action) reviews opened, reopened, synchronized, and explicitly requested PRs; CodeQL and existing Rust/web/structure checks remain active.
- **Advanced:** SonarQube Cloud analyzes compiled Kotlin/Android sources and enforces a quality gate; a separate hosted Qodo review integration can be enabled when its app/account is installed and connected; KtLint/Detekt become blocking only after the existing baseline is clean.
- **Production-grade:** signed release provenance, dependency/SBOM checks, fuzzing/security regression, device-matrix acceptance, and reproducible release verification.

**Current evidence:** Qodo PR-Agent synchronize/review-request triggers are merged in PR #216; the event-concurrency guard is merged in PR #220. SonarQube is configured but skips until `SONAR_TOKEN`, `SONAR_PROJECT_KEY`, and `SONAR_ORGANIZATION` exist. A separate hosted Qodo review integration is not yet verified as connected. KtLint/Detekt remain report-only.

## Integration order

1. Finish and validate PR #215's Tor relay/control/navigation regressions.
2. Reconcile PR #209's GeckoView lifecycle extraction with the Tor changes; do not merge overlapping Activity versions independently.
3. Keep Cefrium and core policy components intact unless tests identify a concrete gap.
4. Enable SonarQube credentials and Qodo integration, then promote their reviews to required gates.
5. Complete physical-device acceptance before claiming production-grade privacy or release readiness.

## Non-negotiable product boundaries

- Normal tabs: Cefrium-first; GeckoView only as the defined fallback.
- Private and Guest: GeckoView-only, isolated storage/profile.
- Guest Tor: Guest-only and fail-closed; no direct or 1VPN fallback.
- 1VPN remains browser-scoped, not Android-wide `VPNService`.
- No cross-engine cookie/profile/cache migration; extensions remain out of scope.
- Never claim Tor Browser equivalence or physical-device leak-proofing from source tests alone.
