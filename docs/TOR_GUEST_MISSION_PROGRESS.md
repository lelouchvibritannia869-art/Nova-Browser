# Nova Guest Mode — Tor Mission Progress Tracker

Mission: Bring Nova Guest Mode as close as technically and architecturally
possible to Tor Browser's security, privacy, anonymity, network-routing
integrity, and leak-prevention standards.

Scope: Guest Mode only, Guest-only GeckoView runtime, Guest Tor routing,
Guest session lifecycle, Guest network requests, Guest storage/privacy,
Tor bootstrap/connection/recovery/failure handling. Normal and Private modes
out of scope unless a shared component creates a demonstrable Guest security
problem.

Status: PUBLISHED AND MERGED (publishing phase complete); device-level
verification phase outstanding.

Merged to GitHub main via PR #118
(https://github.com/lelouchvibritannia869-art/Nova-Browser/pull/118),
merge commit a0469d21ae0fde064c28077f0a75cec0a76086c4, merged
2026-12-09T07:55:39Z.

Branch note: the work was developed on local `tor-guest-security`, but the
repository rule "Require pull requests for branches" blocks direct pushes to
non-excluded branches (only rebuild/android-foundation, feature/*, fix/* are
excluded), and squash merges into tor-guest-security dropped the test-file
closing brace. The complete, fix-included, CI-verified work was therefore
submitted via `fix/tor-guest-security-junit4` → main (PR #118). PR #114
(tor-guest-security → main) was closed as superseded. `tor-guest-security`
exists locally and on origin but was not used as the final PR head.

All relevant CI passed on PR #118: Android build (8m50s, incl. unit tests),
Analyze Java and Kotlin, CodeQL, Qt desktop linux/windows, rust, structure,
web, Validate Phase 1–12 acceptance record. macOS desktop and iOS
compatibility tests pending (unrelated to Android Guest Tor changes; not a
required status check under branch protection).

Local main is at d980bda; origin/main is at a0469d2 (ahead by the merge).

Environment constraints (blockers):
- Kilo CLI v7.8.40 installed but requires `kilo auth login` (paid model auth
  required); AI-powered repair rounds cannot run until authenticated.
- Java, Gradle, Android SDK (adb/sdkmanager), NDK, CMake NOT installed.
  ANDROID_HOME/ANDROID_SDK_ROOT unset. Gradle builds, JVM unit tests, and
  Android instrumentation tests cannot be executed locally.
- No physical Android device available; device-level verification and
  network-leak verification cannot be performed.
- UI freeze in effect: no visual/UI changes.

## Completed work

1. Installed autonomous bug-fixing loop:
   - `scripts/nova-bugfix-loop.sh` (executable), bounded to 3 rounds (hard
     limit 10), --audit-only/--fix/--max-rounds/--report/--help.
   - `scripts/nova-bugfix-prompt.md` — Kilo instructions per repair round.
   - `docs/BUGFIX_LOOP.md` — installation/operation/troubleshooting.
   - Controlled run completed; reports generated in `.nova-bugfix-run/`.
   - `.kilo/` preserved; no commits/pushes/merges.

2. Guest Tor fail-closed handler (`handleTorLoss()`) implemented in
   `app/src/main/java/com/nova/browser/IsolatedGeckoActivity.kt`:
   - `torReceiver` handles `STATUS_OFF` → `handleTorLoss()`.
   - `onServiceDisconnected()` → `handleTorLoss()`.
   - `handleTorLoss()` suspends Guest navigation/network, deactivates Gecko
     session, cancels in-flight downloads/AI, closes Guest runtime, never
     allows direct fallback, and offers a recovery retry. Thread-safe
     (`torStateLock`, `torLossHandled`).
   - `navigate()` blocks when `guestTorSuspended`.
   - `isAgentSessionAvailable()` blocks when `torLost`.
   - RECOVERY FIX: `startTor()` now resets `torLost`/`torLossHandled`/
     `guestNavigationSuspended` and re-enables `web`/`address` controls ONLY
     after a verified, successful Tor recovery (verified SOCKS exit +
     IsTor=true). Flags are not reset at the start of startTor. A previous
     failure cannot prevent a later failure from being handled
     (`torLossHandled` is cleared on genuine recovery). Executors are not
     permanently shut down during loss; they are recreated if shut down.
   - Recovery within the same activity instance: fail() retry → stopTor();
     startTor() → verified bootstrap → reset → startGecko().

3. AI/download cancellation FIX: `cancelInFlightGuestNetworkOperations()` now
   cancels the active AI planning token (`activeAgentPlanningCancellation`),
   cancels the active runtime task via `runtime.cancelTask(activeAgentTaskId)`,
   bumps `agentTaskGeneration` to invalidate stale callbacks, dismisses the
   progress dialog, and abandons pending downloads/exports. Executors are not
   permanently shut down (recovery reuses/recreates them).

4. Destination policy FIX: `BrowserNetworkRoutingPolicy.blocksLoopbackDestination`
   now blocks `0.0.0.0` and `::` (unspecified) and malformed URLs; added
   comprehensive `blocksNonPublicDestination()` blocking loopback, unspecified,
   private (RFC 1918/4193/6598), link-local, site-local, multicast, and
   IPv4-mapped IPv6 for non-direct routes. Navigation and `isNavigationAllowed`
   call sites now use `blocksNonPublicDestination()`.

5. Regression tests added/expanded:
   - `app/src/test/java/com/nova/browser/engine/TorFailClosedTest.kt` — JVM
     tests: Guest route exclusively TOR, GeckoTor RuntimeConfig fail-closed,
     isTorCheckResponse strict boolean true, SOCKS handshake, comprehensive
     destination policy (private/link-local/unspecified/IPv4-mapped IPv6/
     localhost/malformed), 0.0.0.0 blocked.
   - `app/src/test/java/com/nova/browser/engine/BrowserNetworkLoopbackPolicyTest.kt`
     — 0.0.0.0, ::, and malformed URLs blocked for loopback policy.

6. Documentation updated:
   - `docs/TOR_SECURITY_ARCHITECTURE.md` — source-level vs device-level
     verification distinction, Tor-loss handler behavior, failover_direct /
     no_proxies_on guarantees, corrected 0.0.0.0 claim.
   - `docs/BROWSER_PRIVACY_HARDENING.md` — marks source-level vs device-level.
   - `docs/TOR_BROWSER_PARITY_AUDIT.md` — gap analysis.
   - `docs/PRIVACY_TEST_RESULTS.md` / `docs/PRIVACY_THREAT_MODEL.md` — source
     level vs device level distinction.
   - `docs/ROADMAP.md` — Guest Tor mission section.
   - `docs/BROWSER_PRIVACY_HARDENING.md` — classification marks source-level
     vs device-level; no Tor Browser equivalence claims.
   - `docs/BUGFIX_LOOP.md` — loop documentation.

## Current work

Creating the full Nova vs Tor Browser gap analysis
(`docs/TOR_BROWSER_PARITY_AUDIT.md`) and expanding the automated security test
suite.

## Remaining gaps (high level)

- Full gap analysis document not yet written.
- Automated test suite needs expansion (bootstrap failure, SOCKS failure,
  STATUS_OFF, network switching, downloads, WebSockets, background requests,
  storage cleanup, concurrent nav + Tor loss, security indicator states).
- Device-level verification not possible (no SDK/device).
- Build verification not possible (no Java/Gradle/SDK).
- `OneVpnProxyProvider.USERNAME`/`PASSWORD` hardcoded in source (1VPN scope,
  credential exposure — documented as out-of-scope finding).

## Blockers

- Kilo authentication required for AI repair rounds (`kilo auth login`).
- Java / Gradle / Android SDK / NDK / CMake missing → no compilation, JVM
  tests, or APK builds locally.
- No physical Android device → no device-level or network-leak verification.

## Next actions

1. Write `docs/TOR_BROWSER_PARITY_AUDIT.md` with classification table and
   severity-prioritized gaps.
2. Expand `app/src/test/java/com/nova/browser/engine/` security test suite.
3. Review `handleTorLoss()` for race conditions (nav vs broadcast vs service
   callback vs recovery).
4. Update `docs/TOR_SECURITY_ARCHITECTURE.md`, `docs/BROWSER_PRIVACY_HARDENING.md`,
   `docs/PRIVACY_TEST_RESULTS.md`, `docs/PRIVACY_THREAT_MODEL.md`, `docs/ROADMAP.md`.
5. Record verification evidence; list outstanding physical-device acceptance
   tests explicitly.

## Verification evidence

- Source inspection complete: IsolatedGeckoActivity.kt, TorProxyAvailability.kt,
  GeckoTorRuntimeConfig.kt, BrowserNetworkRoute.kt, BrowserTabManager.kt,
  GeckoBrowserEngine.kt, OneVpnProxyProvider.kt, MainActivity.kt (guest/Tor
  routing sections).
- Existing unit tests: TorProxyAvailabilityTest, GeckoTorRuntimeConfigTest,
  BrowserNetworkRoutingPolicyTest, TorSocksRemoteDnsTest.
- No build/test execution possible in current environment.


## Phase 7–8 implementation update

- Phase 7: added `GuestTorSecurityRegressionTest.kt` for onion SOCKS forwarding, Tor daemon readiness loss/recovery, Guest-only routing, and leak-sensitive Gecko preferences. Existing relay/runtime/config tests cover per-site isolation, identity rotation, remote DNS forwarding, IPv6 address forwarding, UDP/BIND rejection and fail-closed transitions.
- Phase 8: consolidated changes remain on PR #215 against `main`; CI and automated review are required before merge.
- Evidence matrix: `docs/TOR_PHASE_7_8_ACCEPTANCE.md`.
- Still unverified: real Tor exit-IP/DNS observation, physical-device IPv6/WebRTC/UDP/background leak checks, abnormal process termination, storage isolation and real onion-service reachability. JVM/fake-SOCKS tests are not an anonymity audit.


## Guest Tor delivery checkpoint — 2026-12-26

Implementation PR #215 is at `c873c5c13befd516181493f377660e6adc48ddc9`; synchronized with main SHA `7eb71a0a316005ff95f95cfbf105e133e65a7e62` (zero commits behind at comparison).

Verified:
- JVM suite: 506 tests, zero failures/errors/skips; 180 Guest Tor/network-isolation tests.
- Kotlin style/static analysis, CodeQL workflow, repository structure, Rust workspace and web tests passed.
- ABI-split debug and optimized release APKs built; 250 MB APK budget check passed.
- Qodo PR-Agent workflow executed successfully on the implementation head.

Pending/blocked:
- API 34 instrumentation and API 29 RSA-provider compatibility were not both complete at checkpoint; macOS AAPT2 and macOS/iOS jobs remained queued.
- SonarQube skipped because `SONAR_TOKEN`, `SONAR_PROJECT_KEY` and `SONAR_ORGANIZATION` are not configured.
- Semgrep scan APIs are unavailable to the connected organization plan.
- CodeRabbit current-head check was skipped; Greptile review request failed because its app cannot access the repository through the SCM.
- PR #215 remains blocked and unmerged; no Guest Tor code is yet on main.
- Physical-device routing/isolation acceptance, real-world DNS/WebRTC/IPv6/UDP/QUIC leak observation, background/process-death network capture and anonymity validation remain pending.

The source-level identity model is destination-site eTLD+1, not top-level-site partitioning. Do not describe this as Tor Browser equivalence or system-wide Tor protection.
