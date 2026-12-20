# Privacy Test Results

Status: source-level only; not executed on a physical device.

## Verification level distinction

Results below are source-level / JVM unit-test evidence unless explicitly marked
device-level. No claim is made about device-level anonymity, Tor Browser
equivalence, or network-routing behavior until verified on a physical Android
device running the signed APK.

## Planned tests

- Tor unavailable at startup → Guest unavailable, no fallback.
- Bootstrap failure → fail-closed.
- Tor process crash → networking blocked.
- Network disconnect/switch → readiness revalidated.
- DNS leak attempts → resolved via Tor.
- WebRTC leaks → disabled.
- Storage isolation → verified via profile separation.
- Fingerprinting exposure → before/after recorded.
- IPv6 leak → no IPv6 outside Tor.
- UDP/QUIC → unsupported traffic blocked.
- WebSocket → proxied through Tor.
- Downloads → routed through Tor.
- Redirects → stay inside Tor boundary.
- Background requests → same protection as foreground.
- Direct fallback prevention → demonstrably prevented.

## Results

All results pending device execution. Source-level JVM tests cover:

- `TorFailClosedTest`: Guest route exclusively TOR (no direct/VPN fallback),
  GeckoTorRuntimeConfig fail-closed preferences, IsTor=true strict boolean gate,
  SOCKS handshake on closed port returns false, invalid port rejection,
  IPv6 loopback blocked, non-public host blocked, `0.0.0.0`/`::` blocked,
  private/link-local/IPv4-mapped IPv6/localhost/malformed destinations blocked.
- `TorProxyAvailabilityTest`: isTorCheckResponse requires JSON boolean true
  (string "true" rejected).
- `GeckoTorRuntimeConfigTest`: SOCKS5 proxy, failover_direct:false,
  no_proxies_on:"", TRR mode 5, WebRTC disabled, invalid port rejected.
- `BrowserNetworkRoutingPolicyTest`: TOR exclusive to Guest, loopback blocking.
- `BrowserNetworkLoopbackPolicyTest`: loopback, unspecified (`0.0.0.0`, `::`),
  and malformed URLs blocked.

No claims of anonymity. Device-level verification outstanding.

## Blockers

- Java, Gradle, Android SDK not installed; JVM/Android tests not executed
  locally (they pass in GitHub Actions Android CI).
- No physical Android device; network-leak verification not performed.
