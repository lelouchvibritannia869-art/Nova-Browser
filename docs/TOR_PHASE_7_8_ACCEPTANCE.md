# Guest Tor phases 7–8: security regression and integration record

## Phase 7 — automated security regression tests

The JVM test suite now includes a focused `GuestTorSecurityRegressionTest` in addition to the existing Tor tests. Coverage is intentionally layered:

| Security property | Automated coverage | Evidence boundary |
|---|---|---|
| Tor-only routing and Guest separation | `TorFailClosedTest`, `BrowserNetworkRoutingPolicyTest`, `GuestTorSecurityRegressionTest` | Verifies source routing decisions; not device packet capture. |
| Remote DNS / no local hostname resolution | `GuestTorIsolationRelayTest` checks HTTP CONNECT/absolute-form HTTP requests are translated to SOCKS domain requests and forwarded unchanged to a fake Tor SOCKS endpoint; `TorFailClosedTest` checks Gecko proxy/DNS preferences | Fake endpoint proves relay behavior only; real resolver path requires a device/network test. |
| Proxy unavailable / daemon loss and recovery | `GuestTorRuntimeStateTest`, `TorProxyAvailabilityTest`, `GuestTorIsolationRelayTest`, `GuestTorSecurityRegressionTest` | Exercises state and socket gates; not an OS-level daemon kill. |
| Per-site circuit isolation and concurrency | `GuestTorIsolationRelayTest`, `GuestTorBindingGenerationTest`, `GuestTorSiteKeyTest` | Checks distinct site credentials, same-site resource grouping and generation safety. |
| New Identity / circuit rotation | `GuestTorIsolationRelayTest`, `GuestTorControlCoordinatorTest` | Verifies relay credential rotation and control request behavior; NEWNYM is not an immediate migration guarantee. |
| IPv6 and UDP/WebRTC bypass | `GuestTorIsolationRelayTest`, `TorFailClosedTest`, `GeckoTorRuntimeConfigTest` | Checks IPv6 destination forwarding, HTTP-proxy-only request handling and WebRTC/IPv6 preferences. The HTTP front-end exposes no UDP/BIND method; it does not prove device-wide leak absence. |
| Onion-service routing | `GuestTorSiteKeyTest`, `GuestTorSecurityRegressionTest` | Confirms `.onion` is preserved as a SOCKS hostname and forwarded to a fake Tor SOCKS endpoint; real onion reachability remains device/network acceptance. |
| Guest profile separation | `TorFailClosedTest`, `BrowserNetworkRoutingPolicyTest`, `GuestTorSecurityRegressionTest` | Verifies Guest-only Tor route selection; persistent-storage isolation still requires device validation. |

The JVM tests use loopback fake Tor SOCKS endpoints and pure state/policy checks. The new Android instrumentation test `GuestTorGeckoProxyAuthInstrumentedTest` uses the actual pinned GeckoView runtime against a loopback HTTP proxy challenge. They do **not** establish a real Tor exit IP, validate the live DNS resolver, capture Android background traffic, or prove anonymity.

## Phase 8 — integration, review and release gate

- The work is consolidated in PR #215 against `main`; phases 1–8 are kept in one focused Guest Tor change set to avoid overlapping PRs.
- Android CI must pass the Kotlin/static-analysis, unit-test, ABI debug/release build, APK budget and emulator instrumentation jobs before merge.
- Review findings from available automated reviewers must be triaged and fixed; unresolved security-critical findings block merge.
- Merge is allowed only when required branch-protection checks and reviews are satisfied. No bypass is intended.
- Physical-device acceptance remains separate: observed exit IP, controlled DNS resolver, IPv6, WebRTC, UDP/QUIC, background requests, abnormal process termination, storage isolation and real onion-service reachability on supported Android devices.

## Current result

Phase 1's authenticated HTTP proxy implementation, JVM regression coverage and a GeckoView proxy-auth instrumentation test are now committed. The long-lived-tunnel test checks the 24-tunnel admission limit and overflow rejection. The new tests cover missing/wrong local credentials, per-session credential uniqueness, HTTP CONNECT, ordinary HTTP request rewriting, Tor-side HMAC isolation, IPv4/IPv6 forwarding and shutdown. Android CI for the latest commit is still running; no pass is claimed yet.

Phase 8 remains **blocked pending validation**. The source no longer exposes an unauthenticated SOCKS listener in the Guest GeckoView path. However, JVM tests cannot prove that the exact pinned GeckoView 149 artifact triggers the proxy-auth prompt and automatically supplies credentials, nor can they establish cross-app resistance on a physical Android device. Fresh CodeRabbit/Qodo/Greptile reviews and all required CI checks must also complete. Do not merge PR #215 until these checks pass.
