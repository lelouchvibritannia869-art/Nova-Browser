# Guest Tor acceptance record — phases 1–12

## Automated security and integration coverage

| Security property | Automated coverage | Evidence boundary |
|---|---|---|
| Guest-only Tor routing and fail-closed behavior | `TorFailClosedTest`, `BrowserNetworkRoutingPolicyTest`, `GuestTorSecurityRegressionTest` | Verifies source routing decisions and relay admission; not device packet capture. |
| Remote DNS / no local hostname resolution | `GuestTorIsolationRelayTest` checks hostname forwarding as SOCKS domain addresses; `TorFailClosedTest` checks Gecko proxy/DNS preferences | Fake SOCKS endpoint proves relay behavior; real resolver path and packet-level DNS require device/network capture. |
| Proxy unavailable / daemon loss and recovery | `GuestTorRuntimeStateTest`, `TorProxyAvailabilityTest`, `GuestTorIsolationRelayTest`, `GuestTorSecurityRegressionTest` | Exercises state and socket gates; not an OS-level daemon kill. |
| Destination-site circuit isolation | `GuestTorIsolationRelayTest`, `GuestTorBindingGenerationTest`, `GuestTorSiteKeyTest` | Checks eTLD+1 destination identity, same-destination subdomain grouping, unrelated destination separation and generation safety. This is destination-site isolation, not top-level-site partitioning. |
| Navigation transition/cancellation | `GuestTorSiteNavigationLifecycleTest`, `GuestTorIsolationRelayTest` | Checks Gecko callback correlation, redirects, rapid/same-URL navigation, stale callbacks, failed/cancelled/download transitions, destination identity stability and pending-tunnel invalidation. |
| New Circuit / New Identity control actions | `GuestTorControlCoordinatorTest`, `GuestTorIsolationRelayTest` | Exercises successful NEWNYM completion, silent-control failure, callback delivery on queued-command cancellation and relay credential rotation. NEWNYM does not guarantee immediate circuit migration. |
| Proxy authentication and direct-fallback prevention | `GuestTorGeckoProxyAuthInstrumentedTest` on API 34 | Uses the pinned GeckoView runtime, verifies the 407 Basic proxy challenge, then simulates proxy loss and asserts Gecko does not connect directly to a loopback origin. This is emulator evidence, not device packet capture. |
| RSA bootstrap provider compatibility | `GuestTorRsaAuthenticationInstrumentedTest` on API 29, plus JVM tests | Exercises RSA-PSS/SHA-256, RSA-OAEP/SHA-256 and AES-256-GCM on the minimum supported Android API provider. |
| HTTP proxy request safety | `GuestTorIsolationRelayTest` | Covers strict CRLF framing, malformed request lines, control bytes, obsolete folding, duplicate Host, conflicting Content-Length, ambiguous Transfer-Encoding, oversized/incomplete headers, malformed CONNECT destinations, invalid host encodings, credentials, body bounds and WebSocket upgrade admission. |
| Onion-service routing | `GuestTorSiteKeyTest`, `GuestTorSecurityRegressionTest` | Confirms `.onion` is preserved as a SOCKS hostname and forwarded to a fake Tor endpoint; real onion reachability remains device/network acceptance. |
| IPv6 and UDP/WebRTC bypass | `GuestTorIsolationRelayTest`, `TorFailClosedTest`, `GeckoTorRuntimeConfigTest` | Checks IPv6 SOCKS forwarding, HTTP-proxy-only request handling and WebRTC/IPv6 preferences. It does not prove device-wide UDP/QUIC leak absence. |
| Guest profile separation | `TorFailClosedTest`, `BrowserNetworkRoutingPolicyTest`, `GuestTorSecurityRegressionTest` | Verifies Guest-only Tor route selection; persistent-storage isolation still requires device validation. |

The JVM tests use loopback fake Tor SOCKS endpoints and pure state/policy checks. Android emulator tests exercise the pinned GeckoView proxy path and Android crypto providers. They do **not** establish a real Tor exit IP, validate the live DNS resolver, capture Android background traffic, or prove anonymity.

## Architecture decision

GeckoView's proxy API does not provide the local relay with a per-request top-level-origin token. Nova therefore keys SOCKS isolation to the actual destination eTLD+1. Subdomains of one destination registrable domain share an identity; unrelated destination sites—including third-party resource hosts—receive separate identities. The relay does not claim top-level-site partitioning. Pending navigation admission remains open so the first document request can proceed; the relay derives each request's identity from its destination. Requests to the same destination registrable domain share one SOCKS identity regardless of the top-level document that initiated them, including requests from the still-live old document during a pending navigation. Cancelling a pending navigation restores the previous active-site state and closes transition sockets for subsequent traffic, but cannot retroactively change requests already forwarded. This is a documented destination-site isolation tradeoff, not top-level-site partitioning.

## Phase 8 — integration, review and release gate

- The implementation is consolidated in PR #215 against `main`; the dependent RSA authentication and Stage 1 relay-hardening changes from PRs #225 and #226 are included in this branch to avoid shipping an intermediate relay state.
- Android CI must pass unit tests, static analysis, debug/release APK builds, APK budget checks, API 34 GeckoView instrumentation and API 29 RSA-provider instrumentation.
- Shared Core CI, CodeQL, Desktop/iOS compatibility and the Phase 1–12 acceptance-record workflow must pass.
- Review findings must be triaged against the current source. Unresolved security-critical findings block merge.
- Physical-device acceptance remains separate: observed exit IP, controlled DNS resolver/packet capture, IPv6, WebRTC, UDP/QUIC, background requests, abnormal process termination, storage isolation and real onion-service reachability on supported Android devices.
- No Tor Browser equivalence or anonymity guarantee is claimed. NEWNYM may be rate-limited and does not force immediate migration of existing circuits.

## Current status

The source implementation, regression tests and emulator test additions are committed. CI and reviewer checks are being run against the consolidated PR head. Physical-device Guest isolation and network-leak acceptance remain unverified and cannot be completed by GitHub-hosted emulator CI.
