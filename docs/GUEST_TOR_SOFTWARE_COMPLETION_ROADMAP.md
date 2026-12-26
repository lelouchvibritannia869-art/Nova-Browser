# Guest Tor Software Completion Roadmap

**Scope:** Complete Nova's Guest-only Tor networking and authenticated local relay at the software/CI level.  
**Status at 2026-12-26 checkpoint:** Implementation is on PR #215 at `c873c5c13befd516181493f377660e6adc48ddc9`; the full JVM suite, Kotlin analysis, debug/release packaging and APK budget checks passed. Final Android emulator checks, remaining platform matrix jobs, external-review closure, and merge are not complete. This is not a completion declaration.
**Estimate:** 1–3 focused engineering days (approximately 8–20 engineering hours). This is an estimate, not a completion guarantee.

## 1. Definition of 100% software completion

This roadmap is complete only when implementation, automated tests, security review, documentation, CI, and merge gates pass on the final commit merged to `main`.

It does **not** claim physical-device acceptance, real-world anonymity, or Tor Browser equivalence. Device-level DNS, WebRTC, traffic-leak, lifecycle, and low-memory checks remain a separate acceptance milestone.

## 2. Non-negotiable boundaries

- Tor routing is **Guest mode only**. Normal and Private modes must not start or inherit the Guest Tor route.
- Guest uses its isolated GeckoView runtime/profile and must fail closed if Tor is unavailable, unhealthy, or disconnected.
- No direct-network fallback for Guest Tor traffic, including startup, retries, redirects, recovery, or process recreation.
- Remote DNS must remain routed through Tor; never perform local hostname resolution as fallback.
- No cross-mode cookie, profile, storage, or session sharing.
- 1VPN remains a separate browser-proxy feature for eligible normal tabs; it is not Android-wide VPNService and must not be conflated with Tor.
- Do not claim Nova is equivalent to Tor Browser or provides system-wide protection.

## 3. Delivery plan — Basic → Standard → Advanced → Production-grade

### Stage 1 — Basic: implementation and correctness

**Goal:** Make the existing relay and Guest Tor state machine internally consistent.

- [ ] Re-read every open CodeRabbit finding against latest source; fix only findings still valid.
- [ ] Ensure relay listener binds only to loopback, uses an ephemeral port, and is unreachable from LAN/other devices.
- [ ] Verify proxy authentication is mandatory on every accepted request; invalid/missing credentials never reach upstream.
- [ ] Verify CONNECT authority parsing, HTTP header parsing, duplicate framing rejection, Host validation, and IPv4/IPv6/IDN handling.
- [ ] Verify request-body forwarding respects Content-Length exactly, including zero-length bodies and reads containing trailing bytes.
- [ ] Ensure WebSocket upgrade admission and rewriting use one consistent predicate; non-WebSocket upgrades must not bypass request-byte limits.
- [ ] Verify hop-by-hop and Connection-nominated headers are stripped safely while required WebSocket semantics are preserved.
- [ ] Verify SOCKS5 username/password negotiation and remote-DNS behavior; no local-DNS or direct-socket fallback.
- [ ] Verify bounded workers, queue, handshake/header timeouts, tunnel policy, and buffer sizes.

**Exit:** Deterministic tests cover authentication, parser/framing edge cases, CONNECT, SOCKS5, tunnel byte boundaries, and loopback-only binding.

### Stage 2 — Standard: lifecycle, cancellation, and fail-closed behavior

**Goal:** Make shutdown, startup cancellation, Tor loss, and recovery race-safe.

- [ ] Make startup cancellation terminal: once cancelled/closed, do not start additional blocking status queries.
- [ ] Ensure a silent Tor control connection cannot leave coordinator work holding shared locks indefinitely; service shutdown remains the explicit upper bound for worker lifetime.
- [ ] Track baseline-query event IDs only while reconciliation is active; clear touched-ID sets after reconciliation to prevent session-history memory growth.
- [ ] Verify Tor loss invalidates relay work, rejects new requests, and cannot leave stale tunnels usable.
- [ ] Ensure readiness-check documentation matches behavior; distinguish rejecting new work from closing existing pumps if these are separate paths.
- [ ] Tie site-isolation identity changes to the navigation/document lifecycle. A cancelled, failed, or download navigation must not leave the still-live document using the destination site's Tor identity.
- [ ] Verify activity/process destruction, service disconnect, network change, stop/restart, and recovery preserve Guest-only routing and fail-closed semantics.
- [ ] Verify concurrent startup, stop, reconnect, and retry cannot resurrect stale state or leak worker permits/sockets.

