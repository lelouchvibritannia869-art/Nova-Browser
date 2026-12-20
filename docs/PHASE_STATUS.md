# Nova Browser — verified phase status

Last audited: 2026-12-18 against `main` at `18b12f0`; PR #122 adds Phase 4–6 regression coverage and the Supabase sync migration. This document separates source implementation, automated validation and physical-device acceptance. A green build is not a substitute for testing on the target phone.

| Phase | Implemented in source | Remaining verification / work |
|---|---|---|
| 1 — Build and architecture | Android/Kotlin shell, Rust core, JNI/CMake bridge and ABI-split Android builds. | Install/launch and performance-test on Android 10+ and the 4 GB target device. |
| 2 — Core browsing | Local Nova start page, search provider selector, local history/bookmark suggestions, navigation, downloads, sharing, failure feedback, and engine-native Find in Page in Cefrium and GeckoView. Find in Page passed Android unit tests, debug/release APK builds, CodeQL, shared-core checks, and desktop/iOS CI; device acceptance remains pending. | Physical navigation, find match/count behavior, file chooser, upload/download and TalkBack acceptance. |
| 3 — Tabs and sessions | Normal tabs use Cefrium by default. Private and Guest open in a dedicated GeckoView process with separate ephemeral profiles; Private is direct and Guest uses the embedded Tor service with no direct fallback. Normal tabs persist and are restored; engine eviction and cleanup retries are implemented. | Verify storage isolation, session restore, cleanup/retry and memory behavior on device. GeckoView's cleanup API has no completion callback, so disk erasure is not independently verified. |
| 4 — Bookmarks, history, Reading List and downloads | Local repositories and UI; Reading List remains Normal-tab-only and local; shared cross-engine history; normal-tab browser state participates in encrypted sync; downloaded files are not cloud-synced. Emulator instrumentation covers bookmark folders/search/move/remove, Reading List persistence/search/read state, download-record/content-URI handling, and unsafe URL rejection. | Physical-device checks for very large histories, interrupted DownloadManager transfers, scoped-storage behavior and recovery remain. |
| 5 — Password vault and security | Android Keystore AES-GCM vault with a device-credential-gated UI unlock, manual save/generator, HTTPS-only origins, and Autofill restricted to the active HTTPS Normal-tab origin. HTTP, Private, Guest, offline, stale and mismatched-host Autofill contexts are rejected. Emulator tests cover encrypted-at-rest data, lock state, ciphertext tampering and origin policy. | Real login-form Autofill/save flows and keyguard interaction still need physical-device acceptance. |
| 6 — Account and cloud sync | Supabase email OTP client, encrypted recovery-passphrase bundle, optimistic concurrency, conflict choice and opt-in WorkManager browser-only sync about every six hours. Per-account SHA-256 deletion baselines prevent deleted bookmarks/history/tabs from being resurrected; browser and vault restore uses rollback on failure. A checked-in SQL migration provisions the owner-scoped RLS table and timestamp-checked `nova_upload_sync_bundle` RPC. | The connected Supabase project was inactive and its SMTP host was a placeholder during this audit. The migration is not deployed; live OTP, RLS/RPC and two-device restore/conflict acceptance remain blocked until the backend is activated and SMTP is configured. WorkManager timing is best-effort; downloads/offline archives are excluded. Existing installs need a successful manual sync to seed the new deletion baseline. |
| 7 — Nova Shield | GeckoView tracking protection, GPC/fingerprinting preferences and secure DNS; Cefrium best-effort filtering, GPC signals and DoH modes; browser-scoped 1VPN HTTPS proxy for Normal Cefrium tabs; embedded Tor routing for Guest only. | Validate each route on device. 1VPN is not Android-wide VPNService; Private Gecko sessions are direct. Full DNS/WebRTC/per-site privacy parity is not claimed. Nova does not claim Tor Browser equivalence or complete ad blocking. |
| 8 — Multiple engines | Cefrium for Normal tabs by default; GeckoView for Private and Guest sessions; safe GET-only Cefrium-to-Gecko fallback with activation-result checking and rollback; shared history without sharing website storage. Protected routes fail closed on proxy errors and block loopback destinations; proxy errors are dispatched by failing browser identity. Gecko page-reader session registrations are rolled back on failed setup/replacement. | Physical validation. Reverse Gecko-to-Cefrium handoff is not implemented; Cefrium remains pre-1.0. |
| 9 — Offline pages and Data Saver | Cefrium Normal-tab GET resource archives, SHA-256 integrity checks, offline-only replay, partial-response exclusion, body-free HEAD replay, a 512-resource capture ceiling, managed-path validation, safer metadata retention, and a guided empty state in the offline-pages manager. Capture triggers a bounded lazy-resource scroll before finalizing. | Lazy/dynamic resources may still be missed; service workers, authenticated POST pages and GeckoView pages are not archived. Capture can be partial; verify on device. Data Saver remains Cefrium Normal-tab only. |
| 10 — Video and PiP | GeckoView media-session events and Cefrium page media detection feed the shared PiP lifecycle. PiP entry is currently restricted to Normal mode; Private and Guest are disabled. | Verify real playback, rotation, backgrounding, PiP entry/exit and recovery on device. |
| 11 — Desktop and iOS | Qt WebEngine desktop packaging and SwiftUI/WKWebView iOS starter with resolver tests and platform CI. | Cross-platform CI and physical platform acceptance; iOS archive is unsigned and not App Store ready. Feature parity is not claimed. |
| 12 — Release quality | The current `main` commit passes Android CI (unit tests and ABI-split debug APK packaging), shared Rust/web/structure CI, CodeQL and desktop/iOS CI. Release workflow supports ABI-split APKs and a 250 MB per-APK gate. | PR #122 adds the full Android emulator instrumentation suite to GitHub Actions; physical-device acceptance remains. BrowserStack is optional and was not used. Signed Android release requires keystore secrets. The current workspace has no Java, Gradle or Android SDK tools, so local Android builds could not be run. |

