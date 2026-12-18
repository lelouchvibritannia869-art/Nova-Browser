# Nova Browser — Phase 6–12 release acceptance

This checklist separates implemented source from external configuration and real-device acceptance. Passing CI does not certify every browser behavior.

Last audited: 2026-12-18 against `main` at `18b12f0`; PR #122 adds Phase 4–6 regression coverage and the Supabase sync migration.

## Phase 6 — account and encrypted sync

- Supabase email OTP and client-side encrypted sync are implemented.
- Manual sync can include bookmarks, history, normal tabs, settings and the unlocked password vault. The recovery passphrase is user-held and is never uploaded.
- Opt-in background sync runs approximately every six hours when Android WorkManager has network/battery opportunity. It updates browser ciphertext only and preserves the encrypted password-vault payload; password-vault changes still require manual sync.
- Private/Guest browsing state, downloads and offline archives are not uploaded.
- The reconciliation migration `supabase/migrations/20261218112639_nova_sync_state.sql` was applied to the restored project as version `20261218112639`. The live `nova_sync_state` table has RLS enabled with owner-scoped SELECT/INSERT/UPDATE/DELETE policies, a monotonic timestamp trigger, and a SECURITY INVOKER `nova_upload_sync_bundle` RPC with bundle-format validation, row locking and optimistic concurrency. Function grants and hardened search path were verified.
- Supabase security, performance and health advisors returned no findings after migration. Real-inbox OTP delivery and two-device restore/conflict behavior still need end-to-end acceptance; SMTP settings were not changed. Never put SMTP credentials in app source or Git.

## Phase 7 — Nova Shield

- GeckoView uses native tracking protection; Nova exposes GPC/fingerprinting preferences and secure DNS. Cefrium protections are best-effort and not engine-equivalent.
- 1VPN is a browser-scoped HTTPS proxy for regular Cefrium tabs, not Android-wide VPNService. Guest mode uses the embedded TorService SOCKS route after a TLS-validated Tor exit check; Private Gecko sessions remain direct. This does not guarantee system-wide DNS/WebRTC or complete per-site privacy parity. Secure DNS is a separate feature.

## Phase 8 — engine handling

- Normal tabs use Cefrium by default. Private and Guest sessions use GeckoView in a dedicated process with separate ephemeral profiles. Private is direct; Guest requires the embedded Tor route and never falls back to direct networking. Downloads from the isolated browser UI are disabled. Find in Page uses the native facilities in both engines and stays within the active tab.
- Cefrium-to-Gecko fallback is limited to validated HTTP(S) GET navigation and rolls back if Gecko cannot start. POST bodies and form state are not transferred.
- Reverse Gecko-to-Cefrium handoff is not implemented.

## Phase 9 — offline and Data Saver

- Offline capture is currently limited to Cefrium Normal tabs and resources observed during a page reload/capture window.
- HTTP 206 partial responses are excluded; HEAD replay has no response body. SHA-256 archive verification is cached only while the archive file stamp remains unchanged.
- Lazy/dynamic resources, service workers, authenticated POST state and GeckoView pages are not guaranteed to be archived. A capture can be partial; the UI reports capture gaps.
- Data Saver reports received bytes and blocked request counts separately. Verify on-device; blocked request counts are not claimed as measured byte savings.

## Phase 10 — media and PiP

- GeckoView media-session events and Cefrium page media detection feed the shared PiP lifecycle. PiP entry is restricted to Normal mode; Private and Guest are disabled.
- Validate real video surfaces, rotation, background playback, PiP entry/exit, return-to-tab and renderer recovery on physical devices. Cefrium can miss media inside inaccessible cross-origin frames.

## Phase 11 — desktop and iOS

- Qt WebEngine desktop targets and a SwiftUI/WKWebView iOS starter are included with CI.
- iOS CI creates an unsigned Simulator artifact, not a signed App Store IPA. Desktop/iOS feature parity with Android is not claimed.

## Phase 12 — release quality

- Android CI runs unit tests, the full API 35 emulator instrumentation suite, ABI-split debug/release packaging and a 250 MB per-APK size gate.
- CodeQL and shared Rust/web/structure checks run on PRs; desktop/iOS CI runs separately.
- BrowserStack is optional and was not used; GitHub Actions emulator instrumentation is the automated browser smoke path.
- Signed Android release requires `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEY_ALIAS`, `ANDROID_KEYSTORE_PASSWORD` and `ANDROID_KEY_PASSWORD`. Without them, release artifacts are unsigned.

## Batch C — AI assistant and memory

- Supported providers: ChatGPT, Claude, Perplexity, Grok, Gemini, DeepSeek and Kimi. The model name is editable.
- User API keys are encrypted locally with Android Keystore and sent only to the selected provider.
- Normal-tab AI history persists per tab; Private/Guest history is memory-only.
- Page text is read only after the user taps Summarize. It is sent to the selected provider and treated as untrusted content. Private/Guest page text is not persisted by the reader bridge.
- Devices with 5 GB RAM or less, including 4 GB phones, are limited to one live native engine; larger devices may keep two. Android memory-pressure callbacks reduce the cap.

## Final physical-device checklist

- Install the arm64 APK on the 4 GB target; verify cold start, search suggestions, Find in Page counts/highlights/navigation, engine selection, tab switching, downloads, uploads and restore.
- Verify Private/Guest cookies, storage, history, AI history and sync exclusion.
- Test Autofill on real login forms and password-save prompts.
- Save an offline page, enable airplane mode and inspect captured resources, missing-resource messages and capture-gap reporting.
- Test video playback, PiP entry/exit, audio continuity and process recovery.
- Sign in with email OTP, perform manual encrypted sync, enable browser-only automatic sync, restore on a second device with the same passphrase and test a concurrent update conflict.
- Configure SMTP and signing secrets; pass emulator CI; verify signed release output.

Do not mark the release accepted until the external configuration and physical-device checks above pass.
