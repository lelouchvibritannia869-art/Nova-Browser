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

Guest GeckoView traffic is routed through `GuestTorIsolationRelay`, an HTTP proxy bound only to loopback. Gecko receives a 407 Basic proxy challenge and `GeckoSession.PromptDelegate.onAuthPrompt` supplies the relay's random per-session credentials only for proxy-auth prompts. The relay rejects missing, duplicate, malformed and incorrect credentials using a constant-time comparison. It supports HTTP CONNECT and absolute-form HTTP requests; proxy credentials are stripped before ordinary HTTP requests are forwarded. GeckoView's proxy API does not provide the relay with a per-request top-level-origin token, so circuit isolation is explicitly keyed to the actual proxy destination's registrable domain (eTLD+1), not the top-level page. The relay derives a pseudonymous Tor SOCKS username with HMAC-SHA256(destination eTLD+1, per-Guest-session nonce) and uses the nonce as the password, so the SOCKS username does not expose the raw site name; the destination hostname is still sent to the local Tor daemon as a SOCKS domain address for remote DNS resolution. Subdomains of one destination registrable domain share an isolation identity; unrelated destination sites—including third-party resource hosts—receive separate identities. The relay forwards hostname requests unchanged to Tor as SOCKS domain addresses for remote DNS resolution. This is destination-site isolation, not top-level-site partitioning: requests to the same destination registrable domain share an identity regardless of which top-level document initiated them. During a pending navigation, a request from the still-live old document to the same destination can therefore share the destination's identity. Cancelling the navigation restores the prior active-site state and closes transition sockets for subsequent traffic, but cannot retroactively change requests already forwarded. GeckoView's proxy callback does not expose the per-request top-level-origin token needed to distinguish those initiators.

Handshake and tunnel-pump work use separate bounded executors. The active-tunnel semaphore caps concurrent tunnels at 12, while the tunnel executor has 24 core/max pump workers for the two directions of each admitted tunnel and a bounded 24-task defensive queue. The active-tunnel cap therefore keeps normal admitted work within the 24 pump workers; saturation or executor rejection fails closed. Both CONNECT forwarding pumps are admitted first but remain gated until the success response is written and flushed. If writing the response fails, the gate aborts both pumps and their reservation is released. Site changes, identity rotation, Tor loss and activity teardown invalidate the relay generation and close active sockets. Old-generation connections cannot be forwarded after a switch. The controller now requires successful Tor SOCKS username/password negotiation before marking Guest ready. Guardian Project's bundled `TorService` generates `SOCKSPort auto` without `NoIsolateSOCKSAuth`; Tor's documented `IsolateSOCKSAuth` default is enabled and Nova does not override it. The effective daemon configuration still needs ControlPort introspection and physical-device verification.

## Local relay exposure

The relay requires per-session proxy credentials. It admits at most 8 concurrent unauthenticated loopback clients into a separate pre-authentication pool; each must provide its HTTP proxy headers within a 3-second deadline. A valid credential releases the pre-auth slot before the Tor tunnel is established, while excess idle clients are rejected. This supports normal parallel browser fetches without allowing local apps to occupy an unbounded number of handshake slots; it does not eliminate short-lived local denial-of-service attempts.

## Limitations and remaining work

- Protection applies to Guest GeckoView traffic only. App-level services, OS traffic, and engine updates are out of scope.
- Tor Control Protocol initialization and aggregate circuit/stream/relay status queries are implemented through TorService’s authenticated shared connection. Effective SOCKS isolation configuration and physical-device behavior still require verification.
- Device-level DNS/WebRTC/anonymity verification is not yet completed.
- Source-level checks confirm the intended fail-closed design; they do not substitute for physical-device testing.


## Local relay authentication — Phase 1 implementation

The former unauthenticated local SOCKS listener has been replaced by an authenticated HTTP proxy. It binds only to loopback, issues a 407 Basic proxy-auth challenge, and accepts a request only when the per-Guest-session credentials match. Credentials are generated from the cryptographic random source, never written to logs, compared with `MessageDigest.isEqual`, and invalidated/zeroed when the relay closes. GeckoView's `PromptDelegate` answers only prompts carrying the `AuthOptions.Flags.PROXY` flag; website-origin authentication prompts are not handled by the proxy credential path.

