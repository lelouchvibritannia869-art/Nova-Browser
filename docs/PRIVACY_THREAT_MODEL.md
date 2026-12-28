# Privacy Threat Model

## Threats and mitigations

1. DNS leak (High): Mitigated via remote DNS through SOCKS; TRR and prefetch
   disabled. Source-level only; device verification pending.
2. IPv6 leak (High): IPv6 loopback (`::1`), unspecified (`::`), unique-local,
   link-local, and IPv4-mapped IPv6 are blocked by `blocksNonPublicDestination()`;
   IPv6 traffic otherwise routed through Tor SOCKS with remote DNS. Source-level
   only; device verification pending.
3. WebRTC IP leak (High): WebRTC disabled in Guest preferences
   (media.peerconnection.enabled: false). Source-level only.
4. Direct fallback (Critical): Fail-closed state machine; handleTorLoss()
   suspends Guest navigation/network, deactivates Gecko session, cancels
   in-flight downloads/AI (planning token, runtime task, generation bump,
   progress dialog), closes Guest runtime, never allows direct fallback.
   Restoration requires fresh bootstrap + verified IsTor=true; fail-closed
   state is reset only after verified recovery. Source-level only.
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
10. Third-party proxy disclosure (High): 1VPN free-tier credentials are
    shared and embedded in OneVpnProxyProvider.kt. Server discovery sends
    the user's public IP to 1vpn.org, and the proxy provider can observe
    destination and connection metadata. The settings flow now requires an
    explicit disclosure acknowledgement before enabling 1VPN. This is not
    a no-logs, anonymity, or independent-provider-audit claim.

## Residual risks

Android/GeckoView limitations; no system-wide VPN; no anonymity audit;
device-level DNS/WebRTC/IPv6/UDP/WebSocket/background-request verification
not performed.

## Verification level

All mitigations above are source-level design unless explicitly marked
device-level. No claim of device-level protection is made.
