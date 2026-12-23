# Guest Tor — phases 3 and 4 engineering record

## Phase 3 — per-site circuit isolation

**Status: implemented in source; physical-device acceptance remains pending.**

Nova now runs a dedicated loopback-only SOCKS5 relay between the single Guest GeckoSession and the embedded Tor SOCKS endpoint. GeckoView keeps one stable local SOCKS port for the lifetime of the Guest runtime. Before every top-level document load (including redirects), `GeckoSession.NavigationDelegate.onLoadRequest` updates the relay's active first-party site identity. `blob:` URLs resolve through their embedded creator origin, and inherited `about:blank` navigations retain the current site key. The relay derives the registrable domain (eTLD+1) with Guava's Public Suffix List data, including private suffixes, IDN normalization, IP literals and `.onion` host handling.

For every TCP CONNECT, the relay opens a separate upstream connection to Tor and performs RFC 1929 username/password authentication. The upstream username is HMAC-SHA256 of the active top-level site's eTLD+1 keyed by a cryptographically random 256-bit Guest-session identity nonce; the password is that nonce. This keeps raw site names out of local Tor SOCKS logs while preserving stable per-site identities. The relay forwards SOCKS destination bytes unchanged, so hostnames are resolved by Tor rather than locally. The same active site identity is used for requests made while that top-level site is active, including its first-party and third-party subresources; destination hostnames do not determine the circuit identity. The relay has a session-global active-site context rather than a request-scoped Gecko origin hook. Background service-worker traffic that overlaps a cross-site transition is not yet proven to retain its initiating document's site identity and remains a device-level acceptance item.

Handshake workers are isolated from the bounded long-lived tunnel-pump pool, so active tunnels cannot consume the workers needed to accept new connections. A top-level site change or identity rotation increments a generation and closes all old client/upstream sockets. A connection accepted under an old generation cannot finish its handshake or enter the tunnel after the change. Tor loss, activity teardown and startup failure close the relay. The relay binds only to `127.0.0.1`, supports SOCKS5 CONNECT only, and rejects UDP ASSOCIATE/BIND. The embedded Tor endpoint must accept username/password authentication before Guest readiness is published.

Guardian Project's bundled `TorService` generates a default `SOCKSPort auto` directive without `NoIsolateSOCKSAuth`; Tor documents `IsolateSOCKSAuth` as enabled by default. Nova does not override that default. The readiness probe confirms RFC 1929 negotiation, but cannot introspect the daemon's effective isolation flags. Tor Control Protocol configuration/introspection is a later roadmap phase. Device acceptance must verify distinct circuit behavior and ensure the packaged Tor service has not overridden the default.

## Phase 4 — fail-closed routing hardening

The Guest Gecko navigation callback and app-level navigation entry point independently require all of: Guest Tor mode, no recorded Tor-loss state, a verified-ready controller, an active service binding, and a valid live Tor SOCKS port. Requests are denied synchronously if any condition fails. The per-site relay also rejects new connections unless Tor remains verified and a top-level site identity is active. Relay shutdown closes established sockets before the Gecko session is suspended. This supplements runtime shutdown, Gecko session deactivation, download/AI cancellation, and explicit verified-recovery flow.

## Validation boundary

JVM tests cover eTLD+1 mapping, RFC 1929 negotiation, third-party resource grouping, unrelated-site credential separation, identity rotation, concurrent connections, stale-connection shutdown and fail-closed behavior. CI tests do not prove packet-level DNS, IPv6, WebRTC, UDP, background-service-worker traffic or the actual Tor circuit/exit behavior on a physical device. Those remain device-level acceptance items. No Tor Browser equivalence or anonymity claim is made.
