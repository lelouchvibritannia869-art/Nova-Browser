# Nova Guest Mode — Tor Mission Progress Tracker

Mission: Bring Nova Guest Mode as close as technically and architecturally
possible to Tor Browser's security, privacy, anonymity, network-routing
integrity, and leak-prevention standards.

Scope: Guest Mode only, Guest-only GeckoView runtime, Guest Tor routing,
Guest session lifecycle, Guest network requests, Guest storage/privacy,
Tor bootstrap/connection/recovery/failure handling. Normal and Private modes
out of scope unless a shared component creates a demonstrable Guest security
problem.

Status: IN_PROGRESS — source-level investigation and initial hardening.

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
     allows direct fallback. Thread-safe (`torStateLock`, `torLossHandled`).
   - `navigate()` blocks when `guestTorSuspended`.
   - `isAgentSessionAvailable()` blocks when `torLost`.
   - Recovery = activity restart → fresh `startTor()` bootstrap + IsTor
     verification (new activity instance resets `torLost`).

3. Regression tests added:
   - `app/src/test/java/com/nova/browser/engine/TorFailClosedTest.kt` — JVM
     tests: Guest route exclusively TOR (no direct/VPN fallback), GeckoTor
     RuntimeConfig fail-closed (failover_direct: false, no_proxies_on: ""),
     isTorCheckResponse requires explicit IsTor=true, SOCKS handshake on closed
     port returns false.

4. Documentation updated:
   - `docs/TOR_SECURITY_ARCHITECTURE.md` — source-level vs device-level
     verification distinction, Tor-loss handler behavior, failover_direct /
     no_proxies_on guarantees.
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
