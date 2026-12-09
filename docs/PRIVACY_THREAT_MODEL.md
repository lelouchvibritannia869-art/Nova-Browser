# Privacy Threat Model

## Threats and mitigations

1. DNS leak (High): Mitigated via remote DNS through SOCKS; TRR and prefetch
   disabled. Source-level only; device verification pending.
2. IPv6 leak (High): No explicit IPv6 handling in Guest config; IPv6 loopback
   blocked by loopback policy. Device verification pending.
3. WebRTC IP leak (High): WebRTC disabled in Guest preferences
   (media.peerconnection.enabled: false). Source-level only.
4. Direct fallback (Critical): Fail-closed state machine; handleTorLoss()
   suspends Guest navigation/network, deactivates Gecko session, cancels
   in-flight downloads/AI, closes Guest runtime, never allows direct fallback.
   Restoration requires fresh bootstrap + IsTor=true. Source-level only.
5. Fingerprinting (High): Upstream fingerprinting resistance + first-party
   isolation. Not equivalent to Tor Browser; GeckoView coverage not fully
   demonstrated.
6. Cross-site tracking (Medium): Tracking protection + first-party isolation.
7. Storage persistence (Medium): Ephemeral per-session Gecko profile; cleanup
   on close and on Tor loss; abnormal termination cleaned on next Guest start.
   Erasure not independently verified.
8. Process recreation (Medium): Readiness revalidated; profile unique per
   session.
9. External intent leaks (Medium): Explicit user action required.
10. Credential exposure (Medium): 1VPN free-tier username/password are
    hardcoded in OneVpnProxyProvider.kt (1VPN/Normal scope, not Guest Tor).
    Documented as an out-of-scope finding.

## Residual risks

Android/GeckoView limitations; no system-wide VPN; no anonymity audit;
device-level DNS/WebRTC/IPv6/UDP/WebSocket/background-request verification
not performed.

## Verification level

All mitigations above are source-level design unless explicitly marked
device-level. No claim of device-level protection is made.
