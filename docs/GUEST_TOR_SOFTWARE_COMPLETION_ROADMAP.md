# Guest Tor Software Completion Roadmap

**Scope:** Complete Nova's Guest-only Tor networking and authenticated local relay at the software/CI level.  
**Status at publication:** In progress. The relay implementation and substantial tests exist on the Guest Tor feature branch; review findings, latest-main synchronization, and final acceptance gates remain.  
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
