# Nova Guest Tor — Phases 3–6 implementation evidence

**Scope:** Source-level implementation and automated regression evidence only. This document does not claim physical-device acceptance, Tor Browser equivalence, or anonymity.

## Phase 3 — Native network and relay policy

Implemented in the C++20 core and Kotlin/JNI adapter:

- Guest Tor route selection and request admission are fail-closed.
- Relay admission and destination validation are delegated to the native core.
- IPv4/IPv6 literals are parsed and normalized; local, private, link-local, shared, multicast, malformed and local-name destinations are rejected.
- Platform IDNA conversion is performed before native canonical-host validation.
- Kotlin retains Android service/socket ownership; no duplicate native Tor daemon or socket server is introduced.

**Evidence:** `native/core/nova_core.cpp`, `native/tests/nova_core_test.cpp`, `GuestTorRequestGate.kt`, and the native migration CI parity/static-analysis jobs.

## Phase 4 — Native identity and isolation state

Implemented in the C++20 core and JNI adapter:

- Canonical destination-site key validation.
- Monotonic generation advancement, overflow rejection and stale-generation comparison.
- HMAC-SHA-256 destination identity derivation using the pinned Mbed TLS implementation.
- Guest navigation, cancellation, activation and relay generation checks consume native identity state.

**Boundary:** Isolation is keyed by destination registrable domain (eTLD+1), not top-level document origin. GeckoView's proxy API does not provide the per-request top-level-origin token required for top-level-site partitioning.

## Phase 5 — DNS, WebRTC, QUIC and IPv6 leak controls

The Guest Gecko profile configures:

- HTTP and HTTPS through the authenticated loopback HTTP proxy; direct failover disabled and bypass list empty.
- TRR disabled and DNS prefetch/speculative predictor connections disabled.
- Hostnames passed to Tor as SOCKS5 domain addresses, so resolution remains remote; the relay does not resolve hostnames locally.
- WebRTC peer connections disabled.
- HTTP/3 (QUIC) and Alt-Svc disabled.
- Gecko IPv6 DNS disabled for Guest Tor; this is a conservative block, not a claim that IPv6 is tunneled.

Regression tests assert these Guest profile preferences. The 1VPN profile remains separate and is not an Android-wide VPN.

## Phase 6 — Tor Control Protocol and circuit management

The authenticated TorService-owned control connection is used; Nova does not create a second daemon or expose a control port. The coordinator:

- Subscribes to bootstrap, circuit, stream and OR-connection events.
- Maintains privacy-minimal aggregate counts without exposing target addresses.
- Reconciles GETINFO baselines with live events.
- Bounds startup and command operations; a silent/failed control channel is marked failed and later commands are rejected.
- Exposes New Circuit and New Identity operations. New Circuit sends `SIGNAL NEWNYM`; New Identity applies local relay credential/generation rotation only after Tor accepts `NEWNYM`.
- Presents circuit/stream/relay status and both actions in the Guest Tor status dialog.

`NEWNYM` requests fresh circuits for subsequent streams; it does not migrate existing streams or guarantee immediate circuit changes. Tor may rate-limit requests.

## Verification still required

- The latest native migration CI run must finish successfully on the final commit.
- Full Android CI, release build, static/security checks and required PR review/approval must pass on the final PR head.
- Physical-device testing remains separate: DNS packet capture, IPv6 behavior, WebRTC/UDP, QUIC fallback, network switching, background traffic, service death, 4 GB memory pressure and real relay lifecycle.
- No claim is made that automated preference tests prove device-level leak resistance.
