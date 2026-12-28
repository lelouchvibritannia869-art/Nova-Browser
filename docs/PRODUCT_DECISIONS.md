# Nova Browser product decisions

Last audited: 2026-12-09 against `main` at `18b12f00`. Phase status distinguishes merged code, open pull requests, CI results and physical-device acceptance.

This record describes decisions reflected in the current Android source. A feature is not considered release-verified merely because its UI or source code exists.

## Product scope

- Nova is an Android-first, privacy-focused browser with early desktop and iOS shells. Android is the primary product; platform feature parity is not claimed.
- Nova keeps its own branding. Browser extensions and an extension manager are out of scope.
- User-facing controls must map to working behavior. Unsupported behavior should be disabled or explained instead of represented by an inert setting.
- Claims about privacy, security, performance, or compatibility must match the engine and platform behavior that has actually been verified.

## Engine and browsing modes

| Mode | Engine | Network route | Site-data boundary |
| --- | --- | --- | --- |
| Normal | Cefrium by default; GeckoView can be selected when 1VPN is off | Direct by default; optional 1VPN browser proxy on Cefrium | Persistent Normal profile |
| Private | GeckoView in the isolated Gecko process | Direct; does not use 1VPN or Tor | Separate ephemeral profile/context from Guest and Normal |
| Guest | GeckoView in the isolated Gecko process | Embedded Tor service; startup is verified and there is no direct fallback | Separate ephemeral profile/context from Private and Normal |

Engine changes do not transfer cookies, credentials, web storage, POST bodies, or form state. The supported Cefrium-to-Gecko handoff is limited to eligible top-level HTTP(S) GET navigation. Reverse Gecko-to-Cefrium handoff is unavailable. Shared navigation history is Nova browser metadata and does not imply shared website storage.

Find in Page runs locally through each engine’s native find facility on HTTP(S) pages. The panel provides previous/next navigation, active/total match counts, and clears highlights when dismissed. Physical-device behavior remains a release acceptance check.

Closing Private or Guest requests cleanup of its ephemeral Gecko context. GeckoView does not provide a completion callback for context cleanup, so Nova does not claim independently verified secure erasure. Normal tabs may be restored from Nova's local session metadata; Private and Guest tab descriptors are not persisted.

## Privacy and network language

- 1VPN is a browser-scoped proxy for Normal Cefrium tabs, not Android `VpnService` and not a system-wide VPN. It does not route unrelated app traffic, account sync, or all browser engine traffic. The free tier is third-party-operated and uses shared credentials embedded in Nova. Enabling it requires an explicit disclosure acknowledgement: proxy discovery exposes the user's public IP to `1vpn.org`, and the proxy can observe destination and connection metadata. Nova makes no provider no-logs or anonymity claim.
- Guest mode uses the embedded Tor service through GeckoView. This does not make Nova equivalent to Tor Browser and has not passed an anonymity audit.
- Nova Shield combines engine-specific tracking protections, secure DNS and best-effort filtering. It is not complete ad blocking and does not provide identical protections in every engine.
- Secure DNS, 1VPN and Guest Tor are separate controls with different routes and failure behavior.
- Offline capture is limited to the Cefrium Normal path and can omit dynamic, authenticated, lazy-loaded or service-worker content. Nova reports gaps and does not call a partial archive a complete copy.
- Data Saver applies in Normal Cefrium tabs. It blocks selected resource categories and tracks session and lifetime received-byte totals plus blocked-request counts for eligible network-resource completions. These totals are not measured bytes saved; GeckoView, Private/Guest and offline replay are outside this accounting, and it is not a system-wide data-usage meter.
- Privacy settings should describe an engine limitation directly. Nova does not silently switch to a less private route to preserve availability.

## Data and account handling

- Bookmarks, history, the Reading List, settings and Normal tab descriptors are local browser data. Reading List entries are Normal-mode-only and are excluded from Private/Guest sessions and cloud sync. Private and Guest browsing state is excluded from Normal persistence and cloud sync.
- The password vault is encrypted using Android Keystore-backed encryption. Manual vault sync requires a user-held recovery passphrase; the passphrase is not uploaded.
- Automatic sync is opt-in, best-effort browser-data sync. Downloads, offline archives and Private/Guest state are excluded. WorkManager scheduling is not exact.
- Email OTP and sync client code exist, but live Supabase configuration, RLS, deployed RPC behavior and SMTP delivery must be verified in the target project before account sync is treated as production-ready. Service-role and SMTP secrets must never be included in the app.
- AI provider credentials are user-supplied and encrypted locally with Android Keystore. Requests go to the selected provider. Page text is sent only after an explicit user action, is untrusted input, and may disclose page content to that provider.

## Deliberately unavailable or incomplete

- No split-view browser is present on the audited `main` source.
- There is no unified site-permission manager or complete permission-revocation surface across engines.
- Arbitrary user wallpaper is not supported; the start page exposes built-in appearance choices.
- GeckoView offline capture and reverse engine handoff are not implemented.
- Android-wide VPN routing, complete per-site privacy parity, complete ad blocking and Tor Browser equivalence are not product claims.
- Provider/model availability and premium restrictions are determined by the selected provider and user credentials; Nova must not claim a model works without a real provider response.

## Release decisions

Automated CI is necessary but does not replace physical-device testing. Production acceptance still requires Android 10+ installation, low-memory testing, engine/profile isolation, Guest Tor fail-closed checks, permissions, downloads, Autofill, media/PiP, offline behavior, SMTP/OTP, two-device sync and signed release verification. Record unavailable services as blockers rather than simulating them.
