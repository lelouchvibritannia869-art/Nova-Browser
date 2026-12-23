# Guest Tor relay client authentication decision

Status: **not implemented; release-blocking compatibility work remains**.

## Confirmed repository facts

- Nova pins GeckoView `149.0.20260330092855`.
- `GeckoTorRuntimeConfig.yaml()` currently configures a loopback SOCKS5 proxy.
- `GuestTorIsolationRelay` accepts SOCKS5 `NO AUTHENTICATION REQUIRED` from its local client, then authenticates to Tor's upstream SOCKS endpoint with RFC 1929 credentials.
- The relay's HMAC-SHA256-derived per-site upstream credentials do not authenticate the local GeckoView-to-relay connection.
- Binding a TCP listener to loopback is not a same-UID access-control mechanism on Android.

## GeckoView compatibility finding

Mozilla Bug 122752 (SOCKS5 username/password authentication) remains assigned. The latest Bugzilla update says the patch was submitted for review; it does not establish that the feature is present in Nova's pinned GeckoView artifact. Therefore Nova must not add guessed `network.proxy.socks_username` / `network.proxy.socks_password` preferences and claim that they authenticate GeckoView.

GeckoView exposes `GeckoSession.PromptDelegate.onAuthPrompt` and identifies proxy-auth prompts. This makes an authenticated HTTP proxy / HTTP CONNECT front-end a candidate worth prototyping, while keeping Tor's upstream connection SOCKS5. It is **not yet an accepted design**: verify that the pinned artifact supports the needed HTTP proxy preferences, sends a proxy-auth challenge to the delegate, and can supply per-session credentials without user interaction. Verify the process/UID that opens the proxy socket as well.

## Required implementation contract

1. The local relay must reject every request that does not authenticate; never negotiate SOCKS5 no-auth.
2. Credentials must be generated from a cryptographically secure random source per Guest session, scoped to that session, kept out of logs, and invalidated on shutdown/recovery.
3. Use a constant-time credential comparison and bounded parsing/timeouts/worker pools.
4. Keep the Tor upstream SOCKS5 username/password isolation (HMAC-SHA256 site key + session nonce); do not confuse it with local-client authentication.
5. Preserve fail-closed routing, remote DNS through Tor, site-generation invalidation, UDP/BIND rejection, and identity rotation.
6. Do not expose a second unauthenticated TCP bridge. Do not use a guessed Gecko preference as evidence of authentication.
7. Add tests for missing/wrong credentials, successful GeckoView authentication, another app without credentials, session rotation, shutdown, saturation, and no direct fallback.

## Release gate

PR #215 must remain unmerged until the chosen front-end is demonstrated end-to-end with the exact pinned GeckoView artifact and the cross-app unauthenticated-client regression is covered. The HTTP CONNECT path is a candidate, not a completed mitigation. CI, independent review and physical-device acceptance remain separate gates.
