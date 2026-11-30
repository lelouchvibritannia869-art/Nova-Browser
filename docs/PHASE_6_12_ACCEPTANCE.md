# Phase 6–12 release acceptance and owner setup

This guide separates implementation already present in the repository from external setup and real-device acceptance. A green build alone does not certify every browser feature.

## Phase 6 — account and encrypted sync

- Email OTP uses Supabase Auth. The app currently performs explicit, user-triggered encrypted backup/restore; it does not silently sync in the background.
- Browser state and the password vault are encrypted client-side using the user-held recovery passphrase before upload. The passphrase is not uploaded. A different device must use the same recovery passphrase to restore.
- Uploads use an optimistic-concurrency timestamp. If another device has changed the cloud snapshot, Nova asks the user to choose upload or restore instead of silently overwriting it.
- `supabase/migrations/20261130120000_nova_encrypted_sync.sql` records the RLS-protected tables, per-user policies, monotonic update triggers and authenticated upload RPC. Apply it to a fresh Supabase project with the Supabase CLI or SQL editor; the connected project was inspected and already contains the matching sync tables/RPC.

### Configure email OTP delivery

The connected Supabase Auth configuration currently has Email enabled and a six-digit, ten-minute OTP template, but the SMTP host is still a placeholder. Until a real provider is configured, email delivery is not accepted.

1. Open Supabase Dashboard → Authentication → SMTP Settings.
2. For Gmail SMTP, set host `smtp.gmail.com`, port `465` (SSL), username to the sending Gmail address, and password to a Google App Password (not the normal Google account password).
3. Set the sender email to that same verified Gmail address and sender name to `Nova Browser`.
4. Save, then request an OTP from the app and verify that it arrives and can be used before expiry.
5. Keep the SMTP password in Supabase's secret field only. Do not commit it to Git or put it in app source. The repository's `GMAIL_APP_PASSWORD` Actions secret is for the backup workflow and is not automatically connected to Supabase Auth.

## Phase 7 — Nova Shield

The app exposes tracker protection, Global Privacy Control, fingerprinting-reduction preferences and secure DNS settings. GeckoView uses its native tracking protection. Cefrium's protections are best-effort and not feature-equivalent. The current implementation does not claim a comprehensive ad-blocking guarantee, a `Sec-GPC` header on every request, or VPN/Tor protection. Those remain explicit limitations until implemented and tested per engine.

## Phase 8 — engine handling

Normal tabs use Cefrium; Private and Guest tabs use isolated GeckoView sessions. Cefrium-to-Gecko handoff is restricted to a validated HTTP(S) GET and includes rollback if Gecko cannot be created. POST bodies and form state are never transferred. Reverse Gecko-to-Cefrium handoff is not implemented.

## Phase 9 — offline and Data Saver

Offline capture stores successful resources observed during a Cefrium page load. Partial HTTP 206 responses are excluded because the current archive format cannot faithfully replay them without range metadata; HEAD replays have no response body. Capture limits, lazy/dynamic resources, service workers, POST-authenticated pages and GeckoView pages mean an archive is not guaranteed to be a complete copy of every website. Data Saver is engine-specific; verify byte counts and blocked-resource counters on-device.

## Phase 10 — media and PiP

The engines keep their sessions alive while PiP is active and stop inactive polling after PiP ends. Cefrium media detection uses page JavaScript polling and can miss media hidden in cross-origin frames. Validate real playback, backgrounding, PiP entry/exit and return-to-tab on a physical Android device.

## Phase 11 — desktop and iOS

The repository includes Qt desktop build/package jobs for Linux and Windows, a macOS desktop/iOS Simulator job, and an iOS SwiftUI/WKWebView starter. The iOS result is a Simulator build, not a signed App Store IPA. Desktop and iOS are not claimed to have full Android feature parity.

## Phase 12 — release and acceptance

- Android CI runs unit tests, offline/sync/history instrumentation tests, ABI-split debug/release builds and enforces a 250 MiB per-APK ceiling.
- CodeQL, shared Rust/web/structure tests and desktop/iOS CI run on pull requests.
- BrowserStack acceptance is manual and requires repository Actions secrets `BROWSERSTACK_USERNAME` and `BROWSERSTACK_ACCESS_KEY`. Dispatch **Android CI** on `main`, selecting the exact device and Android version.
- Signed Android release requires `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEY_ALIAS`, `ANDROID_KEYSTORE_PASSWORD` and `ANDROID_KEY_PASSWORD`. Without them the workflow can produce only an unsigned release artifact.

### Final physical-device checklist

- Install the arm64 APK on the target Android phone; verify cold start, search, normal/private/guest tabs, engine selection, downloads and tab restoration.
- Test Shield and secure DNS in both engines, including fallback/strict resolver behavior.
- Save an offline page, enable airplane mode, and verify saved resources, missing-resource messages and capture-gap reporting.
- Test video playback, PiP entry/exit, audio continuity and process recovery.
- Sign in with email OTP, create an encrypted backup, restore on a second device using the same recovery passphrase, and test a concurrent-update conflict.
- Confirm no browsing state from Private/Guest sessions is uploaded.

Do not mark the release accepted until the SMTP, BrowserStack, signing and physical-device checks above have been completed.
