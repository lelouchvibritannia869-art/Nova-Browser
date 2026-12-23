# Guest Tor — phases 3 and 4 engineering record

## Phase 3 — per-site circuit isolation: capability gate

**Status: not implemented; do not mark complete.**

The current Guest runtime writes a single SOCKS endpoint into a GeckoView runtime YAML file before `GeckoRuntime.create`. `IsolatedGeckoRuntimeOwner` creates one Gecko runtime and one isolated Guest profile for the session. The existing `privacy.firstparty.isolate` preference isolates browser storage state; it is not proof of Tor circuit isolation.

A correct per-site implementation needs SOCKS5 username/password isolation credentials that remain stable for all requests belonging to one top-level site and differ between unrelated top-level sites. The current GeckoView integration exposes no request-scoped SOCKS-authentication hook in Nova's code path, and the runtime proxy configuration is static after startup. Changing a global credential while a page is loading would race concurrent subresource connections and could mix circuits. Deriving credentials from each destination host would split a page's CDN/subresource traffic into unrelated contexts and would not satisfy the roadmap's same-site resource requirement.

Therefore no cosmetic `firstparty.isolate` toggle or unverified credential preference has been added. A dedicated local SOCKS5 relay (or a verified GeckoView API that can bind credentials to a top-level site) is required. Before enabling it, the relay must be tested against the embedded Tor daemon's SOCKS5 authentication behavior, DNS remote resolution, IPv4/IPv6 address types, concurrent connections, redirects, cancellation, shutdown, and recovery.

## Phase 4 — fail-closed routing hardening

The Guest Gecko navigation callback and app-level navigation entry point now independently require all of: Guest Tor mode, no recorded Tor-loss state, a verified-ready controller, an active service binding, and a valid live SOCKS port. Requests are denied synchronously if any condition fails. This supplements the existing runtime shutdown, Gecko session deactivation, download/AI cancellation, and explicit verified-recovery flow.

## Validation boundary

JVM tests cover the request-gate truth table. They do not prove packet-level DNS, IPv6, WebRTC, UDP, or background-traffic containment. Those remain physical-device acceptance items. No Tor Browser equivalence or anonymity claim is made.
