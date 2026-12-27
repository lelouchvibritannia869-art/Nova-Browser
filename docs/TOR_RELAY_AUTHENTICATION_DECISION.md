# Guest Tor relay authentication and isolation decision

Status: **Implementation consolidated; automated CI and emulator acceptance are required before merge. Physical-device and live-network acceptance remain separate.**

## Chosen architecture

Nova pins GeckoView `149.0.20260330092855`. Guest GeckoView traffic reaches a loopback-only HTTP proxy with Basic proxy authentication. The relay-to-Tor hop remains SOCKS5 with RFC 1929 username/password authentication. RSA is used only to bootstrap and rotate the short-lived loopback proxy credentials; it does not replace GeckoView's supported HTTP proxy-auth protocol and is not an Android-wide VPNService.

## GeckoView-to-relay boundary

- `GuestTorIsolationRelay` binds only to `127.0.0.1`.
- Each Guest relay instance obtains fresh random proxy credentials after the RSA bootstrap.
- Missing, duplicate, malformed and incorrect `Proxy-Authorization` values are rejected with HTTP 407 before a Tor connection is opened.
- Expected credential bytes are compared using `MessageDigest.isEqual`; credential backing arrays are wiped on close and replacement.
- `GeckoSession.PromptDelegate.onAuthPrompt` responds only when `AuthOptions.Flags.PROXY` is present. It supplies the per-session credentials without showing a user prompt; unrelated authentication prompts remain under GeckoView's normal handling.
- The relay supports HTTP CONNECT and absolute-form HTTP. It strips proxy-auth headers before forwarding ordinary HTTP requests and converts their request target to origin-form.
- Gecko's proxy configuration sets no bypass hosts, disables direct failover, disables DNS prefetch and TRR, and disables WebRTC paths that could bypass the HTTP proxy. The API 34 instrumentation test exercises the pinned GeckoView proxy challenge and simulates proxy loss to assert that Gecko does not connect directly to a loopback origin.

HTTP Basic uses Base64 encoding, **not encryption**. The listener must remain loopback-only and must never be exposed on LAN/Wi-Fi or a non-loopback interface. These credentials protect against unauthenticated local clients guessing the proxy secret; they do not defend against a rooted device, privileged packet capture, or compromise of Nova's own process memory.

## RSA/SHA-256 session bootstrap

- Each Guest relay instance owns an ephemeral RSA-3072 relay key pair. The client creates a separate ephemeral RSA-3072 key pair for the current Guest identity.
- The relay issues a 256-bit random, 15-second, single-use challenge bound to the SHA-256 fingerprint of the client's X.509 public key. The relay signs the canonical challenge using RSA-PSS/SHA-256.
- The client pins the relay public key obtained from the in-process relay object, verifies the relay signature, and signs the challenge transcript with its private key using RSA-PSS/SHA-256. The relay verifies the signature using the client's registered public key.
- After successful proof, the relay wraps a fresh AES-256 key to the client public key using RSA-OAEP/SHA-256 and encrypts the short-lived proxy credential payload using AES-256-GCM with the signed transcript as associated data.
- Public keys may be shared. Private keys are never transmitted or persisted. New Identity rotates the RSA key material and replaces the Basic proxy credentials; pending challenges and old credentials are invalidated.
- Android API 29 uses the `SHA256withRSA/PSS` provider name first, with `RSASSA-PSS` as a provider fallback, while retaining explicit SHA-256/MGF1-SHA-256 parameters. OAEP uses `RSA/ECB/OAEPPadding` with explicit SHA-256/MGF1-SHA-256 parameters.
- Java provider key objects cannot be guaranteed to be physically zeroized; references are released and temporary byte arrays are wiped on a best-effort basis.

This is an in-process bootstrap protecting the local relay credential handoff. It is not a certificate authority, does not defend against a rooted/compromised Nova process, and does not encrypt all browser traffic. The HTTP Basic token remains Base64-encoded on the loopback hop; HTTPS page traffic retains its normal TLS protection.

## Tor-side destination-site isolation and navigation

GeckoView's proxy API does not provide the relay with a per-request top-level-origin token. Nova therefore keys Tor SOCKS isolation to the actual proxy destination's registrable domain (eTLD+1), not the top-level page. Subdomains of one destination registrable domain share an identity; unrelated destination sites—including third-party resource hosts—receive separate identities. The SOCKS username is HMAC-SHA256(destination eTLD+1, per-Guest-session nonce); the password is that nonce. The SOCKS username/password do not encode the raw site name; the destination hostname is still sent to Tor in the SOCKS `ATYP=DOMAIN` request for remote DNS resolution. This is destination-site isolation, not top-level-site partitioning.

A navigation transaction increments the relay generation and closes old tunnels. The pending document's first proxy requests remain admissible and receive the identity derived from their actual destinations. Freezing every proxy connection until `onLocationChange` would risk deadlocking the first load: GeckoView documents that callback as occurring when a view has started loading content from the network. Requests from the old document continue to use their own destination-derived identity; they are not reassigned to the new top-level page's identity. Committing records the active page site. Cancelling invalidates the pending generation and closes tunnels opened during that transition.

## Automated coverage

- JVM tests cover missing/incorrect proxy credentials, valid CONNECT, absolute-form rewriting, credential stripping, strict Host authority and port validation, body bounds, WebSocket admission, remote-DNS hostname forwarding, destination-site isolation, concurrent connections, navigation cancellation, daemon-loss rejection and identity rotation.
- `GuestTorControlCoordinatorTest` covers successful NEWNYM/New Identity completion, silent-control failure, queued-command cancellation during shutdown and privacy-minimal snapshots.
- API 34 Android instrumentation uses the pinned GeckoView runtime to verify the 407 proxy-auth challenge and no-direct-fallback behavior after proxy loss.
- API 29 Android instrumentation validates RSA-PSS, RSA-OAEP and AES-GCM on the minimum supported Android provider.
- CodeQL, Android CI, Shared Core CI, Desktop/iOS compatibility, Phase 1–12 acceptance validation and PR-Agent review are tracked on the consolidated pull request.

Automated tests do not establish a real Tor exit IP, packet-level DNS/IPv6/UDP leak absence, live onion reachability, real circuit separation, or Android background-traffic behavior. Those require physical-device and live-network acceptance. No Tor Browser equivalence or anonymity guarantee is made.

## Merge and release boundary

The RSA authentication and Stage 1 relay-hardening changes previously tracked in PRs #225 and #226 are consolidated into the Guest Tor implementation PR to avoid shipping an intermediate relay state. Merge is gated on the final required CI checks and review status. Physical-device cross-app access, real Tor browsing, exit-IP, DNS/IPv6/WebRTC/UDP/QUIC, background traffic, process-kill/recovery and onion-service checks remain post-merge release-acceptance tasks, not claims of completion.
