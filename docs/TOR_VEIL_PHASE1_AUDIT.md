# Guest Tor routing — Phase 1 source audit

**Repository:** `lelouchvibritannia869-art/Nova-Browser`  
**Audit base:** `main` at the Phase 1/2 implementation start  
**Status:** Source audit completed; physical-device validation remains pending.  
**Reference:** [Veil](https://github.com/nishant-Tiwari24/veil)

This audit records what Nova already implements before adopting Veil-inspired changes. It is intentionally limited to the existing Android/GeckoView Guest Tor path. It does not claim Tor Browser equivalence or a completed anonymity audit.

## Existing implementation

| Area | Existing Nova component | Audit finding |
|---|---|---|
| Tor runtime | `GuestTorServiceController` + bundled Guardian Project `TorService` | Nova already binds and stops its embedded Tor service. |
| Bootstrap status | TorService status broadcast | `STATUS_ON` is the service bootstrap signal; it is not, by itself, proof that traffic exits through Tor. |
| Exit verification | `TorProxyAvailability.verifiesTorExit(port)` | Nova already probes the Tor Project check endpoint through the selected SOCKS port and requires a JSON boolean `IsTor: true`. |
| Gecko routing | `GeckoTorRuntimeConfig` | Guest GeckoView uses loopback SOCKS5, remote DNS, no direct failover and no proxy bypass list. |
| Guest profile | `IsolatedGeckoRuntimeOwner` | Guest receives an isolated Gecko runtime/profile; Normal and Private storage are not intentionally shared. |
| Loss handling | `GuestTorIsolationState`, `GuestTorLifecycleCoordinator`, `IsolatedGeckoActivity.handleTorLoss()` | Loss suspends Guest activity and requires a fresh verified Tor connection before restoration. |
| Retry/recovery | Activity retry → stop service → start service → verify exit | Recovery is explicit/user-triggered, not an automatic unbounded restart loop. |
| Network policy | `BrowserNetworkRoutingPolicy` | Existing destination policy blocks non-public destinations for protected routes. |
| Regression coverage | Tor routing, config, loss and recovery JVM tests | Source-level tests exist; they do not establish device-level leak resistance. |

## Gaps identified for the Veil-inspired roadmap

1. **Lifecycle state was implicit.** The controller had a `started` flag and a process-wide `torReady` boolean. The latter was set directly from `STATUS_ON`, even though the code separately performed an exit probe. That naming/ownership blurred “service bootstrapped” and “route verified.”
2. **Verification was not represented as a distinct state.** The existing controller waited for bootstrap and then probed the SOCKS route, but the state boundary did not explicitly represent STARTING, BOOTSTRAPPING, VERIFYING, READY, STOPPING and FAILED.
3. **Stale asynchronous results needed a single state gate.** Binding generations already guarded callbacks; a lifecycle state transition is also needed so an exit probe completing after a loss/stop cannot promote a failed or stopping runtime to READY.
4. **Tor Control Protocol is not integrated.** No evidence was found in the audited Guest runtime path for an authenticated Tor control-port client, circuit/stream event subscription, or explicit circuit introspection. This is Phase 6, not Phase 1/2.
5. **Per-site SOCKS-auth circuit isolation is not implemented in this audited path.** This belongs to Phase 3 and requires validating GeckoView's proxy/auth behavior before adding a relay.
6. **Device-level verification is outstanding.** The source audit cannot validate DNS, IPv6, WebRTC, UDP/QUIC, background-service or crash behavior on a real Android device.

## Phase 2 changes in this batch

- Added a pure Kotlin `GuestTorRuntimeState` state machine with explicit lifecycle transitions.
- Separated the process-wide `torBootstrapped` signal from the controller's verified-ready state.
- The controller now exposes READY only after the SOCKS exit probe succeeds and the active service/port/generation still match.
- Tor loss, binding death, stop and stale verification results cannot promote the runtime to READY.
- Duplicate failure notifications are suppressed by a single FAILED transition.
- Added deterministic JVM tests for startup, bootstrap, verification, readiness, loss, stop, retry and late callbacks.

## Deliberately not changed in Phases 1/2

- No custom SOCKS isolation relay or per-site credentials.
- No Tor Control Protocol client or circuit rotation UI.
- No new DNS/WebRTC/QUIC policy changes.
- No changes to Normal Cefrium, Private GeckoView or 1VPN routing.
- No automatic restart loop; retry remains explicit and bounded by the existing user flow.
- No claim of physical-device acceptance or Tor Browser equivalence.

## Verification status

- Source audit: completed.
- Lifecycle state machine tests: added; CI execution pending.
- Android build and JVM test execution: pending GitHub Actions.
- Physical-device service crash/restart, route, DNS and leak tests: pending.
