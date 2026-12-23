# Nova Guest Mode Tor Security Architecture

Status: source-level implementation. Device-level verification pending.

## Verification level distinction

All checks in this document are **source-level** (static analysis and JVM unit
tests) unless explicitly marked as device-level. No claim is made about
device-level anonymity, Tor Browser equivalence, or system-wide protection until
verified on a physical Android device running the signed APK.

## Runtime lifecycle

Guest Tor runtime ownership is handled by `GuestTorServiceController`, with
lifecycle transitions represented by `GuestTorRuntimeState`:

`STOPPED → STARTING → BOOTSTRAPPING → VERIFYING → READY`

Failure and shutdown paths are:

`STARTING / BOOTSTRAPPING / VERIFYING / READY → FAILED → STOPPING → STOPPED`

- `TorService.STATUS_ON` means the embedded service reports bootstrap completion. It is not the verified-ready signal.
- The controller probes the selected SOCKS port through the Tor Project check endpoint and requires the response to contain the JSON boolean `IsTor=true`.
- Guest GeckoView runtime creation is allowed only after that probe succeeds for the active service, port and binding generation.
- A stale probe result cannot move a failed or stopping lifecycle back to READY.
- On failure, Guest mode is unavailable; no direct fallback is attempted.
- On unexpected Tor loss (status loss or service disconnection), Guest navigation and network activity are suspended. Restoration requires an explicit retry, fresh service startup and a fresh successful exit probe.
- Retry is explicit and user-triggered; this implementation does not claim an automatic daemon restart loop.

## Components

- Guardian Project TorService (bundled) provides SOCKS5.
- GeckoView uses an authenticated HTTP proxy for HTTP and HTTPS. The relay requires per-Guest-session Basic proxy credentials; its upstream connection to Tor remains SOCKS5 with RFC 1929 HMAC-derived per-site isolation credentials. Hostnames are sent as SOCKS domain addresses for remote DNS. No proxy bypass or direct failover is configured; TRR, DNS prefetch/speculative connections, HTTP/3 and WebRTC are disabled.
- Isolated Gecko profile per Guest session; no profile sharing with Normal/Private.
- `network.proxy.failover_direct: false` and an empty `network.proxy.no_proxies_on` list prevent Gecko's configured direct failover and bypass exceptions within this Guest runtime. They are not proof of system-wide traffic containment.

## Destination policy

`BrowserNetworkRoutingPolicy.blocksNonPublicDestination()` blocks loopback,
unspecified (`0.0.0.0`, `::`), private (RFC 1918 / RFC 4193 / RFC 6598),
link-local, site-local, multicast, and IPv4-mapped IPv6 destinations for
non-direct (TOR / ONE_VPN) routes. IP literals are classified via
`InetAddress` (not string matching); hostnames are not DNS-resolved here to
avoid leaks. Navigation and the agent navigation gate use this policy.

## Per-site circuit isolation

Guest GeckoView traffic is routed through `GuestTorIsolationRelay`, an HTTP proxy bound only to loopback. Gecko receives a 407 Basic proxy challenge and `GeckoSession.PromptDelegate.onAuthPrompt` supplies the relay's random per-session credentials only for proxy-auth prompts. The relay rejects missing, duplicate, malformed and incorrect credentials using a constant-time comparison. It supports HTTP CONNECT and absolute-form HTTP requests; proxy credentials are stripped before ordinary HTTP requests are forwarded. Before each top-level HTTP(S) navigation, the navigation delegate sets the active registrable domain (eTLD+1); `blob:` and inherited `about:blank` documents retain their creator/current site identity. The relay derives a pseudonymous Tor SOCKS username with HMAC-SHA256(site eTLD+1, per-Guest-session nonce) and uses the nonce as the password, so raw site names are not sent to the local Tor daemon. Tor SOCKS username/password isolation keeps unrelated first-party sites in separate circuit contexts while third-party resources requested under the active page share its context. The relay forwards hostname requests unchanged to Tor for remote DNS resolution. The mapping is session-global; GeckoView does not provide this relay with a per-request top-level-origin token, so background service-worker traffic overlapping a cross-site transition remains unverified.

