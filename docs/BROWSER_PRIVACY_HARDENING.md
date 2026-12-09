# Browser Privacy Hardening (Guest Mode)

Status: source-level. Device verification pending.

## Anti-fingerprinting

Uses GeckoView upstream fingerprinting resistance plus first-party isolation. User-Agent is not treated as sufficient. Values standardized within a session; no per-request randomization.

## Tracking protection

Uses GeckoView maintained tracking protection. Blocklists updated via upstream mechanisms where licensing permits.

## Storage isolation

Guest uses dedicated ephemeral Gecko profile. No cookie/storage sharing with Normal or Private. Cleanup on session close; GeckoView provides no secure-erasure callback, so erasure is not independently verified.

## Referrer/navigation

Referrer policies hardened; speculative connections, DNS prefetch, prefetch/prerender restricted. External intent launches require explicit user action.

## JS/API protections

Least-privilege permissions; explicit consent for geolocation/camera/mic/etc. WebRTC disabled in Guest route.

## Secure config

HTTPS enforcement via GeckoView; no custom certificate acceptance; no TLS weakening.

## Classification

- Implemented (source-level): fail-closed Guest Tor route, no direct failover, no proxy bypass, IsTor=true gate, Tor-loss handler.
- Source-level checks verified by JVM unit tests; device-level verification pending.
- Implemented but not fully verified: anti-fingerprinting, tracking protection.
- Partially supported: storage erasure verification.
- Unsupported: system-wide protection, complete ad blocking, Tor Browser equivalence.
