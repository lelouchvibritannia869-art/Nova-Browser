# Guest Tor Stage 3, Step 15 — Network and mode isolation audit

**Implementation commit:** `1123c0a6c7213767a3794897a9fd8e5569c125c1`  
**Target branch:** `feature/guest-tor-phases-5-6`  
**Scope:** Source-level network entry-point review and JVM regression coverage. This document does not claim whole-device Tor protection or physical-device acceptance.

## Mode and engine boundary

| Mode | Engine | Route | Storage boundary |
|---|---|---|---|
| Normal | Cefrium preferred; Gecko fallback | Direct or 1VPN browser proxy | Normal engine profile |
| Private | GeckoView only | Direct | Fresh isolated Gecko profile |
| Guest | GeckoView only | Tor only | Fresh isolated Gecko profile |
| Guest Tor | Guest only | Fail closed; no direct fallback | Guest isolated Gecko profile |

`BrowserNetworkRoutingPolicy.select` enforces the mode/route matrix. `BrowserEngineFactory` accepts only Normal tabs; Private and Guest are launched through `IsolatedGeckoActivity`. The isolated activity rejects other modes.

## Network entry points inspected

- **Main tab navigation:** Cefrium is the default Normal engine; Gecko fallback is a Normal-only engine choice. Private and Guest do not use the main tab engine factory.
- **Cefrium proxy and requests:** `CefriumNetworkRouteController` configures Direct or 1VPN for Normal Cefrium sessions. A protected proxy failure blocks requests rather than clearing the proxy. The download coordinator rejects a TOR route, so Cefrium cannot be used as a Guest Tor download path.
- **Private/Guest Gecko navigation:** Each isolated activity owns its Gecko session and runtime. Guest navigation is gated against live Tor readiness/binding and destination policy. Guest Gecko config uses the local relay, empty proxy bypass, remote DNS, and `network.proxy.failover_direct: false`.
- **Browser-managed downloads:** Gecko external-response downloads consume the response stream produced by the existing Gecko session. Agent-managed downloads use `IsolatedAgentDownloadRoutePolicy`: Private uses direct networking; Guest requires a live/bound Tor service and a successful SOCKS handshake, otherwise it throws before issuing the request. Redirects are followed manually and revalidated; automatic redirects and connection retries are disabled.
- **AI provider requests:** `AiBrowserAgentPlanner` accepts a provider proxy for Guest only when it is a verified loopback SOCKS proxy. Guest requests use the SOCKS route and do not fall back to direct connections. The isolated activity returns no Guest proxy when Tor readiness, binding, port, or handshake validation fails. Normal and Private requests retain their own mode policy.
- **1VPN:** Remains a Cefrium browser-proxy configuration for Normal tabs. It is not Android `VpnService`, does not replace Guest Tor, and is not inherited by Private or Guest.
- **Profile lifecycle:** Each Private/Guest Gecko runtime receives a new UUID-named profile directory. Stale profile cleanup now runs once per `:gecko_browser` process. Previously it ran on every isolated Activity launch and could delete another still-live mode's profile in the shared process; that cross-session hazard is fixed.

## Regression coverage added

`BrowserModeNetworkIsolationTest` covers:
- Guest Gecko/Tor exclusivity despite engine overrides and 1VPN state.
- Private Gecko/direct isolation.
- Normal Cefrium preference and Gecko fallback.
- 1VPN confinement to Normal Cefrium.
- Cefrium download exclusion from Tor.
- Guest agent-download SOCKS selection and fail-closed Tor unavailability.
- Private agent-download direct routing.
- Guest AI proxy requirement and rejection of non-SOCKS proxy routes.
- Guest Gecko no-direct-fallback and no-proxy-bypass preferences.
- Unique Private/Guest profile directories and once-per-process stale cleanup.

## Evidence boundary and remaining limitations

These are source-level findings and JVM regression tests. GitHub Actions on the implementation commit are required to establish that the new tests compile and pass. A real Android device is still required to validate GeckoView callback ordering, TorService behavior under network changes/process death, packet-level DNS/IPv6/UDP/QUIC/WebRTC leaks, and actual storage/session behavior across concurrent Activities.

Nova Guest Tor protects only the browser's Guest GeckoView route when its Tor service is verified and available. It does not route every Android application or all device traffic through Tor. No Tor Browser equivalence or anonymity guarantee is made.