**Exit:** Deterministic tests cover cancellation during startup queries, silent Tor, disconnect, concurrent stop/restart, stale callbacks, and failed/cancelled navigation.

### Stage 3 — Advanced: adversarial security and regression validation

**Goal:** Treat the relay as an untrusted-input boundary and prevent regressions.

- [ ] Add adversarial parser tests for malformed request lines, control characters, obs-fold, duplicate Host, ambiguous Content-Length/Transfer-Encoding, oversized headers, malformed CONNECT authorities, and invalid encodings.
- [ ] Add tunnel tests for partial reads/writes, EOF, reset, half-close, timeouts, excess bytes, and worker/permit cleanup.
- [ ] Prove proxy credentials never appear in upstream request headers, errors, logs, or diagnostics.
- [ ] Test destination policy for loopback, unspecified, private, link-local, multicast, IPv4-mapped IPv6, malformed destinations, and hostname handling without local DNS.
- [ ] Add cross-mode regression tests proving Normal and Private do not inherit Guest Tor service, profile, proxy settings, or state.
- [ ] Review redirect/retry behavior and every Guest network client (including AI/download paths) for same-SOCKS routing and disabled direct fallback.
- [ ] Review privacy-sensitive logging; do not log secrets, credentials, full sensitive URLs, or user content.
- [ ] Reconcile security documentation with implementation and tests; label claims as source-level or device-level.

**Exit:** Focused Guest Tor tests and full JVM unit suite pass; static analysis and security scanning have no unresolved blocking findings.

### Stage 4 — Production-grade: CI, review, merge, and evidence

**Goal:** Make final state reproducible and merge-ready.

- [ ] Synchronize the Guest Tor implementation branch with latest `main`; resolve conflicts without weakening isolation or fail-closed behavior.
- [ ] Run the full Android unit-test suite and all Guest Tor regressions on the final head commit.
- [ ] Run debug and optimized release builds; confirm release APK remains within repository size budget.
- [ ] Run required GitHub Actions: Android build/tests, Kotlin analysis, CodeQL, structure, Rust/web checks where applicable, and branch-protection-required contexts.
- [ ] Run PR-Agent/Qodo and CodeRabbit reviews on final head; resolve or justify every actionable finding. A successful review workflow is not equivalent to a clean review.
- [ ] Run Greptile if repository access is available; report access failures rather than claiming review completion.
- [ ] Run SonarQube if project configuration and `SONAR_TOKEN` exist. If credentials remain unavailable, record the external blocker and retain other required checks; never fabricate a Sonar result.
- [ ] Update security architecture, mission progress, and roadmap status to reflect only verified work.
- [ ] Merge only after required checks are green, review blockers resolved, and PR is mergeable; verify merge commit and resulting `main`.

**Exit:** Final implementation and tests are merged to `main`; required CI/review evidence is attached to the final PR/commit; documentation matches merged code.

## 4. Final automated acceptance matrix

| Area | Required software evidence |
|---|---|
| Guest-only isolation | Tests prove Normal/Private do not inherit Guest Tor state |
| Startup | Tor bootstrap + SOCKS verification required before Guest GeckoView is usable |
| Routing | Guest traffic uses SOCKS; remote DNS remains remote; no direct fallback |
| Authentication | Missing/invalid credentials rejected; valid auth required |
| HTTP relay | Strict parsing, framing, CONNECT, header rewriting, body boundaries |
| SOCKS5 | Auth negotiation, remote DNS, bounded handshake and failure handling |
| Lifecycle | Tor loss, cancellation, stop/restart, process death, recovery |
| Site isolation | Navigation commit/cancel/failure does not mix site identities |
| Resource safety | Bounded workers/queues/buffers/timeouts; no permit/socket leaks |
| Privacy | No credential leakage in upstream headers/logs/diagnostics |
| Quality | Unit tests, Android build, Kotlin analysis, CodeQL, required branch checks |
| Reviews | PR-Agent/Qodo and CodeRabbit findings resolved or justified |
| Documentation | Source-level/device-level claims clearly separated |

