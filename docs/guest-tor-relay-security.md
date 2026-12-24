# Guest Tor authenticated relay security boundary

## Request path

Guest GeckoView talks only to Nova's ephemeral HTTP CONNECT listener on IPv4 loopback (`127.0.0.1`). The listener requires a per-relay, cryptographically random Basic proxy credential. A missing or invalid credential receives a `407 Proxy Authentication Required` response and the connection is closed. Credentials are not forwarded to the destination or Tor and temporary comparison buffers are zeroed after authentication.

The relay opens a separate loopback connection to the Tor service's SOCKS5 endpoint. It offers only RFC 1929 username/password authentication; SOCKS no-auth is never offered. The SOCKS username is an HMAC-SHA256-derived site identity and the password is a per-identity nonce. Domain destinations are encoded as SOCKS domain names so DNS resolution remains on the Tor side.

## Admission and protocol limits

- Listener binds only to `127.0.0.1` on an OS-assigned ephemeral port; it does not bind wildcard or LAN interfaces.
- Active plus queued handshake admission is bounded; the header read has an absolute deadline, a 16 KiB header ceiling, and a 100-header ceiling.
- Tunnel count and tunnel-worker queues are bounded. Partial worker submission is accounted for so capacity permits cannot leak.
- HTTP parsing rejects folded headers, control characters, duplicate Host fields, ambiguous Content-Length, Transfer-Encoding, malformed authorities, and invalid numeric hosts.
- Plain HTTP is converted from absolute-form to origin-form, its Host authority is rebuilt from the parsed destination, and proxy/hop-by-hop headers (including Connection-nominated headers) are stripped. Plain HTTP connections close after one request so proxy credentials or a second request cannot be forwarded to an origin.
- WebSocket upgrade is retained only for the recognized `Connection: Upgrade` plus `Upgrade: websocket` case; its data stream is not constrained by the initial request's zero-length body framing.
- CONNECT requests cannot carry HTTP message-body framing. Destination hostnames are canonicalized without local DNS lookup before being sent to Tor.
- Site changes, identity rotation, relay shutdown, or failed readiness checks invalidate the generation and close tracked sockets. Errors do not log credentials, headers, or destinations.

## Security assumptions and non-claims

Basic proxy authentication is used only across the app-local loopback boundary, with high-entropy credentials that are regenerated for each relay instance. It is not a general-purpose remote HTTP proxy authentication scheme and must never be exposed on a wildcard/LAN address. Android app sandboxing is part of this boundary; a compromised process with same-UID access or device root can inspect process memory and is outside this relay's protection.

This relay does not establish Tor Browser equivalence. It does not prove the physical device's DNS, IPv6, UDP/QUIC, WebRTC, background traffic, process-death, or real onion-service behavior. Those require emulator/device and network-level acceptance tests. Tor readiness is an operational gate, not proof of anonymity or a guarantee that every application-layer request is leak-free.