Handshake and tunnel-pump work use separate bounded executors. A semaphore reserves capacity for both directions before a successful HTTP CONNECT response is returned, limiting concurrent tunnels to 24; saturation rejects new tunnels rather than acknowledging a connection that cannot be forwarded. Stale queued pumps are discarded on site/identity changes. Site changes, identity rotation, Tor loss and activity teardown invalidate the relay generation and close active sockets. Old-generation connections cannot be forwarded after a switch. The controller now requires successful Tor SOCKS username/password negotiation before marking Guest ready. Guardian Project's bundled `TorService` generates `SOCKSPort auto` without `NoIsolateSOCKSAuth`; Tor's documented `IsolateSOCKSAuth` default is enabled and Nova does not override it. The effective daemon configuration still needs ControlPort introspection and physical-device verification.

## Merge-blocking local relay exposure

The Guest Gecko SOCKS relay currently binds to loopback and negotiates SOCKS5 no-authentication. Loopback binding is **not** an Android per-UID access control boundary: another application may be able to connect to the listener while a Guest site is active and submit CONNECT requests that inherit the active site's Tor credentials, bypassing Gecko navigation and firewall policy. The private Activity/Service declarations do not authenticate TCP clients. This exposure is not mitigated by a random port or by closing the listener on Tor loss.

A supported, verified client-authentication or OS-enforced same-UID transport boundary is required before this relay can be enabled for release. Do not treat the current per-site isolation implementation as security-accepted, and do not merge the Guest Tor PR until this issue has an architecture-level fix plus a regression test. Do not claim that SOCKS username/password support exists in GeckoView unless verified against the pinned GeckoView build and tested end-to-end.

## Current client-authentication decision

The relay's upstream Tor SOCKS5 RFC 1929 authentication is separate from local GeckoView-to-relay authentication. The local endpoint still negotiates SOCKS5 no-authentication and is not release-safe. Nova pins GeckoView 149.0.20260330092855; Mozilla Bug 122752 remains assigned with a patch awaiting review, so SOCKS5 username/password support must not be assumed. An authenticated HTTP CONNECT front-end using GeckoView's proxy-auth prompt is a candidate for prototyping, not a completed mitigation. See `docs/TOR_RELAY_AUTHENTICATION_DECISION.md`. Keep PR #215 blocked until the exact artifact authenticates end-to-end and cross-app regression tests pass.

## Limitations and remaining work

- Protection applies to Guest GeckoView traffic only. App-level services, OS traffic, and engine updates are out of scope.
- Tor Control Protocol initialization and aggregate circuit/stream/relay status queries are implemented through TorService’s authenticated shared connection. Effective SOCKS isolation configuration and physical-device behavior still require verification.
- Device-level DNS/WebRTC/anonymity verification is not yet completed.
- Source-level checks confirm the intended fail-closed design; they do not substitute for physical-device testing.


## Local relay authentication — Phase 1 implementation

The former unauthenticated local SOCKS listener has been replaced by an authenticated HTTP proxy. It binds only to loopback, issues a 407 Basic proxy-auth challenge, and accepts a request only when the per-Guest-session credentials match. Credentials are generated from the cryptographic random source, never written to logs, compared with `MessageDigest.isEqual`, and invalidated/zeroed when the relay closes. GeckoView's `PromptDelegate` answers only prompts carrying the `AuthOptions.Flags.PROXY` flag; website-origin authentication prompts are not handled by the proxy credential path.

The HTTP proxy supports CONNECT and absolute-form HTTP requests. For ordinary HTTP it converts the request target to origin-form and removes `Proxy-Authorization` and `Proxy-Connection` before forwarding. It then creates an authenticated Tor SOCKS5 connection using the existing HMAC-SHA256 per-site isolation credentials. The 1VPN configuration remains a separate SOCKS5 path.

This removes the unauthenticated SOCKS endpoint from the Guest GeckoView path, but **does not by itself complete release acceptance**. JVM tests exercise missing/wrong credentials, successful credentials, per-session credential uniqueness, HTTP request rewriting, Tor-side site isolation, destination forwarding, saturation and shutdown. CI and an end-to-end test against the exact pinned GeckoView artifact are still required to establish that GeckoView issues the proxy challenge and supplies credentials as expected. Physical-device cross-app attempts remain part of Phase 2 acceptance.

See `docs/TOR_RELAY_AUTHENTICATION_DECISION.md`. Keep PR #215 unmerged until the latest CI passes and GeckoView authentication is demonstrated end-to-end.
