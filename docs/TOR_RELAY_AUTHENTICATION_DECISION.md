# Guest Tor relay client authentication decision

Status: **Phase 1 implementation committed; proxy-auth test passes in CI; real Tor browsing and device checks pending**.

## Chosen architecture

Nova pins GeckoView `149.0.20260330092855`. The Guest GeckoView-to-relay hop now uses a loopback HTTP proxy with Basic proxy authentication. The relay-to-Tor hop remains SOCKS5 with RFC 1929 authentication and the existing HMAC-SHA256 per-site isolation credentials. This avoids depending on GeckoView SOCKS5 username/password support and does not add Android-specific Unix-domain socket integration or Android-wide VPNService.

## Implementation

- `GuestTorIsolationRelay` now speaks HTTP proxy protocol rather than accepting local SOCKS5 no-auth clients.
- Each Guest relay instance generates independent username and password values using the existing `SecureRandom` token generator (256 bits per value).
- Missing, duplicate, malformed and incorrect `Proxy-Authorization` values are rejected with HTTP 407 before a Tor connection is opened.
- The expected credential bytes are compared using `MessageDigest.isEqual`.
- Credentials are exposed only while the relay is running and their backing byte arrays are zeroed on close.

## Transport boundary

HTTP Basic uses Base64 encoding, **not encryption**. This design is strictly for the loopback listener bound to `127.0.0.1`; it must never be exposed on LAN/Wi-Fi or a non-loopback interface. The 256-bit random username and password protect against unauthenticated local clients guessing the proxy secret, but this is not a defense against a rooted device, a privileged packet-capture process, or compromise of Nova's own process memory. Phase 2 must test the cross-app boundary on physical Android builds and retain this limitation in the threat model.
- GeckoView's `GeckoSession.PromptDelegate.onAuthPrompt` responds only when `AuthOptions.Flags.PROXY` is present; it supplies the per-session credentials without showing a user prompt. Other authentication prompts are left to GeckoView's normal handling.
- The relay supports HTTP CONNECT and absolute-form HTTP requests. It strips proxy-auth headers before forwarding ordinary HTTP requests and converts their request target to origin-form.
- The relay then opens the existing Tor SOCKS5 connection, forwards domain destinations without local DNS lookup and derives the Tor username from the active eTLD+1 and session nonce.
- The 1VPN SOCKS5 runtime configuration is unchanged.

Mozilla's GeckoView API has a dedicated `AuthOptions.Flags.PROXY` flag (present in the GeckoView 143 API snapshot and current API documentation), plus `AuthPrompt.confirm(username, password)`. Nova's pinned 149 release is newer than that API snapshot. CI compilation and an actual proxy challenge against the pinned artifact are still required; source documentation alone does not prove the full runtime handshake.

## Automated coverage added

- Missing credentials and incorrect credentials receive 407 and do not reach Tor.
- Valid session credentials permit CONNECT.
- Different relay instances receive different session credentials; closing a relay makes its credentials unavailable.
- Ordinary HTTP absolute-form requests are rewritten to origin-form, with proxy-auth headers removed.
- Tor-side HMAC site isolation, identity rotation, site-switch teardown, remote DNS forwarding, IPv4/IPv6, 24-tunnel capacity and overflow rejection remain covered.

## GeckoView integration test added

`app/src/androidTest/java/com/nova/browser/engine/GuestTorGeckoProxyAuthInstrumentedTest.kt` starts the pinned GeckoView runtime with the HTTP proxy config, sends a real 407 Basic challenge from a loopback fake proxy, requires `AuthOptions.Flags.PROXY`, and verifies that Gecko retries with the exact session credential token. This test passed in Android CI on commit 121df58.

## Remaining Phase 1 verification

1. Pass Android CI (Kotlin/static analysis, JVM tests, ABI debug/release builds and emulator instrumentation).
2. Confirm the instrumentation test passes against the exact pinned GeckoView 149 artifact.
3. Confirm Guest HTTP and HTTPS navigation work through the proxy without direct fallback.

## Phase 2 release gate

Physical-device tests must confirm an unrelated Android app cannot authenticate to the loopback relay, and that shutdown/recovery invalidates stale sessions. Complete independent security reviews and the remaining DNS/IPv6/WebRTC/UDP/QUIC/background-traffic/onion-service acceptance. Keep PR #215 unmerged until these gates pass.

## Merge decision (2026-12-24)

The repository owner chose to merge PR #215 before physical-device testing. This overrides the merge gate above and in `TOR_SECURITY_ARCHITECTURE.md`. It is not release approval: real Tor browsing, leak behavior and cross-app access remain unverified on a device.


## Phase 2 — RSA/SHA-256 session bootstrap

The loopback HTTP proxy continues to use GeckoView's supported Basic proxy-auth callback. RSA runs before the listener is exposed and again when New Identity rotates credentials; it is not inserted into GeckoView's HTTP proxy protocol.

- Each Guest relay instance owns an ephemeral RSA-3072 relay key pair. The client creates a separate ephemeral RSA-3072 key pair for the current Guest identity.
- The relay issues a 256-bit random, 15-second, single-use challenge bound to the SHA-256 fingerprint of the client's X.509 public key. The relay signs the canonical challenge using RSA-PSS/SHA-256.
- The client pins the relay public key obtained from the in-process relay object, verifies the relay signature, and signs the challenge transcript with its private key using RSA-PSS/SHA-256. The relay verifies the signature using the client's registered public key.
- After successful proof, the relay wraps a fresh AES-256 key to the client public key using RSA-OAEP/SHA-256 and encrypts the short-lived proxy credential payload using AES-256-GCM with the signed transcript as associated data. Only the matching client private key can unwrap and read that payload.
- Public keys may be shared. Private keys are never transmitted or persisted. New Identity rotates both RSA key pairs and replaces the Basic proxy credentials.
- The client private-key reference is dropped after bootstrap. Java provider key objects cannot be guaranteed to be physically zeroized; references are released and temporary byte arrays are wiped on a best-effort basis.

This is an in-process bootstrap protecting the local relay credential handoff. It is not a certificate authority, does not defend against a rooted/compromised Nova process, and does not encrypt all browser traffic. The HTTP Basic token remains Base64-encoded on the loopback hop; HTTPS page traffic retains its normal TLS protection. Tor SOCKS HMAC-SHA256 per-site isolation remains unchanged.

Automated coverage exercises valid proof, public-key-only rejection, expiry, replay, wrong-private-key decryption, ciphertext tampering, relay-key rotation and New Identity credential invalidation. Android CI must validate cryptographic-provider compatibility on the project's minSdk 29 runtime. Physical-device cross-app and leak acceptance remain separate.


## Navigation admission invariant

A top-level navigation freezes new proxy admission until Gecko commits or cancels it. During the pending interval, neither requests from the previous document nor requests for the destination are allowed to open Tor streams. On commit, the destination becomes the active isolation site; on cancellation, the prior site is restored. All third-party resource requests use the committed top-level site's Tor isolation credentials rather than each resource hostname. This prevents a stale document from inheriting a destination site's identity and prevents a destination from opening streams before its navigation commits.
