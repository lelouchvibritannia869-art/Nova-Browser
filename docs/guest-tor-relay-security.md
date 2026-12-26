# Guest Tor authenticated relay security boundary

## Request path

Guest GeckoView talks only to Nova's ephemeral HTTP CONNECT listener on IPv4 loopback (`127.0.0.1`). The listener requires a per-relay, cryptographically random Basic proxy credential. A missing or invalid credential receives a `407 Proxy Authentication Required` response and the connection is closed. The local Basic proxy credentials are not forwarded to the destination or Tor, and temporary comparison buffers are zeroed after authentication. Separate HMAC-derived SOCKS isolation credentials are sent only to Tor's local SOCKS endpoint; they are never forwarded to origin servers.

The relay opens a separate loopback connection to the Tor service's SOCKS5 endpoint. It offers only RFC 1929 username/password authentication; SOCKS no-auth is never offered. The SOCKS username is an HMAC-SHA256-derived site identity and the password is a per-identity nonce. Domain destinations are encoded as SOCKS domain names so DNS resolution remains on the Tor side.

## Admission and protocol limits

- Listener binds only to `127.0.0.1` on an OS-assigned ephemeral port; it does not bind wildcard or LAN interfaces.
- Unauthenticated clients have a separate eight-connection admission budget and a 3-second header deadline. They cannot occupy authenticated tunnel slots; after the per-relay secret is validated, their pre-auth slot is released before upstream work.
- Authenticated handshake admission remains bounded; the header read has an absolute deadline, a 16 KiB header ceiling, and a 100-header ceiling.
- Tunnel count and tunnel-worker queues are bounded. Partial worker submission is accounted for so capacity permits cannot leak.
- HTTP parsing requires CRLF line endings and rejects bare CR/LF, folded headers, C0 controls/DEL, malformed request lines, duplicate Host fields, duplicate/conflicting Content-Length, all Transfer-Encoding, malformed authorities, invalid host encodings, and oversized/incomplete headers. Malformed input receives a deterministic 400 (header timeout: 408) and the client connection is closed.
- Plain HTTP is converted from absolute-form to origin-form, its Host authority is rebuilt from the parsed destination, and proxy/hop-by-hop headers (including Connection-nominated headers) are stripped. Plain HTTP connections close after one request so proxy credentials or a second request cannot be forwarded to an origin.
- WebSocket upgrade is admitted only for a strict RFC 6455 client handshake: `GET` over HTTP/1.1, one `Connection` token `Upgrade`, exactly one `Upgrade: websocket`, exactly one canonical Base64 `Sec-WebSocket-Key` decoding to 16 bytes, exactly one `Sec-WebSocket-Version: 13`, and no non-zero/duplicate Content-Length, Transfer-Encoding, or Expect. Any request expressing upgrade intent but failing this predicate is rejected with 400 before a Tor SOCKS connection is opened. The same predicate controls byte-limit selection and header rewriting.
- CONNECT requests cannot carry HTTP message-body framing. Destination hostnames are canonicalized without local DNS lookup before being sent to Tor.
- Site changes, identity rotation and relay shutdown invalidate the generation and close tracked sockets. A failed readiness check rejects new work and closes a tunnel whose pump observes it, but does not itself advance the generation; Tor-loss cleanup is handled separately. Errors do not log credentials, headers, or destinations.

## Security assumptions and non-claims

Basic proxy authentication is used only across the app-local loopback boundary, with high-entropy credentials that are regenerated for each relay instance. It is not a general-purpose remote HTTP proxy authentication scheme and must never be exposed on a wildcard/LAN address. Android app sandboxing is part of this boundary; a compromised process with same-UID access or device root can inspect process memory and is outside this relay's protection.

This relay does not establish Tor Browser equivalence. It does not prove the physical device's DNS, IPv6, UDP/QUIC, WebRTC, background traffic, process-death, or real onion-service behavior. Those require emulator/device and network-level acceptance tests. Tor readiness is an operational gate, not proof of anonymity or a guarantee that every application-layer request is leak-free.

## Navigation, framing, and readiness guarantees

- Guest top-level navigation still tracks commit/rollback to close stale sockets, but it does not select the SOCKS identity used by new requests. The relay derives the Tor isolation key from each authenticated proxy destination host (eTLD+1 for public domains; full hostname for onion services). Requests to the same destination registrable domain share one identity regardless of which top-level document initiated them. A still-live old document request to the pending destination can therefore use that destination's identity during the transition; cancellation closes transition sockets for subsequent traffic but cannot retroactively change requests already forwarded. This is destination-site isolation, not top-level-site partitioning; Gecko does not expose the per-request top-level-origin context needed for that stronger model.
- The relay uses one strict WebSocket predicate in both admission and rewriting. Invalid upgrade intent is rejected before upstream connection; non-upgrade HTTP remains subject to the declared-body byte limit. For admitted WebSockets, only the proxy-required `Host`, `Connection`, and `Upgrade` fields are regenerated; all hop-by-hop fields and every header nominated by `Connection` are removed, while unrelated end-to-end headers (including WebSocket key/version/extensions) are preserved. The tunnel pump copies post-handshake bytes opaquely without text decoding or frame rewriting.
- Plain HTTP forwarding reads at most the declared `Content-Length` bytes. Bytes coalesced after the body are never forwarded as a second request. WebSocket streams remain unbounded only after the validated WebSocket upgrade.
- Active tunnel pumps poll the Tor-ready/generation predicate on a bounded socket-read interval and close both directions when readiness is lost or the site identity changes. The poll interval is one second; the Guest Tor loss handler still closes the relay immediately when the service reports loss.
- Tor-control event IDs are retained only during an in-flight baseline refresh. Startup cancellation is checked between blocking `GETINFO` calls so an interrupted first query cannot start additional status queries. User-triggered control commands have an independent 8-second deadline; after a timeout the control channel is marked unusable and later commands fail immediately rather than queueing indefinitely.

These are source-level guarantees and JVM regression tests. They do not replace physical-device checks for GeckoView callback ordering, TorService shutdown behavior, DNS/IPv6/UDP/QUIC/WebRTC traffic, process death, or real Tor exit verification.