## Batch C — AI and memory

- Providers: ChatGPT, Claude, Perplexity, Grok, Gemini, DeepSeek and Kimi; models are editable.
- User-supplied API keys are AES-GCM encrypted with Android Keystore and sent only to the selected provider.
- AI chat history is per tab. Normal-tab history persists locally; Private/Guest history is memory-only.
- Page text is extracted only after the user requests a summary. Cefrium uses its page evaluator; GeckoView page reading is allowed only when exactly one GeckoSession is registered; requests fail closed while multiple Gecko sessions are open, preventing same-URL cross-session text leakage under the pinned GeckoView 149 API. Page text is sent to the selected provider and is treated as untrusted input.
- Devices with 5 GB physical RAM or less, including 4 GB phones, retain one live native engine; larger devices may retain two. Android memory-pressure callbacks reduce the cap to one.

## Supabase verification

The repository contains an email-OTP client, encrypted sync payload handling, and the checked-in migration at `supabase/migrations/20261218112639_nova_sync_state.sql`. The connected Nova Browser Supabase project was restored and is healthy; migration version `20261218112639` has been applied, and the sync table, owner-scoped RLS policies, monotonic timestamp trigger, `SECURITY INVOKER` RPC, grants and hardened search path were verified. Real-inbox OTP delivery and two-device end-to-end restore remain separate acceptance gates; SMTP settings were not changed. Do not treat backend schema verification as proof of OTP delivery or end-to-end device restore. Never put SMTP or service-role credentials in the app or repository.

## Remaining release gates

- SMTP provider configuration and email OTP delivery.
- Physical Android 10+/4 GB device checks; BrowserStack is optional and is not required for CI.
- Android release signing secrets and signed artifact verification.
- Real two-device encrypted sync and conflict acceptance.
- Real video/PiP, Autofill, offline archive completeness and download behavior.
- Android-wide VPNService integration, reverse engine handoff, GeckoView offline capture and full per-site privacy parity remain future work.

`main` remains protected. Changes must pass required PR checks before merge.

## Previously merged release work

- Automatic sync now persists per-account deletion fingerprints for bookmarks, history and normal tabs, applies those markers before cloud upload, and acknowledges only the snapshot confirmed in the cloud. The journal stores hashes rather than URLs/titles.
- Browser snapshot application and combined browser/password-vault restore attempt rollback if any repository write fails.
- Auto-sync recovery credentials are persisted only after the selected upload or restore succeeds.
- AI page summaries are bound to the originating tab/engine/navigation and are disabled for Guest/Tor and 1VPN routes whose proxy is not inherited by provider API calls.
- Protected Cefrium routes fail closed after proxy errors and reject localhost/loopback destinations. Tab engine creation/activation failures roll back without silently switching to a direct route.
- Deferred cloud-tab refresh no longer writes stale in-memory tabs back to storage; UI tab-save failures are reported without crashing.
- Offline capture makes a bounded attempt to trigger lazy-loaded images/frames. This improves coverage but does not make archives complete for every dynamic site or engine.
- These behaviors are present on the audited `main` commit. They do not replace physical-device, Supabase SMTP or release-signing acceptance; BrowserStack is optional and not required.
