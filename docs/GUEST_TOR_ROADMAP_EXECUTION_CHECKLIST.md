# Guest Tor roadmap execution checklist and evidence ledger

**Source roadmap:** [Guest Tor Software Completion Roadmap](GUEST_TOR_SOFTWARE_COMPLETION_ROADMAP.md)  
**Roadmap source PR:** [#224](https://github.com/lelouchvibritannia869-art/Nova-Browser/pull/224)  
**Implementation PR:** [#215](https://github.com/lelouchvibritannia869-art/Nova-Browser/pull/215)  
**Repository:** `lelouchvibritannia869-art/Nova-Browser`

This file supplements the roadmap. It does not replace or rewrite it. Checkboxes are evidence-driven: documentation statements alone do not mark implementation complete. The ordered work packages below reconstruct the 20-part sequence from the roadmap's four stages; they are an execution checklist, not a claim that every earlier conversational prompt's exact wording was preserved.

## 0. Branch and source baseline

| Item | Verified value |
|---|---|
| `main` | `1f995d9d0734401a7b18799fd70a2473943bd86e` |
| PR #224 current head | `845e67ab788ac72c47c9e2d9e500a318c0222913` |
| PR #215 current head | `c49c82d77fa9569edca6864f92d02e542e961cd6` |
| PR #215 initial audit commit | `d3660ee4c3e864a8782742647e2cdcc2fe62d92c` |
| PR #224 status | Open, not merged; roadmap exists on its head and is absent from `main`. |
| PR #215 status | Open, not merged; implementation is not present on `main`. |
| Isolation contract | Guest-only GeckoView; Tor-only and fail-closed; relay identity keyed by destination eTLD+1, not top-level first-party context. |
| Device acceptance | Separate milestone; not inferred from JVM or emulator tests. |

## 1. Twenty ordered implementation work packages

### Stage 1 — Basic correctness (work packages 1–6)

1. [x] **Review triage against current source.** Retrieved 22 inline review threads (21 CodeRabbit, one GitHub Actions comment), three CodeRabbit review submissions and the latest PR #215 source. Most comments are resolved/outdated; see the open items below. A fresh Android CI run exposed a separate concurrent-close defect, which was fixed in commit `f7befcc`.
2. [x] **Loopback listener boundary.** Source binds to `127.0.0.1` and OS-selected port 0; it does not bind wildcard/LAN interfaces. Recheck through the final focused test suite.
3. [x] **Mandatory proxy authentication.** Source requires per-relay credentials before opening upstream Tor sockets; missing/invalid credentials are rejected. RSA bootstrap and HTTP Basic proxy authentication are distinct protocol layers.
4. [~] **HTTP/CONNECT parsing and authority validation.** Source validates request syntax, duplicate/framing fields, Host consistency, CONNECT authority/port and normalized destinations. Keep adversarial coverage audit open until the complete parser matrix is mapped to tests.
5. [x] **HTTP body framing and WebSocket admission.** Source caps ordinary request forwarding to declared Content-Length and uses the same validated WebSocket predicate for admission and rewriting. Existing tests cover coalesced excess bytes and unsupported upgrades.
6. [~] **SOCKS5 authentication, remote DNS and resource bounds.** Source offers only RFC 1929 auth, forwards hostnames as SOCKS domain addresses, and bounds handshake/tunnel/pre-auth resources. Full worker/permit exhaustion and partial-failure matrix still needs independent verification.

### Stage 2 — Lifecycle and fail-closed behavior (work packages 7–11)

7. [x] **Terminal startup cancellation.** Startup cancellation/closed/interrupted checks exist before and after each blocking status query; regression test `startupTimeoutDoesNotContinueIssuingStatusQueriesAfterInterruptedRead` exists.
8. [~] **Silent Tor control and shared-lock lifetime.** Fake-stream tests cover silent Tor and shutdown behavior, but the pinned Tor control library's real interruption/monitor behavior on a silent service is not yet demonstrated. Device/runtime verification remains open.
9. [x] **Baseline status reconciliation.** Refresh-scoped touched-ID tracking and reconciliation exist; tests cover retaining only events during an active refresh.
10. [x] **Tor loss and stale tunnel handling.** Controller/activity fail-closed path and relay readiness checks exist; regression tests cover daemon loss rejecting Guest connections and recovery requiring readiness again.
11. [~] **Navigation/document identity lifecycle.** Pending navigation commit/cancel and rollback logic exist. Relay isolation is destination-site eTLD+1 keyed; Gecko proxy callbacks do not provide a per-request top-level origin. Do not claim top-level-site partitioning. Validate callback ordering and download/cancel edge cases on device.

### Stage 3 — Adversarial security and regression (work packages 12–15)

12. [~] **Adversarial HTTP parser matrix.** Existing tests cover several malformed headers, duplicate framing, Host/authority mismatch and invalid upgrades. A traceable coverage matrix is still required for control characters, obs-fold, oversized headers, IDN/IPv4/IPv6 and malformed CONNECT authorities.
13. [~] **Tunnel failure and resource accounting.** EOF/reset, declared-body excess and capacity paths have tests. Partial writes, half-close, timeout races, executor rejection and every permit-release branch need a complete independent matrix.
14. [~] **Credential and diagnostic privacy.** Proxy auth is stripped from forwarded HTTP requests; source avoids logging secrets/destinations. Add/verify explicit tests proving credentials cannot appear in upstream headers, errors or diagnostics.
15. [~] **Destination policy, cross-mode isolation and network clients.** Guest-only routing, Private/Normal non-inheritance, non-public destination blocking and Tor-bound AI/download paths have source/tests. Audit every redirect/retry and every Guest network client before marking complete.

### Stage 4 — Synchronization, CI, review and evidence (work packages 16–20)

16. [ ] **Synchronize implementation with latest main.** PR #215 currently targets the recorded main SHA; it has not been merged or rebased onto a later main. Recheck main immediately before any integration.
17. [ ] **Run full Android unit and Guest Tor regression suites on final head.** The pre-fix CI run executed 413 tests and failed one test during relay teardown. Fix committed as `f7befcc`; rerun is in progress. Do not mark complete until all tests pass on the final head.
18. [ ] **Build debug/release and enforce APK budget on final head.** Earlier head passed these steps; current post-fix head requires fresh evidence.
19. [ ] **Complete CI and security reviews.** CodeQL, Kotlin analysis, shared core, release-readiness and PR Agent checks must be green on final head. CodeRabbit automation was skipped on the recent run; PR #224 also has no submitted review. SonarQube requires external project/token configuration. Qodo/Greptile must be reported as unavailable unless an actual review run is recorded.
20. [ ] **Update evidence and merge only after gates.** Update progress/security docs with verified results, keep device acceptance separate, resolve or justify all actionable review findings, confirm branch protection requirements, merge only after checks/reviews pass, then verify the resulting main commit.

Legend: `[x]` source and/or focused test evidence inspected; `[~]` partial evidence or an explicit verification gap remains; `[ ]` not yet completed.

## 2. Four independent verification prompts

These are run after the 20 implementation work packages, not substituted by the implementation tests.

- [ ] **V1 — Independent architecture audit.** A reviewer who did not implement the changes traces Guest/Private/Normal runtime ownership, proxy configuration, service lifecycle, navigation identity, 1VPN separation, and all direct-fallback paths.
- [ ] **V2 — Network-leak verification.** Independently test DNS, IPv4/IPv6, WebRTC, UDP/QUIC, redirects, background requests, downloads, Tor loss, process recreation and direct-fallback behavior. Physical-device packet observation remains mandatory for device-level claims.
- [ ] **V3 — Dependency and supply-chain audit.** Verify pinned Tor/GeckoView/crypto dependencies, transitive versions, signatures/checksums, license/security advisories, and that the RSA/SHA-256 protocol uses authenticated key proof without treating a hash as encryption.
- [ ] **V4 — Final independent acceptance audit.** Re-run the roadmap acceptance matrix on the final PR head and resulting main commit; verify every required check, review disposition, merge SHA and documentation claim.

## 3. Evidence ledger

### Source and review evidence

- PR #224 is documentation-only and unmerged; its diff now preserves the original roadmap and adds this separate checklist/evidence ledger.
- PR #215 adds the authenticated relay, control coordinator, RSA bootstrap/authentication, Guest Gecko integration, regression tests, CI instrumentation coverage and security/progress docs. These files are on its feature branch, not `main`.
- PR #215 inline thread retrieval returned 22 threads. Twenty are resolved; two remain open but outdated: a CodeRabbit navigation/site-identity architecture thread and a GitHub Actions task-execution thread. The former must remain an explicit architecture decision until destination-site vs top-level-site policy is accepted; the latter's current source disposition must be verified before resolving.
- The latest PR #215 Android CI run before the latest fix (run `51728975001`) executed 413 unit tests and failed one test:
  `GuestTorIsolationRelayTest.concurrentConnectionsToOneDestinationSiteKeepOneIdentity`.
  Its XML stack trace showed `NoSuchElementException` while `GuestTorIsolationRelay.close()` called `sockets.toList()` on a concurrently changing `ConcurrentHashMap` key set.
- Commit `f7befccfa6baa4257ef4cac15ac40b8e8c74fcf0` replaces all five concurrent set snapshots with `ArrayList(sockets)` (which uses the collection's array snapshot) and adds `closeSnapshotsSocketsSafelyDuringConcurrentTunnelTeardown`, a five-round concurrent teardown regression test. Commit `b9df0f8ee4ec7de2f2ad0e10340411e32f743b70` adds loopback, malformed-header and IDN tests. Commits `7e8d866ce0947338969f9d005c38fe580f2af64d` and `c49c82d77fa9569edca6864f92d02e542e961cd6` zero consumed/expired RSA challenge buffers on all return paths.

### CI evidence

| Run | Result |
|---|---|
| PR #215 Android CI run `51728975001` | **Failure** — 412 passed, 1 failed; fixed in subsequent commit. |
| PR #215 CodeQL run `51728975004` | Success on prior head. |
| PR #215 Shared Core run `51728975005` | Success on prior head. |
| PR #215 Release Readiness run `51728975007` | Success on prior head. |
| PR #215 PR Agent run `51728974992` | Success on prior head. |
| PR #224 build / static analysis / CodeQL / PR Agent | Success on PR #224's older documentation-only head; CodeRabbit skipped and no submitted reviews. |
| Latest PR #215 post-fix CI | Run IDs and conclusions must be refreshed before declaring completion. |

SonarQube analysis is skipped until `SONAR_TOKEN`, `SONAR_PROJECT_KEY`, and `SONAR_ORGANIZATION` are configured.

## 4. Unresolved findings and blockers

1. **Build/test gate:** verify commit `f7befcc` passes Android unit tests, emulator instrumentation, debug/release builds and all required checks.
2. **Navigation isolation contract:** destination-site eTLD+1 isolation is implemented; top-level-site partitioning is not. Product/security acceptance must not conflate them.
3. **Silent Tor library behavior:** fake-stream cancellation tests are not proof of the pinned Tor library's behavior under a real silent service.
4. **Adversarial coverage:** finish the parser, tunnel, permit accounting and credential-leak test matrix.
5. **Independent verification:** V1–V4 remain pending.
6. **External review/configuration:** CodeRabbit re-review, SonarQube credentials and Qodo/Greptile availability are not established on the latest head.
7. **Device acceptance:** DNS/IPv6/WebRTC/UDP, packet observation, process death/recovery, actual Tor exit and low-memory behavior remain separate device-level acceptance work.

## 5. Execution rules

- Keep all Guest Tor changes Guest-only; Private and Normal must not inherit Tor state.
- Fail closed whenever Tor readiness, authenticated relay, control initialization required by the selected policy, or the active binding is unavailable.
- Never add a direct-network fallback.
- Never describe Nova as Tor Browser equivalent or system-wide protected.
- Do not merge PR #215 or PR #224 until their required checks and reviews pass.
- Update this ledger with commit SHA, exact test command/run, result, review finding disposition and remaining blockers after each material batch.


## 6. Traceability to every checkbox in the source roadmap

The source roadmap contains **35 implementation/merge checkboxes** (Stage 1: 9; Stage 2: 8; Stage 3: 8; Stage 4: 10). The 20 ordered work packages above group those 35 acceptance items without dropping any. The original prior-chat 20 prompt bodies could not be recovered; this checklist does not claim its reconstructed work-package wording is verbatim. Execution order remains the roadmap's Stage 1 → Stage 2 → Stage 3 → Stage 4 sequence.

### Stage 1 — Basic (9 source-roadmap items)

1. [~] Re-read every open CodeRabbit finding against latest source; fix only valid findings. 22 inline threads were retrieved. 20 are resolved; two are open but outdated. Their current-source dispositions are documented in the audit report. Manual CodeRabbit reviews were requested on the latest PR heads; the app check is still skipped.
2. [~] Loopback-only ephemeral listener. Source binds to 127.0.0.1 and port 0; a new regression test asserts the bound address and assigned port. Awaiting the latest Android CI result.
3. [~] Mandatory authentication. Missing/wrong credentials are rejected before upstream Tor; tests exist. Awaiting final full-suite pass.
4. [~] CONNECT/HTTP parsing, duplicate framing, Host validation, IPv4/IPv6/IDN. Existing tests cover Host, CONNECT, folded headers and framing. New tests cover control characters, oversized headers and IDN A-label forwarding. A complete matrix is still open.
5. [~] Exact Content-Length forwarding including zero-length/trailing bytes. Source and focused regression tests exist; final full-suite pass pending.
6. [~] Consistent WebSocket upgrade admission and rewriting. Shared predicate and focused tests exist; final full-suite pass pending.
7. [~] Safe hop-by-hop/Connection-nominated header stripping and WebSocket semantics. Source and tests exist; explicit credential/header audit remains part of Stage 3.
8. [~] SOCKS5 RFC 1929 auth and remote DNS; no local DNS/direct fallback. Source and fake-SOCKS tests exist; device-level DNS proof remains out of scope.
9. [~] Bounded workers, queue, handshake/header timeouts, tunnel policy and buffers. Source/tests exist. A real concurrent teardown race was found and fixed; latest full suite pending.

### Stage 2 — Standard (8 source-roadmap items)

1. [x] Startup cancellation is terminal and no additional status queries are issued after cancellation; fake-stream regression test exists.
2. [~] Silent Tor control cannot hold UI teardown; cancellation and cleanup are off the Activity thread and fake-stream tests exist. Pinned-library behavior under a truly silent live service remains unverified.
3. [x] Baseline event IDs are scoped to active reconciliation and cleared afterward; regression tests exist.
4. [x] Tor loss invalidates relay work, rejects new requests and closes existing tunnels; source and regression tests exist.
5. [x] Readiness-check versus existing-pump cleanup is distinguished in security documentation.
6. [~] Navigation commit/cancel/failure/download handling exists. The contract is destination-site eTLD+1 isolation, not top-level first-party partitioning; GeckoView does not supply the needed per-request top-level-origin token.
7. [~] Activity/process destruction, service disconnect, network change, stop/restart and recovery have source/state-machine coverage. Physical-device lifecycle and packet observation remain open.
8. [~] Concurrent startup/stop/reconnect/retry uses binding generations and state-machine tests. Final full-suite and device acceptance remain open.

### Stage 3 — Advanced (8 source-roadmap items)

1. [~] Adversarial parser matrix: control characters, obs-fold, duplicate Host, ambiguous framing, oversized headers, malformed CONNECT, invalid encoding and all IP/IDN forms. Many cases are covered; the explicit matrix is not yet complete.
2. [~] Tunnel partial reads/writes, EOF, reset, half-close, timeout, excess bytes and worker/permit cleanup. Existing tests cover a subset; a full branch-by-branch matrix remains.
3. [~] Proxy credentials are stripped from forwarded requests; RSA challenge buffers are now zeroed on consumed/expired paths. Explicit proof across every error/log/diagnostic path remains.
4. [~] Destination policy covers loopback/private/link-local/unspecified/multicast/mapped IPv4 and hostname forwarding in source/tests. Complete malformed-destination matrix remains.
5. [x] Cross-mode tests assert Guest-only Tor route and no Normal/Private inheritance.
6. [~] Redirect/retry and Guest AI/download clients have same-SOCKS/fail-closed source checks; exhaustive live-device coverage remains.
7. [~] Privacy-sensitive logging avoids secrets/credentials and destination details in relay/control paths; a full diagnostics inventory remains.
8. [~] Security docs distinguish source-level from device-level claims. Some older progress text is stale and needs a correction append after the current code/test batch stabilizes.

### Stage 4 — Production-grade (10 source-roadmap items)

1. [x] Branch synchronization verified against current main: compare returned 76 commits ahead, 0 behind for PR #215; PR #224 returned 2 ahead, 0 behind. Recheck if main moves.
2. [ ] Full Android unit + Guest Tor regression suite on final implementation head. Latest head is `c49c82d77fa9569edca6864f92d02e542e961cd6`; Android CI run `51730850849` is in progress.
3. [ ] Debug/release builds and APK budget on final implementation head; pending same run.
4. [ ] Required Actions contexts on final head. On `c49c82d`: Shared Core `51730850837`, Desktop/iOS `51730850809`, Release Readiness `51730850856` are green; Android `51730850849` and CodeQL `51730850871` are running.
5. [~] PR Agent is running on final head (`51730850970`). Qodo is not available in connected tools. CodeRabbit manual review was requested in comment [#8056917507](https://github.com/lelouchvibritannia869-art/Nova-Browser/pull/215#issuecomment-8056917507); app check remains skipped pending bot response.
6. [~] Greptile was attempted but no eligible linked account was available. Do not claim a Greptile review.
7. [~] SonarQube is skipped because `SONAR_TOKEN`, `SONAR_PROJECT_KEY`, and `SONAR_ORGANIZATION` are missing. Semgrep is connected to an organization without an eligible plan/trial for repository scans.
8. [~] This checklist is added to PR #224; the existing mission-progress document contains historical/stale statements and needs a reconciliation append after the current implementation batch passes.
9. [ ] Merge PRs only after required checks/reviews pass. Neither #215 nor #224 is merged.
10. [ ] Verify merge commit and resulting main after approved merges.

## 7. Current commit ledger

| Branch / PR | Commit | Change |
|---|---|---|
| PR #215 | `d3660ee4c3e864a8782742647e2cdcc2fe62d92c` | Stage 1 Step 1 review audit record |
| PR #215 | `f7befccfa6baa4257ef4cac15ac40b8e8c74fcf0` | Safe concurrent socket-set snapshots; teardown regression test |
| PR #215 | `b9df0f8ee4ec7de2f2ad0e10340411e32f743b70` | Loopback/parser/IDN regression coverage |
| PR #215 | `7e8d866ce0947338969f9d005c38fe580f2af64d` | RSA challenge buffer zeroization tests and initial fix |
| PR #215 | `c49c82d77fa9569edca6864f92d02e542e961cd6` | Guaranteed RSA challenge cleanup on all exits |
| PR #224 | `92ebd5e2c566dbfa40d177b81e49ca7dc74ca204` | Evidence-driven roadmap checklist |

### Four independent verification prompts (recovered from prior conversation)

- [ ] **V1 — Architecture audit:** independently trace Guest/Private/Normal runtime ownership, proxy configuration, service lifecycle, navigation identity, 1VPN separation and direct-fallback paths.
- [ ] **V2 — Network-leak verification:** independently test DNS, IPv4, IPv6, WebRTC and direct-fallback behavior; physical-device packet observation is required for device-level claims.
- [ ] **V3 — Dependency/supply-chain audit:** independently verify dependency versions, transitive dependencies, cryptographic protocol choices and known advisories.
- [ ] **V4 — Final independent acceptance audit:** independently re-run the roadmap acceptance matrix on the final PR head and resulting main commit.

V1–V4 have not yet been declared complete. The available external reviewer limitations above must be disclosed in the final record.


## 8. Independent verification execution results

### V1 — Architecture audit

**Source-level result: no direct cross-mode Tor inheritance or direct-fallback path was found in the inspected current branch.**

- `IsolatedGeckoActivity` constructs and starts `GuestTorServiceController` only when `mode == GUEST`; Private mode starts Gecko without Tor.
- `IsolatedGeckoRuntimeOwner` creates a unique profile for each isolated runtime and writes `GeckoTorRuntimeConfig` only for Guest. Guest and Private context IDs are distinct.
- Guest Gecko HTTP/SSL proxy endpoints point to the loopback authenticated relay. Proxy bypass list is empty and `network.proxy.failover_direct=false`.
- The relay connects upstream to Tor SOCKS with RFC 1929 auth and sends domain names as SOCKS domain destinations for remote DNS. It binds to loopback and an ephemeral port.
- Tor READY requires bootstrap, a valid SOCKS port, SOCKS username/password capability, control initialization, and a verified Tor exit; `STATUS_ON` alone is insufficient.
- Tor-loss handling closes the relay before suspending Gecko, cancels Guest network operations, and requires verified recovery.
- 1VPN uses a separate browser SOCKS configuration and is not Android-wide VPNService.
- **Architecture limitation:** SOCKS identity is destination-site eTLD+1 keyed, not top-level first-party partitioned. Do not claim Tor Browser-equivalent circuit isolation.

PR-Agent's latest full review on PR #215 head `c49c82d` reports no security concerns and no major issues; it also recorded the partial-pump semaphore finding as resolved. CodeRabbit's latest manual review request has not received a response and its app check remains skipped. Therefore V1 is source-level/PR-Agent reviewed, not fully independently signed off.

### V2 — Network-leak verification

- API 34 instrumentation test `GuestTorGeckoProxyAuthInstrumentedTest.geckoViewAuthenticatesProxyAndDoesNotFallBackDirectly` uses a loopback proxy challenge and a direct-origin canary. It asserts that GeckoView requests proxy credentials only after a 407 challenge and does not fall back to the direct canary after proxy failure.
- JVM tests cover SOCKS remote-domain forwarding, onion destination forwarding, fail-closed Tor loss/recovery, IPv6 address handling, and Guest-only preferences (including WebRTC/HTTP3 restrictions).
- **Not verified:** packet-level DNS, IPv4/IPv6, WebRTC, UDP/QUIC, background requests, Tor exit IP and real circuit behavior on a physical device. V2 remains partial.

### V3 — Dependency and supply-chain audit

- GitHub Dependabot query returned **zero open alerts** for the repository.
- GitHub Dependency Graph generated an SPDX SBOM, but it describes `main`, contains only 19 package records (mostly pinned GitHub Actions plus a Cargo URL package), and explicitly warns that exact versions could not be resolved for some packages. It does **not** provide a complete Gradle/Maven inventory for the PR #215 branch.
- `gradle/libs.versions.toml` pins the direct Android/Gecko/Tor/OkHttp/Guava/JUnit versions; Gradle wrapper distribution has a SHA-256 checksum; workflow actions are SHA-pinned.
- No Gradle dependency lockfiles or Gradle verification metadata were found under `gradle/` or repository root. Transitive dependency resolution is therefore not fully locked.
- Semgrep repository scans are unavailable to the connected organization because its plan does not include the required scan feature. V3 remains partial pending a complete feature-branch SBOM/lockfile and advisory scan.

### V4 — Final independent acceptance audit

**Pending.** It cannot pass until the final implementation head has green Android unit/instrumentation/build checks, required CodeQL/structure/Rust/web contexts, review dispositions and approvals, approved merges, and a recheck of the resulting `main` commit. It is not complete merely because this checklist exists.

## 9. Latest CI and review snapshot

For PR #215 head `c49c82d77fa9569edca6864f92d02e542e961cd6`:
- Android CI run `51730850849`: unit tests and ABI-split debug APK build passed; optimized release build is still in progress at last check.
- CodeQL run `51730850871`: success.
- Shared Core run `51730850837`: success.
- Desktop/iOS run `51730850809`: success.
- Release Readiness run `51730850856`: success.
- PR Agent run `51730850970`: success; current review says no security concerns/no major issues and records the semaphore issue as resolved.
- CodeRabbit check: skipped; manual requests were posted at [comment 8057088823](https://github.com/lelouchvibritannia869-art/Nova-Browser/pull/215#issuecomment-8057088823) and have not received a bot response.

For PR #224 head `845e67ab788ac72c47c9e2d9e500a318c0222913`:
- Shared Core `51731177983`, Desktop/iOS `51731178123`, Release Readiness `51731177961`, PR Agent `51731178072`, and CodeQL `51731177987` are successful.
- Android CI `51731177962` is still in progress.
- PR Agent says no relevant tests (documentation-only PR), no security concerns and no major issues.
- CodeRabbit check is skipped; manual request [comment 8057088779](https://github.com/lelouchvibritannia869-art/Nova-Browser/pull/224#issuecomment-8057088779) has no bot response.
- Neither PR is merged. The review-thread resolution API rejected the current token's permissions; the two stale/outdated PR #215 threads have a source-backed disposition comment but remain open/outdated.


## 10. CI refresh after the latest implementation tests

At the latest report inspection for PR #215 head `c49c82d77fa9569edca6864f92d02e542e961cd6`:

- Android unit-test reports: **425 tests, 85 suites, 0 failures, 0 errors, 0 skipped**.
- Guest Tor-related suites: **100 tests, 0 failures/errors**.
- `GuestTorIsolationRelayTest`: 37 tests, 0 failures/errors.
- `GuestTorRsaAuthenticationTest`: 9 tests, 0 failures/errors.
- Kotlin style/static-analysis workflow step completed successfully, but the configured Gradle task is report-only (`ignoreFailures=true` and Detekt `failOnSeverity=Never`); this is not proof of a zero-warning lint baseline.
- ABI-split debug APK build: passed.
- Optimized release APK build: still running at the last status poll; APK-size budget and API 34/API 29 instrumentation have not yet completed.

PR #215 checks on `c49c82d`: CodeQL, Shared Core CI, Desktop/iOS CI, Release Readiness and PR Agent are successful; Android CI remains in progress. PR #224 checks on `5ea2889`: Shared Core, Desktop/iOS, Release Readiness and PR Agent are successful; Android CI and CodeQL remain in progress.

CodeRabbit has not produced a new review on either current head. Its existing bot comments report that the included OSS review limit was reached; manual review requests remain unanswered. The two outdated PR #215 review threads have a source-backed disposition comment, but the connected GitHub review API denied thread-resolution permission. No PR is merged.


## 5. Authoritative checkpoint — 2026-12-26

This section supersedes the historical branch/SHA snapshot in section 0 and the earlier Stage 4 checkboxes above.

| Item | Current evidence |
|---|---|
| Main SHA at synchronization | `7eb71a0a316005ff95f95cfbf105e133e65a7e62` |
| Implementation PR/head | [#215](https://github.com/lelouchvibritannia869-art/Nova-Browser/pull/215), `c873c5c13befd516181493f377660e6adc48ddc9` |
| Main comparison | 0 commits behind; implementation branch already contained latest recorded main |
| JVM suite | 506 passed; 0 failures/errors/skips; 180 Guest Tor/network-isolation tests |
| Debug/release | ABI-split debug and optimized release builds passed |
| APK budget | 250 MB budget enforcement passed |
| API 34 / API 29 | API 34 instrumentation in progress; API 29 RSA provider test pending at checkpoint |
| Kotlin / CodeQL / structure / Rust / web | Passed |
| AAPT2 / desktop | Linux ARM64 and Windows passed; macOS AAPT2 and macOS/iOS queued |
| SonarQube | Skipped: missing `SONAR_TOKEN`, `SONAR_PROJECT_KEY`, `SONAR_ORGANIZATION` |
| Semgrep | Scan tools unavailable for connected org plan; no Semgrep scan claimed |
| Qodo PR-Agent | Action executed successfully on this head |
| CodeRabbit | Current-head check skipped; earlier reviews are on older commits |
| Greptile | Request failed: Greptile app lacks SCM access to this repository |
| Merge | PR #215 blocked and open; no Guest Tor implementation merge |
| Device acceptance | Pending: physical device, DNS/WebRTC/IPv6/UDP/QUIC observation and anonymity validation |

### Work-package state at this checkpoint

- [x] 16 — branch synchronized with latest recorded main.
- [x] 17 — full JVM/Guest Tor suite, debug/release builds and APK budget passed.
- [~] 17 — API 34 and API 29 emulator checks not both complete on the evidence commit.
- [~] 18 — Kotlin, CodeQL, structure, Rust and web checks passed; Semgrep and Sonar external scans unavailable/skipped; platform matrix partly queued.
- [~] 19 — PR-Agent ran; CodeRabbit skipped on current head; Greptile could not access SCM; one open review thread is outdated and its source-level issue appears fixed, but a dedicated executor-rejection test is still desirable.
- [ ] 20 — docs are being synchronized here; merge/main verification cannot be completed while PR #215 is blocked.

No PR merge or 100% software-completion claim is authorized by this evidence.

## 11. Authoritative reconciliation — 2026-12-26

This section supersedes earlier snapshot tables and statements in this ledger when they refer to an older `main`, PR head, CI run, dependency inventory or review status.

| Item | Current evidence |
|---|---|
| Main baseline | `7eb71a0a316005ff95f95cfbf105e133e65a7e62` |
| PR #215 head at this checkpoint | `3ec4d2f36cf3717fdb57a1fe3639ac08472eff1a` |
| Android CI | Run `51971455713` succeeded on the recorded head. |
| JVM tests | 506 tests; 0 failures, 0 errors, 0 skipped; 181 Guest Tor/network-isolation tests. |
| Android builds | ABI-split debug and optimized release builds passed; the 250 MB release APK budget passed. |
| Android instrumentation | API 34 GeckoView proxy-auth/full instrumentation passed; API 29 RSA-provider instrumentation passed. |
| Other CI | CodeQL `51971455712`, Shared Core `51971455737`, Release Readiness `51971455718`, and PR Agent `51971455756` succeeded. |
| Desktop/iOS | Linux and Windows jobs passed; macOS desktop/iOS job was retried and remains queued. |
| AAPT2 | Linux ARM64 and Windows passed; macOS verification was retried and remains queued. |
| SonarQube | Skipped: required repository secret/variables are absent. |
| Semgrep | Repository scanning unavailable to the connected organization under its current plan. |
| Greptile | Current repository is visible to the Primary account, but review creation failed because that account has no review credits. |
| CodeRabbit | Latest-head check remains skipped; current review conversations must be triaged and resolved only when source evidence supports closure. |
| Merge | PR #215 remains open and unmerged. Main requires `web`, `structure`, `rust`, `build`, and `macOS desktop and iOS compatibility tests`; conversation resolution is required. |

### Corrections to earlier dependency and navigation notes

- The consolidated PR contains Gradle dependency lockfiles, SHA-256 verification metadata and a CycloneDX SBOM. Older statements in this ledger saying those files were absent describe an earlier branch snapshot and are superseded.
- The recorded OSV query found no advisories on `releaseRuntimeClasspath`; tooling dependencies are assessed separately. SHA-256 verification metadata confirms byte equality to recorded digests, not independent publisher authenticity.
- The navigation model is destination-site eTLD+1 isolation, not top-level-site partitioning. Requests to the same destination registrable domain share the same SOCKS identity regardless of the top-level document that initiated them. A cancelled navigation restores prior active-site state and closes transition sockets for subsequent traffic, but cannot retroactively change requests already forwarded during the pending interval. GeckoView does not expose a per-request top-level-origin token through the proxy callback.

### Remaining software gates

1. Wait for the retried macOS desktop/iOS compatibility job and macOS AAPT2 verification to finish successfully.
2. Resolve only review threads whose findings are demonstrably fixed or obsolete; keep the navigation/isolation limitation visible and obtain an explicit reviewer disposition. Do not mark all 28 threads resolved without triage.
3. Obtain any fresh independent review available, and re-run final-head checks if source changes are made.
4. Satisfy required branch-protection contexts and conversation resolution, merge PR #215, then verify the resulting `main` commit and its checks.

### Device acceptance remains separate

Physical-device packet capture and controlled tests for DNS, IPv4/IPv6, WebRTC, UDP/QUIC, background requests, process death/recovery, storage isolation, real onion-service reachability and actual Tor exit behavior remain unverified. Emulator and JVM evidence are not a substitute. No anonymity guarantee or Tor Browser equivalence is claimed.
