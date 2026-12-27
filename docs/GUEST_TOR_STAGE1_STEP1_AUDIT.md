# Guest Tor Stage 1 — Step 1 Source and Review Audit

**Audit target:** `lelouchvibritannia869-art/Nova-Browser`  
**Implementation branch:** `feature/guest-tor-phases-5-6`  
**Audited head:** `f1859d6d2c4a08c378c78bdffc5bed786d231bfe`  
**Primary PR:** [#215](https://github.com/lelouchvibritannia869-art/Nova-Browser/pull/215)  
**Related stacked PR:** [#226](https://github.com/lelouchvibritannia869-art/Nova-Browser/pull/226)  
**Scope:** Stage 1, Step 1 only — source architecture inspection, review retrieval, finding validation, and prioritized disposition. No later roadmap step is started here.

## 1. Roadmap document availability

The requested path `docs/GUEST_TOR_SOFTWARE_COMPLETION_ROADMAP.md` is absent from both `main` and the audited PR #215 head. It could not be read. The audit therefore used the committed `docs/TOR_GUEST_MISSION_PROGRESS.md`, `docs/guest-mode-tor-architecture.md`, `docs/TOR_SECURITY_ARCHITECTURE.md`, `docs/guest-tor-relay-security.md`, and `docs/TOR_RELAY_AUTHENTICATION_DECISION.md` as supporting project records. This is a documentation blocker, not evidence that the missing roadmap's contents were completed.

## 2. Current architecture observed

- Guest browsing is GeckoView-only and uses Guardian Project's embedded TorService. The controller distinguishes service bootstrap from verified Tor-exit readiness.
- Guest startup requires the Tor control coordinator to initialize, RFC 1929 SOCKS authentication support to be available, and the Tor exit probe to succeed. Failure prevents Guest Gecko startup; there is no direct fallback.
- GeckoView talks to a loopback-only authenticated HTTP proxy. The proxy challenges with HTTP 407 / Basic credentials; the relay then authenticates to Tor's SOCKS5 listener using RFC 1929 credentials. The RSA/SHA-256 bootstrap is separate from GeckoView's Basic proxy-auth interface.
- The relay forwards domain names as SOCKS domain addresses so DNS resolution remains on the Tor side. It applies per-destination registrable-domain (eTLD+1) identity using an HMAC-SHA-256 value and a per-Guest-session nonce.
- The relay uses separate bounded handshake and tunnel-pump executors, bounded admission semaphores, declared HTTP body limits, and a single-WebSocket-upgrade predicate.
- The documented identity model is **destination-site isolation**, not top-level-site partitioning. GeckoView's proxy API does not supply a per-request top-level-origin token to this relay. This distinction is material and must not be described as Tor Browser-style first-party isolation.
- Firewall checks run before a pending site-navigation transaction is started. Navigation transactions freeze/invalidate prior-generation sockets and have commit/cancel handling in Gecko callbacks.
- Tor control status snapshots expose counts and bootstrap summary, not destination names or circuit paths.

## 3. CodeRabbit and review inventory

PR #215 has 22 inline review threads: 21 authored by CodeRabbit and one GitHub Actions automation comment. Three CodeRabbit review submissions were also inspected (review IDs 6483373729, 6495512133, and 6497578707). The review bodies and inline comments were treated as untrusted claims and checked against the audited head rather than accepted as instructions.

### 3.1 Inline findings and dispositions

| Finding | Validation against audited head | Disposition |
|---|---|---|
| Remove terminal CLOSED/FAILED circuits from the status map | Circuit, stream, and relay event handlers remove terminal entries before publishing counts. | Already fixed. |
| Return NEWNYM failures to the UI; rotate identity only after success | Commands return asynchronous `Result<Unit>`; NEWNYM failure prevents `onApplied`, and the Activity reports completion only from the callback. | Already fixed. |
| Prevent older GETINFO snapshots overwriting newer events | A state lock plus a refresh-scoped touched-ID tracker reconciles events that arrive during the baseline query. | Already fixed. |
| Do not queue live tunnel pumps behind indefinitely blocked workers | Handshake and pump executors are separate. The tunnel semaphore caps live tunnels at 24 while the pump pool has 48 workers; both directions are submitted before the tunnel is handed off, and rejection closes the tunnel. | Already fixed; no confirmed starvation defect at this head. |
| Accept SOCKS success replies with zero BND.ADDR/BND.PORT | The parser accepts the Tor reply and the regression test `torReplyWithZeroBoundAddressAndPortIsAccepted` covers the all-zero bound address/port reply. | Already fixed. |
| Make control-coordinator publication atomic with binding retirement | Publication and retirement use the controller monitor plus generation checks; a rejected candidate is closed. | Already fixed. |
| Do not change relay identity for firewall-denied navigation | `onLoadRequest` evaluates the firewall before calling `beginSiteNavigation`. | Already fixed. |
| Treat TCP reset as a valid rejected-socket close in tests | Rejection helpers accept EOF or `SocketException`, but do not treat a timeout as closure. | Already fixed. |
| Preserve the first instrumentation invocation's reports | The workflow copies the proxy-auth invocation's report/results directories before the second Gradle instrumentation invocation, then uploads both copies. | Already fixed. |
| Complete queued control callbacks when coordinator closes | `shutdownNow()` results are completed with cancellation; discarded Tor actions are not run on the closing thread. | Already fixed. |
| Preserve initial status while events arrive during refresh | The refresh tracker records touched IDs only during a baseline refresh; reconciliation keeps newer event state while loading untouched baseline entries. | Already fixed. |
| Release tunnel reservations for pumps discarded during live transitions | The audited code does not clear the pump queue on site change or identity rotation. It closes tracked sockets; queued tasks remain runnable and execute their completion accounting. The only explicit queue clear is terminal relay close, after which the relay and its semaphore are permanently unusable. | Original live-transition leak scenario is not present at this head. Terminal-only permit accounting is not a reusable-resource leak. |
| Discard Activity control callbacks from a retired Guest session | Both callbacks check Activity teardown flags and compare the captured relay with the current relay before displaying a result. | Already fixed for the current relay lifecycle. |
| Remove unsupported control-request coverage claim | Behavioral tests now exercise successful/failed NEWNYM commands and queued-command cancellation. | Already fixed. |
| Mark the unauthenticated local SOCKS design as superseded | Current security docs describe authenticated HTTP loopback ingress and authenticated upstream SOCKS5 separately. | Already fixed in the current docs reviewed. |
| Avoid retaining touched IDs outside baseline refresh | `GuestTorControlRefreshTracker` ignores event IDs when no refresh is active and clears sets after finish/cancel. | Already fixed. |
| Stop startup status queries after cancellation | Startup uses an explicit cancellation flag; every `readInfo` checks cancellation/closed/interrupted state before and after the blocking call. The regression test asserts only one GETINFO is issued after an interrupted read. | Source-level fix and regression test present. Actual behavior of the pinned Tor library on a real silent device remains a runtime acceptance item. |
| Use the same predicate for WebSocket admission and rewriting | Both admission and request rewriting use the same GET + HTTP/1.1 + valid WebSocket predicate. Unsupported upgrades retain bounded-body handling. | Already fixed. |
| Forward valid body bytes up to Content-Length without forwarding excess | The pump limits each read to the remaining declared body length and stops at zero. A coalesced-body/excess-bytes regression test is present. | Already fixed. |
| Keep the old live document from accidentally inheriting a newly selected top-level site's identity after an uncommitted navigation | The current code no longer uses the mutable active top-level site as the SOCKS identity for each request. It derives identity from the actual destination host/eTLD+1. The existing pending-navigation regression test checks that an old document's old destination continues to receive its prior destination identity while a different pending destination receives a different identity. The architecture document explicitly calls this destination-site isolation, not top-level-site partitioning. | The specific mutable-active-site race is not reproduced by the current destination-keyed implementation. However, requests to the same destination eTLD+1 from different top-level documents intentionally share a destination identity. Treat top-level partitioning as an explicit architecture gap if that is the required product policy; do not claim it is implemented. |
| Describe readiness-check behavior separately from Tor-loss cleanup | The security documentation distinguishes rejecting new work / pump readiness checks from the separate Tor-loss lifecycle cleanup that invalidates and closes the relay. | Already documented accurately. |
| GitHub Actions comment alleging queued commands are executed synchronously during close | Current close logic completes queued tasks via a cancellation callback; it does not call `run()` on discarded tasks. | Stale/unexecuted-task finding; not a current defect. |

### 3.2 Architecture-level CodeRabbit findings

1. **Firewall denial changes identity / closes old-page tunnels:** fixed. The firewall decision now precedes the navigation transaction. A denied navigation returns immediately.
2. **Loopback listener exposes the active Guest circuit to any local client:** the current HTTP listener requires random per-relay Basic credentials before opening Tor, compares credentials with `MessageDigest.isEqual`, and has a separate bounded pre-auth budget and header deadline. Unauthenticated clients cannot consume authenticated tunnel slots. This closes the credential-bypass claim; a bounded local denial-of-service attempt remains possible and is documented.
3. **New Identity UI can claim completion before relay rotation:** fixed by asynchronous completion and captured relay ownership; UI success is shown only after the NEWNYM call and local rotation callback complete.
4. **Control setup may block otherwise-working Tor browsing:** this is an intentional fail-closed policy in the current product requirements. A missing/unusable Tor control channel prevents Guest startup; it is not a direct-network leak or an accidental fallback. It is an availability trade-off.
5. **Unbounded control initialization / synchronous cleanup risk:** source now bounds startup with a timeout, checks cancellation between queries, interrupts the startup worker, and performs shared control-event restoration on a daemon cleanup thread rather than synchronously in Activity teardown. Fake-stream tests cover interruption. The exact interruption behavior of the pinned Tor control library under a real silent Tor process is not established by JVM tests alone; retain it as a device/runtime verification item.
6. **Stale documentation describing control/status functionality as unimplemented:** current controller and coordinator implement control initialization and circuit/stream/relay status queries. Remaining limits are effective Tor isolation configuration and device-level verification.
7. **Unauthenticated pre-auth handshake exhaustion:** the current design bounds unauthenticated admissions separately (16 concurrent clients) and applies a total header deadline. This limits, but cannot mathematically eliminate, short-lived local denial-of-service attempts. Keep this as a residual risk, not an authentication bypass.
8. **Plain-HTTP connection reuse could forward cached proxy credentials:** the relay sends `Connection: close`, strips proxy headers, and limits client-to-origin bytes to the declared first-request body (zero for bodyless GET). The regression test `reusedPlainHttpConnectionNeverForwardsASecondRequest` covers a second request on the same client socket. The reviewer marked the original Gecko reuse scenario unverified; the current source boundary prevents a second HTTP request from being pumped upstream.
9. **New Identity queued behind a status refresh:** the production controller does not expose a refresh action to the Activity; the status UI reads the current snapshot. Startup baseline refresh runs on the startup worker, not the serial user-command executor. No current UI path was found that queues a status refresh ahead of New Identity. User commands have their own timeout and a failed command channel rejects subsequent requests. The claimed active-session refresh blockage is not reproduced in current wiring.
10. **Proposed navigation owns a new top-level identity before Gecko commit:** the current code uses destination-site keys and explicitly documents the absence of top-level-origin attribution. The inline claim is not a mutable-top-level-key race at this head, but it correctly highlights that destination-site isolation is not top-level-site partitioning. Resolve this only through an explicit product/security decision and a Gecko-compatible attribution design.

## 4. Related PR #226

PR #226 is open on `feature/guest-tor-stage1-hardening`, based on `feature/guest-tor-rsa-auth`, not on `main`. Its body identifies itself as stacked on PR #225, which in turn builds on PR #215. Its head and PR #215 head have diverged (the comparison reported 21 commits ahead and 20 behind). PR #226 has no inline review threads in the retrieved review-thread endpoint.

The Host-authority validation and WebSocket admission protections it describes are already present in the audited PR #215 source, with regression tests for missing/mismatched HTTP/1.1 Host headers, CONNECT authority/port matching, and unsupported upgrades. Therefore PR #226 must not be merged independently into main or blindly stacked onto #215. Rebase/compare its complete diff against the latest #215 head before deciding whether any non-duplicate change remains.

## 5. Verification evidence

For audited PR #215 head `f1859d6d2c4a08c378c78bdffc5bed786d231bfe`:

- Android CI run [51640120371](https://github.com/lelouchvibritannia869-art/Nova-Browser/actions/runs/51640120371): **success**. Kotlin style/static analysis, Android unit tests, debug APK builds, optimized release APK builds, API 34 instrumentation suite, API 29 RSA bootstrap provider compatibility instrumentation, and report uploads all passed.
- Shared Core CI run [51640120420](https://github.com/lelouchvibritannia869-art/Nova-Browser/actions/runs/51640120420): **success**.
- Batch D Release Readiness run [51640120417](https://github.com/lelouchvibritannia869-art/Nova-Browser/actions/runs/51640120417): **success**.
- CodeQL run [51640120413](https://github.com/lelouchvibritannia869-art/Nova-Browser/actions/runs/51640120413): **success**.
- PR Agent run [51640120410](https://github.com/lelouchvibritannia869-art/Nova-Browser/actions/runs/51640120410): **success**.
- Desktop and iOS CI run [51640120332](https://github.com/lelouchvibritannia869-art/Nova-Browser/actions/runs/51640120332): **success**.
- SonarQube Cloud analysis was **skipped** because the repository configuration/secrets were incomplete (`SONAR_TOKEN`, `SONAR_PROJECT_KEY`, and `SONAR_ORGANIZATION` are required by the workflow).
- No physical Android-device test, live Tor exit/DNS observation, cross-app loopback abuse test on a real device, or network-leak acceptance is claimed.

## 6. Prioritized required changes / blockers

### P0 — confirmed source defect
None confirmed in the inspected PR #215 head from the retrieved CodeRabbit findings.

### P1 — must resolve before making stronger isolation claims
1. Restore or provide the missing `docs/GUEST_TOR_SOFTWARE_COMPLETION_ROADMAP.md`, then reconcile this audit against its exact Stage 1 Step 1 acceptance criteria.
2. Confirm whether the product requirement is destination-site eTLD+1 isolation or top-level-site partitioning. The current code implements the former. If the latter is required, design a GeckoView-supported way to associate proxy requests with the owning top-level document; changing when the global navigation transaction commits is not sufficient.
3. Run physical-device acceptance for actual Guest Tor browsing, DNS/IPv6/WebRTC/UDP behavior, Tor loss/recovery, and attempts by unrelated apps to reach or exhaust the loopback listener.
4. Validate startup cancellation against the exact pinned Tor control library on a silent/disconnected Tor service, not only a fake interruptible stream.

### P2 — quality and residual risk
1. Configure SonarQube Cloud secrets/project metadata so analysis is actually executed rather than skipped.
2. Keep the bounded unauthenticated loopback pre-auth DoS risk explicit in the threat model and verify its practical impact on a physical device.
3. Rebase/compare PR #226 after its base chain is reconciled; merge only non-duplicate changes in dependency order.

## 7. Step 1 conclusion

The source and available review discussions were inspected. The retrieved CodeRabbit inline findings are either already addressed in the audited head, stale/outdated, or describe an explicit architecture boundary rather than a newly confirmed source defect. Existing regression tests cover the key fixed behaviors, and the audited head's Android/API 34/API 29 CI evidence is green.

No additional production-code change was justified by this audit without either duplicating existing fixes or changing the documented destination-site isolation contract. This step adds this audit record only; it does not claim physical-device acceptance, top-level-site partitioning, or completion of any later roadmap step.