The HTTP proxy supports CONNECT and absolute-form HTTP requests. For ordinary HTTP it converts the request target to origin-form and removes `Proxy-Authorization` and `Proxy-Connection` before forwarding. HTTP/1.1 requests require exactly one Host header matching the parsed request-target authority; contradictory or missing Host values are rejected before opening Tor. WebSocket tunnelling is admitted only for GET over HTTP/1.1 with a single `Upgrade: websocket` field and a matching Connection upgrade token. It then creates an authenticated Tor SOCKS5 connection using the existing HMAC-SHA256 per-site isolation credentials. The 1VPN configuration remains a separate SOCKS5 path.

This removes the unauthenticated SOCKS endpoint from the Guest GeckoView path, but **does not by itself complete release acceptance**. JVM tests exercise missing/wrong credentials, successful credentials, per-session credential uniqueness, HTTP request rewriting, Tor-side site isolation, destination forwarding, saturation and shutdown. API 34 instrumentation has verified the pinned GeckoView artifact's proxy challenge path and no-direct-fallback behavior. Physical-device cross-app attempts remain part of Phase 2 acceptance.

See `docs/TOR_RELAY_AUTHENTICATION_DECISION.md`. Physical-device cross-app attempts remain a separate release-acceptance gate; do not claim device acceptance until those tests are performed. JVM and emulator evidence does not complete that gate.


## RSA/SHA-256 Guest relay bootstrap

Before the loopback HTTP proxy starts listening, GuestTorIsolationRelay performs an in-process RSA challenge-response with GuestTorRsaRelayAuthenticator and a one-use GuestTorRsaClientSession. Both sides use ephemeral RSA-3072 key pairs. The relay signs a nonce/session/client-key-fingerprint transcript with RSA-PSS/SHA-256; the client verifies the relay signature and signs the transcript; the relay verifies the client's proof. Challenges expire after 15 seconds and are consumed on the first completion attempt.

After proof, the relay wraps a fresh AES-256 key to the client public key with RSA-OAEP/SHA-256 and encrypts the temporary proxy credentials with AES-256-GCM using the signed transcript as associated data. The client private key is required to unwrap the AES key and read the credentials. GeckoView still uses its supported Basic proxy-auth prompt with the resulting short-lived credentials; RSA is not a custom GeckoView proxy protocol. New Identity rotates the relay and client RSA key pairs, replaces proxy credentials, and closes old relay streams. Public keys are shareable; private keys are not sent or persisted. This bootstrap protects only the in-process local credential handoff, not all browser traffic or a rooted/compromised Nova process. Physical-device verification remains outstanding.


## Committed-site admission invariant

Guest relay admission requires either a committed site or an explicitly pending top-level navigation, and Tor readiness must remain verified. Beginning navigation increments the relay generation and closes old tunnels, but admits the pending document's first proxy requests; freezing all proxy admission until `onLocationChange` would deadlock the initial load because GeckoView reports that callback only after it starts loading network content. Every request receives a stable destination eTLD+1 isolation identity, independent of the top-level page. Requests from different top-level documents to the same destination registrable domain therefore share that destination's SOCKS identity, including an old-document request to the pending destination during a navigation transition. Cancelling the navigation restores prior active-site state and closes transition sockets for subsequent traffic; it cannot retroactively change requests already forwarded. This is destination-site isolation, not top-level-site partitioning. Committing records the active page site. Cancelling a pending navigation increments the generation and closes every tunnel opened during that pending transition. New Identity revokes and wipes the old proxy credentials before attempting RSA key rotation; if the replacement handshake fails, no valid credentials remain and traffic fails closed.


## Stage 1, Step 6 — resource-exhaustion limits

The relay uses a conservative Android-oriented budget: 4 handshake workers with a 16-entry queue, 8 pre-authentication admissions, and at most 12 active tunnels (24 directional pump workers). Tunnel pump tasks use a bounded queue; excess work is rejected with a closed connection or 503 rather than creating threads. HTTP headers remain capped at 16 KiB/100 fields, declared ordinary HTTP request bodies are capped at 32 MiB and streamed through a fixed 16 KiB copy buffer, and WebSocket payloads are streamed without whole-message buffering. Tor connection establishment is capped at 5 seconds, SOCKS handshake reads at 5 seconds, unauthenticated header reads at an absolute 3-second deadline, and blocked tunnel writes are interrupted by a single shared 10-second watchdog. Read polling checks Tor readiness and generation changes. Shutdown closes tracked sockets, releases idempotent tunnel reservations—including reservations belonging to queued pump tasks—and stops the bounded executors/watchdog. These source-level limits do not replace physical-device load testing.


