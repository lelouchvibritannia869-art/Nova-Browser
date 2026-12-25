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
| PR #224 head | `bbbc461679cf2c82c59a490024e47eb9cf3b6cb4` |
| PR #215 head before shutdown-race fix | `d3660ee4c3e864a8782742647e2cdcc2fe62d92c` |
| PR #215 latest implementation commit | `f7befccfa6baa4257ef4cac15ac40b8e8c74fcf0` |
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

- PR #224 contains only the added roadmap file in its current diff; it is documentation-only and unmerged.
- PR #215 adds the authenticated relay, control coordinator, RSA bootstrap/authentication, Guest Gecko integration, regression tests, CI instrumentation coverage and security/progress docs. These files are on its feature branch, not `main`.
- PR #215 inline thread retrieval returned 22 threads. Twenty are resolved; two remain open but outdated: a CodeRabbit navigation/site-identity architecture thread and a GitHub Actions task-execution thread. The former must remain an explicit architecture decision until destination-site vs top-level-site policy is accepted; the latter's current source disposition must be verified before resolving.
- The latest PR #215 Android CI run before the latest fix (run `51728975001`) executed 413 unit tests and failed one test:
  `GuestTorIsolationRelayTest.concurrentConnectionsToOneDestinationSiteKeepOneIdentity`.
  Its XML stack trace showed `NoSuchElementException` while `GuestTorIsolationRelay.close()` called `sockets.toList()` on a concurrently changing `ConcurrentHashMap` key set.
- Commit `f7befccfa6baa4257ef4cac15ac40b8e8c74fcf0` replaces all five concurrent set snapshots with `ArrayList(sockets)` (which uses the collection's array snapshot) and adds `closeSnapshotsSocketsSafelyDuringConcurrentTunnelTeardown`, a five-round concurrent teardown regression test.

### CI evidence

| Run | Result |
|---|---|
| PR #215 Android CI run `51728975001` | **Failure** — 412 passed, 1 failed; fixed in subsequent commit, rerun pending. |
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
