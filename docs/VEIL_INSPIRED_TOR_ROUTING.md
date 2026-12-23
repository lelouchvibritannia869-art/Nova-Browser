# Veil-Inspired Tor Routing Hardening for Nova

## Scope

This change adapts selected ideas from [Veil](https://github.com/nishant-Tiwari24/veil) to Nova's existing Android Guest Tor architecture. It does not transplant Veil's Electron/Node.js implementation.

Nova continues to use the embedded Guardian Project Tor service and an isolated GeckoView Guest profile. Normal and Private browsing are not routed through Guest Tor. 1VPN remains a browser-only proxy and is not an Android-wide VPN.

## Existing foundations retained

- Tor is started and owned by `GuestTorServiceController`.
- Guest GeckoView is created with an isolated profile and a per-session Tor configuration file.
- GeckoView uses SOCKS5 with remote DNS, no proxy bypass, and no direct failover.
- TRR, DNS prefetch, speculative connections, HTTP/3 and WebRTC are disabled for Guest Tor.
- Guest navigation is enabled only after the SOCKS route is verified against the Tor Project check API and the response explicitly contains boolean `IsTor: true`.
- Tor loss suspends Guest navigation; recovery requires a newly verified exit.

## Veil-inspired hardening added

The Guest Tor Gecko configuration now also:

- Disables the network predictor to avoid speculative network activity.
- Hides onion source information from referrers.
- Applies strict cross-origin and general referrer trimming.
- Keeps first-party isolation and fingerprinting resistance enabled.

The configuration tests assert these protections and ensure the 1VPN profile does not accidentally inherit Tor-only onion-referrer behavior.

## Circuit isolation: important implementation boundary

Veil uses SOCKS username/password credentials with Tor's `IsolateSOCKSAuth` to create distinct circuits for isolation identities. Nova currently configures GeckoView to connect directly to the embedded Tor SOCKS listener without an intermediate per-site SOCKS relay. GeckoView's current runtime configuration therefore does **not** prove Veil-style per-top-level-site Tor circuit isolation.

`privacy.firstparty.isolate` is a browser storage/state isolation control; it must not be represented as proof of separate Tor circuits.

A future Android-compatible circuit-isolation layer must:
1. Reliably derive a stable first-party site key for each request, including redirects and third-party subresources.
2. Provide a local SOCKS5 relay that forwards requests to Tor with per-site SOCKS credentials, if the GeckoView integration supports that routing model.
3. Bound and validate SOCKS handshake parsing, reject unsupported commands, and close all relay sockets on Guest shutdown or New Identity.
4. Rotate isolation credentials on New Identity and ensure old connections are terminated.
5. Preserve remote DNS by forwarding hostnames to Tor rather than resolving them locally.
6. Be tested with real Tor circuit-status evidence; different browser partitions or different exit IPs alone are not sufficient proof.

Do not claim per-site circuit isolation until those end-to-end tests pass. Do not introduce a custom relay until its GeckoView integration and lifecycle can be verified on Android.

## Verification boundary

JVM tests validate generated Gecko preferences and policy-level behavior. They do not prove that the runtime honors every preference, that the Tor daemon selected distinct circuits, or that device traffic is anonymous. Physical-device tests remain required for DNS, IPv4/IPv6, WebRTC, process death, service restart, onion routing and circuit isolation.

Nova does not claim Tor Browser equivalence.