## Stage 2, Step 7 — startup and cancellation hardening

Each Guest Tor startup receives a binding generation and a terminal attempt result (RUNNING, READY, CANCELLED, or FAILED). The controller owns its cancellable bootstrap/verification FutureTask; stop and service disconnection cancel and interrupt it. Every callback and each blocking-probe boundary checks both attempt and binding generation before publishing state. A cancelled or failed attempt cannot be promoted to READY by a late callback. Startup failure tears down the failed binding and resets the controller for an explicit retry with a new generation. Repeated start requests are ignored while an attempt is already active. Initial aggregate GETINFO snapshots are deferred off the startup critical path; readiness still requires service bootstrap, the authenticated control connection, SOCKS username/password capability, and a verified Tor exit. No direct-network fallback is introduced. A control-channel failure before readiness tears down startup and keeps Guest browsing blocked. After readiness, a failed status/control channel disables circuit-management controls but does not by itself tear down the independently verified SOCKS data plane; TorService lifecycle signals and relay readiness checks remain responsible for detecting daemon loss.


## Stage 2, Step 8 — control connection and bounded service shutdown

- Tor control operations use a serialized command worker with an eight-second deadline; startup uses a separate ten-second deadline. A timed-out or failed command poisons the shared control channel so later commands fail closed.
- A control read failure is surfaced to the owning Guest Tor controller. The controller invalidates the active generation, cancels startup work, removes callbacks, unbinds and stops TorService, and reports Tor loss instead of silently publishing an empty status snapshot.
- Coordinator shutdown is non-blocking: it marks the coordinator closed, invalidates event callbacks, interrupts owned workers, cancels queued commands and clears snapshots. It does not acquire jtorctl's shared parser lock or attempt to close TorService-owned streams.
- TorService remains the sole owner of the control socket. The controller stops that service immediately after coordinator cancellation; TorService then closes the underlying socket and releases any blocked parser read. No second control socket or direct-network fallback is introduced.
- Service disconnection, binding death, null binding and terminal status broadcasts all invalidate the current generation. Late startup results and command callbacks cannot restore readiness after shutdown.
- Automated tests cover silent reads, startup cancellation, concurrent close, command timeout, unexpected connection failure, callback completion and worker cleanup. Physical-device shutdown and leak acceptance remain excluded from this software-only step.

## Stage 3, Step 13 — bounded tunnel transfer behavior

Guest Tor tunnel forwarding uses two bounded, independent socket-pump workers per admitted tunnel. Each pump copies through a fixed 16 KiB buffer; it does not accumulate an unbounded in-memory stream. The active tunnel budget remains 12, the pump executor is bounded to 24 workers plus a bounded queue, and each tunnel owns one idempotent permit-release callback. If either pump cannot be submitted, the pair is closed and the unscheduled direction is accounted for so the permit is not stranded.

Socket reads use a one-second polling timeout so generation changes and relay shutdown are observed without treating an otherwise idle tunnel as failed. A scheduled ten-second write deadline closes both endpoints if a peer stops consuming data and a blocking socket write cannot make progress. Successful EOF half-closes the opposite socket's output, allowing the reverse direction to finish; reset, cancellation, stale generation, or relay shutdown closes the pair. Plain HTTP exchanges are bounded to the declared body length and never forward a second request from a reused proxy connection. CONNECT/WebSocket streams remain bidirectional and are bounded by tunnel admission and lifecycle deadlines rather than an arbitrary response-size cap.

Regression coverage includes fragmented writes/reads and byte-for-byte echo integrity, client half-close, unexpected upstream EOF/reset, client disconnect, stalled upstream write deadline, idle read polling, relay cancellation, excess/pipelined data rejection, and deterministic permit/worker cleanup. JVM tests do not establish physical Android-device acceptance.