## 5. Estimated execution schedule

| Work block | Estimate |
|---|---:|
| Review triage + Basic correctness fixes | 2–4 hours |
| Lifecycle/cancellation/isolation fixes | 2–5 hours |
| Adversarial tests + regression suite | 2–4 hours |
| Branch sync, CI, reviews, docs, merge | 2–7 hours |
| **Total** | **8–20 hours** |

This is engineering effort, not wall-clock time. CI queues, third-party review latency, unavailable credentials, or a newly discovered navigation-isolation design issue can extend calendar time. Navigation/document identity is the largest uncertainty and must be validated against the pinned GeckoView API before selecting an implementation.

## 6. Explicitly out of scope

- Physical Android-device acceptance and packet/DNS/WebRTC leak testing.
- Claims of anonymity or Tor Browser equivalence.
- Android-wide VPN routing or protection for traffic outside Guest GeckoView.
- UI redesign or unrelated browser features.

These remain separate acceptance items. Software completion must never be reported as device-level verification.

## 7. Completion checklist

- [ ] Stages 1–4 exit criteria satisfied.
- [ ] All actionable review findings resolved or documented with evidence-based rationale.
- [ ] Required CI checks green on final PR head.
- [ ] Final PR merged to `main`.
- [ ] Main-branch commit rechecked.
- [ ] Documentation updated with verified status.
- [ ] Physical-device acceptance explicitly pending until actually performed.


## 8. Verified delivery checkpoint — 2026-12-26

