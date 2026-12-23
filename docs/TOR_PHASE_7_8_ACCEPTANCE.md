# Guest Tor phases 7–8: security regression and integration record

## Phase 7 — automated security regression tests

The JVM test suite now includes a focused `GuestTorSecurityRegressionTest` in addition to the existing Tor tests. Coverage is intentionally layered:

| Security property | Automated coverage | Evidence boundary |
|---|---|---|
| Tor-only routing and Guest separation | `TorFailClosedTest`, `BrowserNetworkRoutingPolicyTest`, `GuestTorSecurityRegressionTest` | Verifies source routing decisions; not device packet capture. |
| Remote DNS / no local hostname resolution | `GuestTorIsolationRelayTest` forwards SOCKS domain bytes unchanged to a fake Tor SOCKS endpoint; `TorFailClosedTest` checks Gecko remote-DNS preferences | Fake endpoint proves relay behavior only; real resolver path requires a device/network test. |
| Proxy unavailable / daemon loss and recovery | `GuestTorRuntimeStateTest`, `TorProxyAvailabilityTest`, `GuestTorIsolationRelayTest`, `GuestTorSecurityRegressionTest` | Exercises state and socket gates; not an OS-level daemon kill. |
| Per-site circuit isolation and concurrency | `GuestTorIsolationRelayTest`, `GuestTorBindingGenerationTest`, `GuestTorSiteKeyTest` | Checks distinct site credentials, same-site resource grouping and generation safety. |
| New Identity / circuit rotation | `GuestTorIsolationRelayTest`, `GuestTorControlCoordinatorTest` | Verifies relay credential rotation and control request behavior; NEWNYM is not an immediate migration guarantee. |
| IPv6 and UDP/WebRTC bypass | `GuestTorIsolationRelayTest`, `TorFailClosedTest`, `GeckoTorRuntimeConfigTest` | Checks IPv6 destination forwarding to Tor, rejects UDP ASSOCIATE/BIND and verifies WebRTC/IPv6 preferences. It does not prove device-wide leak absence. |
| Onion-service routing | `GuestTorSiteKeyTest`, `GuestTorSecurityRegressionTest` | Confirms `.onion` is preserved as a SOCKS hostname and forwarded to a fake Tor SOCKS endpoint; real onion reachability remains device/network acceptance. |
| Guest profile separation | `TorFailClosedTest`, `BrowserNetworkRoutingPolicyTest`, `GuestTorSecurityRegressionTest` | Verifies Guest-only Tor route selection; persistent-storage isolation still requires device validation. |

The tests deliberately use loopback fake SOCKS endpoints and pure JVM state/policy checks. They do **not** establish a real Tor exit IP, validate the live DNS resolver, capture Android background traffic, or prove anonymity.

## Phase 8 — integration, review and release gate

- The work is consolidated in PR #215 against `main`; phases 1–8 are kept in one focused Guest Tor change set to avoid overlapping PRs.
- Android CI must pass the Kotlin/static-analysis, unit-test, ABI debug/release build, APK budget and emulator instrumentation jobs before merge.
- Review findings from available automated reviewers must be triaged and fixed; unresolved security-critical findings block merge.
- Merge is allowed only when required branch-protection checks and reviews are satisfied. No bypass is intended.
- Physical-device acceptance remains separate: observed exit IP, controlled DNS resolver, IPv6, WebRTC, UDP/QUIC, background requests, abnormal process termination, storage isolation and real onion-service reachability on supported Android devices.

## Current result

Phase 7 test coverage is present. The long-lived-tunnel regression now checks the documented 24-tunnel admission limit, verifies payload forwarding on an admitted tunnel, and verifies prompt rejection of an overflow connection. The full Android unit suite and build matrix still must pass on the latest PR head.

Phase 8 remains **blocked**. The local Guest SOCKS relay currently accepts unauthenticated loopback clients; Android loopback binding is not a per-UID access-control boundary. A second app may be able to reuse the active Guest site's Tor credentials outside Gecko's navigation/firewall path. This requires an architecture-level mitigation and regression coverage before merge. Fresh CodeRabbit/Qodo/Greptile reviews and all required CI checks must also complete. Do not merge PR #215 while this blocker remains, and do not describe phases 7–8 as verified or released.

## Authentication compatibility update

The local SOCKS relay still accepts no-auth clients. The upstream Tor RFC 1929 authentication does not protect the local listener. Nova's pinned GeckoView 149.0.20260330092855 cannot be assumed to support SOCKS5 username/password: Mozilla Bug 122752 remains assigned and its patch is awaiting review. An authenticated HTTP CONNECT front-end using GeckoView's proxy-auth prompt is the next candidate to prototype, but it has not been proven end-to-end. Consequently phase 8 remains blocked and PR #215 must not merge. See `docs/TOR_RELAY_AUTHENTICATION_DECISION.md`.

Physical-device acceptance remains separately pending as listed above.