## Stage 3, Step 14 — proxy credential and destination policy

The browser-facing Basic `Proxy-Authorization` header is required exactly once, validated in constant time, then removed from the in-memory request before later routing/rewrite work. It is never copied into an origin HTTP request; CONNECT request headers are not forwarded to the destination. Diagnostic stringification of `GuestTorProxyCredentials` is redacted, and parsing, authentication, SOCKS and tunnel failures use generic messages that do not include supplied credentials, request headers, or destination values. Relay close and identity rotation zero the relay-owned mutable credential arrays, remove credentials from the active relay, close existing sockets, and make previously issued values unusable against that relay. Strings already copied by a caller cannot be erased by the relay; their authority is revoked server-side when the relay generation ends.

All HTTP absolute-form, CONNECT and SOCKS5 destination construction passes through `GuestTorDestinationPolicy`. It rejects malformed and ambiguous numeric forms, malformed IDNs, localhost/local-domain names, unspecified and loopback literals, RFC1918 private IPv4, IPv4 link-local, shared CGNAT IPv4, multicast IPv4, IPv4-mapped/compatible IPv6 after normalization when the embedded IPv4 is non-public, IPv6 unspecified/loopback, unique-local, link-local, site-local and multicast addresses. IPv4-mapped public literals are normalized to canonical IPv4 before SOCKS encoding. The policy does not block ordinary public destinations or documentation-only addresses used in tests.

Hostnames are canonicalized to lowercase IDNA A-labels but are never passed to the device resolver. They are encoded as SOCKS5 `ATYP=DOMAIN` so Tor performs remote DNS resolution. Numeric public IPv4/IPv6 literals are encoded as their binary SOCKS address types. No local DNS fallback is permitted. The policy intentionally does not locally resolve hostnames to guess their eventual IP address; doing so would violate the remote-DNS invariant and introduce a DNS leak. Special-use local hostnames are rejected by suffix/name policy, while arbitrary public hostnames remain usable through Tor.

Regression coverage checks loopback, unspecified, private, link-local, shared, multicast, mapped/compatible IPv6, malformed IPv4/IPv6 and hostname forms; validates both HTTP and CONNECT rejection before any Tor SOCKS request; confirms public mapped IPv4 normalization and domain-name SOCKS encoding; and verifies proxy-auth redaction, stripping and relay-lifecycle revocation.


## Delivery verification boundary — 2026-12-26

The consolidated implementation reviewed for this checkpoint is PR #215 at `c873c5c13befd516181493f377660e6adc48ddc9`. Source and automated JVM tests support the following implementation-level statements: Guest-only routing policy; fail-closed readiness transitions; loopback listener with ephemeral port; mandatory per-relay proxy authentication; strict HTTP/CONNECT and WebSocket admission; SOCKS5 username/password negotiation with hostname forwarding as SOCKS `ATYP=DOMAIN`; bounded worker/tunnel resources; credential redaction and relay-lifecycle revocation; and cross-mode policy regressions.

The JVM suite passed 506 tests (0 failures/errors/skips), including 180 Guest Tor/network-isolation tests. Kotlin analysis, CodeQL workflow, structure, Rust and web checks passed. Debug and release APK builds plus the 250 MB budget check passed. API 34 instrumentation was still running and API 29 RSA compatibility was pending at the checkpoint; platform matrix jobs were partly queued.

External review status is not fully closed: Qodo PR-Agent ran successfully on this head; CodeRabbit's current-head check was skipped; Greptile could not access the repository on the SCM. SonarQube was skipped due missing `SONAR_TOKEN`, `SONAR_PROJECT_KEY`, and `SONAR_ORGANIZATION`; Semgrep scan tools were unavailable under the connected organization's plan.

**Navigation limitation:** the relay isolates by destination-site eTLD+1. GeckoView's proxy callback does not expose a per-request top-level origin, so this is not top-level-site partitioning.

**Not established by these tests:** physical-device packet behavior, DNS/WebRTC/IPv6/UDP/QUIC leak resistance under real device conditions, background traffic, abnormal process-death cleanup, or anonymity. Those remain pending. Nova is not Tor Browser-equivalent and the Guest route is not Android-wide VPN protection.