**Implementation PR:** [#215](https://github.com/lelouchvibritannia869-art/Nova-Browser/pull/215)  
**Evidence commit:** `c873c5c13befd516181493f377660e6adc48ddc9`  
**Main at synchronization:** `7eb71a0a316005ff95f95cfbf105e133e65a7e62`

### Stage 4 disposition

- [x] **16 — Main synchronization:** the implementation branch was compared with current `main`; it was zero commits behind and already contained the recorded main SHA. No rebase, force-push, or conflict resolution was necessary.
- [x] **17 — JVM suite:** the exact Gradle invocation `./gradlew --no-daemon :app:testDebugUnitTest :core:browser-policy:testDebugUnitTest` passed. The uploaded XML reports contain 506 tests, 0 failures, 0 errors and 0 skipped; 180 tests are in Guest Tor/network-isolation suites.
- [~] **17 — Android build/instrumentation:** ABI-split debug APKs and optimized release APKs built; the 250 MB release APK budget check passed. API 34 instrumentation was still running and API 29 RSA-provider compatibility was pending at this checkpoint. These checks must be rerun/confirmed on the final documentation commit.
- [~] **18 — CI/security:** Kotlin style/static analysis, CodeQL workflow, repository structure, Rust workspace and web tests passed on the implementation head. Linux ARM64 and Windows AAPT2 verification passed; macOS AAPT2 and macOS/iOS platform jobs were queued. Semgrep scanning was unavailable because the connected Semgrep organization does not qualify for scan tools (Teams/Enterprise or active Guardian trial required). SonarQube was skipped because repository project/token configuration was absent; the workflow's required inputs are `SONAR_TOKEN`, `SONAR_PROJECT_KEY`, and `SONAR_ORGANIZATION`.
- [~] **19 — External reviews:** the Qodo PR-Agent action actually ran on the implementation head and completed successfully. CodeRabbit's check on this head was skipped; earlier CodeRabbit review submissions apply to older commits. Greptile repository indexing was visible, but its review request failed because the Greptile app could not access this repository on the SCM. No Greptile review is claimed.
- [~] **19 — Finding disposition:** the current PR has 28 review threads; 27 are resolved. The remaining open thread is outdated and concerns semaphore release on executor rejection. Current source transfers reservation ownership to `startTunnel` immediately after the call and clears the outer reservation flag, preventing the former outer-finally double release. Existing tests cover tunnel cleanup, resets, capacity and bounded-write failure; a dedicated executor-rejection regression remains desirable before treating the finding as fully closed.
- [ ] **20 — Merge and main verification:** PR #215 remains open and GitHub reports it blocked. No implementation PR has been merged as part of this checkpoint. Main has not received the Guest Tor implementation.

### Required acceptance boundaries

Source and JVM evidence cover Guest-only policy, isolated Gecko profile configuration, fail-closed state transitions, loopback listener setup, authenticated proxy admission, HTTP/CONNECT and WebSocket parsing, SOCKS5 username/password negotiation, remote-DNS domain forwarding, bounded worker/tunnel resources, lifecycle cleanup, destination-site identity transactions, credential redaction/revocation, and cross-mode regression tests. The source-level navigation model is destination-site eTLD+1 isolation; it is **not** top-level-site partitioning because the pinned GeckoView proxy callback does not expose a per-request top-level origin.

Physical Android-device acceptance, real-world DNS/WebRTC/IPv6/UDP/QUIC leak observation, background/process-death packet verification, and anonymity validation remain **pending**. Emulator and JVM results do not satisfy those device-level checks. Nova is not claimed to be Tor Browser-equivalent or system-wide Tor protection.

**Delivery decision:** software delivery is not complete. Do not merge until final-head CI, emulator/platform checks, required reviews, and repository merge requirements are satisfied.

## Authoritative final-head update — 2026-12-26

This section supersedes the earlier checkpoint above wherever it reports older commit IDs or pending Android emulator results.

- **Main baseline:** `7eb71a0a316005ff95f95cfbf105e133e65a7e62`.
- **PR #215 head at this checkpoint:** `3ec4d2f36cf3717fdb57a1fe3639ac08472eff1a`, branch `feature/guest-tor-phases-5-6`.
- **Android CI run 51971455713:** passed on this exact head. JVM tests, Kotlin analysis step, ABI-split debug APK, optimized release APK, 250 MB release APK budget, API 34 GeckoView proxy-auth/full instrumentation, and API 29 RSA-provider instrumentation all succeeded. The final JVM report contains 506 tests with 0 failures, 0 errors and 0 skipped; 181 are Guest Tor/network-isolation tests.
- **Other successful checks:** CodeQL run 51971455712, Shared Core CI run 51971455737, Release Readiness run 51971455718, and PR Agent run 51971455756.
- **Platform matrix still pending:** Linux and Windows desktop jobs passed, but the retried macOS desktop/iOS compatibility job remains queued. Linux ARM64 and Windows AAPT2 verification passed; the retried macOS AAPT2 job remains queued.
- **Analysis caveats:** the Kotlin style/static-analysis workflow step is green, but ktlint is configured with `ignoreFailures=true` and Detekt with `FailOnSeverity.Never`; this is report-only, not a zero-findings guarantee. SonarQube was skipped because `SONAR_TOKEN`, `SONAR_PROJECT_KEY`, and `SONAR_ORGANIZATION` are not configured. The connected Semgrep organization is not eligible for scan tools under its current plan. Greptile repository visibility is confirmed, but review creation failed because the selected account has no review credits. CodeRabbit's latest-head check remains skipped; existing review threads still require source-backed triage and resolution.
- **Dependency integrity:** this PR includes Gradle dependency lockfiles, SHA-256 verification metadata and a CycloneDX SBOM. The recorded OSV query found no advisories on `releaseRuntimeClasspath`; build/test tooling advisories are tracked separately. A checksum proves downloaded bytes match a recorded digest, not independent publisher authenticity.
- **Navigation isolation boundary:** the relay keys Tor SOCKS isolation by destination-site eTLD+1, not by top-level document. GeckoView's proxy callback does not provide a per-request top-level-origin token. Requests to the same destination registrable domain therefore share an identity even if initiated by different top-level documents. A cancelled navigation restores the prior active-site state and closes transition sockets for subsequent traffic; it cannot retroactively change the Tor identity of requests already forwarded during the pending interval. Do not describe this as top-level-site partitioning.
- **Merge gate:** PR #215 is still open and unmerged. Main branch protection requires `web`, `structure`, `rust`, `build`, and `macOS desktop and iOS compatibility tests`, requires conversation resolution, and has strict up-to-date checks.

Physical-device packet observation, real DNS/WebRTC/IPv6/UDP/QUIC leak tests, process-death/background-traffic checks, real onion-service reachability and anonymity validation remain separate device acceptance. Android emulator success does not satisfy them. Nova is not Tor Browser-equivalent and does not provide Android-wide VPN protection.

**Current disposition:** Android software build and emulator validation are green on the final recorded head; overall software delivery is not complete until the platform matrix, review/conversation gates and PR merge are completed. Device acceptance remains explicitly separate.
