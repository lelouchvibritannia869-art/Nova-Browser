# Nova Browser — verified phase status

Last audited: 2026-12-04. This document separates source implementation, automated validation and physical-device acceptance. A green build is not a substitute for testing on the target phone.

| Phase | Implemented in source | Remaining verification / work |
|---|---|---|
| 1 — Build and architecture | Android/Kotlin shell, Rust core, JNI/CMake bridge and ABI-split Android builds. | Install/launch and performance-test on Android 10+ and the 4 GB target device. |
| 2 — Core browsing | Local Nova start page, search provider selector, local history/bookmark suggestions, navigation, downloads, sharing and failure feedback. | Physical navigation, file chooser, upload/download and accessibility regression tests. |
| 3 — Tabs and sessions | Normal tabs use Cefrium by default; Private and Guest launch in a dedicated isolated GeckoView process. Private uses a direct route. Guest starts TorService, verifies its SOCKS port and Tor exit, then applies a per-Guest Gecko runtime Tor configuration. If Tor is unavailable or drops, Guest fails closed without direct fallback. Normal tabs persist; Private/Guest tabs remain ephemeral; engine eviction and cleanup retries. | Verify storage isolation, session restore, cleanup/retry and memory behavior on device. |
| 4 — Bookmarks, history and downloads | Local repositories and UI; shared cross-engine history; normal-tab browser state participates in encrypted sync. Downloaded files are not cloud-synced. | Large-history, interrupted-download and Android storage tests. |
| 5 — Password vault and security | Android Keystore AES-GCM vault, device-credential unlock, manual save/generator, HTTPS origin validation and Android Autofill datasets/SaveInfo callback. | Test Autofill with real login forms and Android Autofill framework on device. |
| 6 — Account and cloud sync | Supabase email OTP client, encrypted recovery-passphrase bundle, optimistic concurrency, conflict choice and opt-in WorkManager browser-only sync about every six hours. Automatic sync now keeps a per-account SHA-256 deletion baseline so deleted bookmarks/history/tabs are not resurrected; browser and vault restore uses rollback on failure. Auto-sync credentials are saved only after a successful upload/restore. | Verify SMTP delivery and restore/conflict behavior on two physical devices. WorkManager timing is best-effort. Downloads/offline archives are excluded. Existing installs need a successful manual sync to seed the new deletion baseline. |
| 7 — Nova Shield | GeckoView native tracking protection, GPC/fingerprinting preferences and secure DNS; Cefrium best-effort filtering, GPC signals and DoH modes; browser-scoped 1VPN HTTPS proxy for regular Cefrium tabs; TorService-backed Tor routing for Guest only, with verified Tor exit and no direct fallback. | Validate each route on device. 1VPN is not Android-wide VPNService; Private Gecko sessions are direct, and Guest Tor requires TorService plus a verified SOCKS/Tor exit. Full DNS/WebRTC/per-site privacy parity is not claimed. |
| 8 — Multiple engines | Cefrium for Normal tabs; GeckoView in a dedicated isolated process for both Private (direct route) and Guest (Tor-only route) modes; safe GET-only Cefrium-to-Gecko fallback with activation-result checking and rollback; shared history and lifecycle. Protected routes fail closed on proxy errors and block loopback destinations; proxy errors are dispatched by failing browser identity. Gecko page-reader session registrations are rolled back on failed setup/replacement. | Physical validation. Reverse Gecko-to-Cefrium handoff is not implemented; Cefrium remains pre-1.0. |
| 9 — Offline pages and Data Saver | Cefrium GET resource archives, SHA-256 integrity, offline-only replay, partial-response exclusion, body-free HEAD replay and measured received bytes. Offline capture now triggers a bounded lazy-resource scroll before finalizing. | Lazy/dynamic resources may still be missed; service workers, authenticated POST pages and GeckoView pages are not archived. Capture can be partial; verify on device. Data Saver remains Cefrium Normal-tab only. |
| 10 — Video and PiP | GeckoView media-session events and Cefrium page media detection feed shared PiP lifecycle. | Verify real playback, rotation, backgrounding, PiP entry/exit and recovery on device. |
| 11 — Desktop and iOS | Qt WebEngine desktop packaging and SwiftUI/WKWebView iOS starter with resolver tests and platform CI. | Cross-platform CI and physical platform acceptance; iOS archive is unsigned and not App Store ready. Feature parity is not claimed. |
| 12 — Release quality | Android unit/instrumentation tests, ABI-split debug/release, 250 MiB per-APK gate, CodeQL, shared-core CI, platform CI and manual BrowserStack smoke workflow. | Latest full CI, BrowserStack, signing and physical-device acceptance. Signed Android release requires keystore secrets. |

## Batch C — AI and memory

- Providers: ChatGPT, Claude, Perplexity, Grok, Gemini, DeepSeek and Kimi; models are editable.
- User-supplied API keys are AES-GCM encrypted with Android Keystore and sent only to the selected provider.
- AI chat history is per tab. Normal-tab history persists locally; Private/Guest history is memory-only.
- Page text is extracted only after the user requests a summary. Cefrium uses its page evaluator; GeckoView page reading is allowed only when exactly one GeckoSession is registered; requests fail closed while multiple Gecko sessions are open, preventing same-URL cross-session text leakage under the pinned GeckoView 149 API. Page text is sent to the selected provider and is treated as untrusted input.
- Devices with 5 GB physical RAM or less, including 4 GB phones, retain one live native engine; larger devices may retain two. Android memory-pressure callbacks reduce the cap to one.

## Supabase verification

The connected `Nova Browser` Supabase project is active and already has `public.nova_sync_state`, `public.nova_encrypted_vault`, owner-scoped RLS policies, authenticated table grants and the `nova_upload_sync_bundle` RPC. The RPC uses the expected bundle format and optimistic-concurrency timestamp. Supabase security and performance advisors returned no lints. The repository migration is retained as a reproducible baseline for fresh projects; it was not reapplied to the already-provisioned project.

## Remaining release gates

- SMTP provider configuration and email OTP delivery.
- BrowserStack smoke run and physical Android 10+/4 GB device checks.
- Android release signing secrets and signed artifact verification.
- Real two-device encrypted sync and conflict acceptance.
- Real video/PiP, Autofill, offline archive completeness and download behavior.
- Android-wide VPNService integration, reverse engine handoff, GeckoView offline capture and full per-site privacy parity remain future work.

`main` remains protected. Changes must pass required PR checks before merge.

## Batch A/B code changes in the current release-candidate PR

- Automatic sync now persists per-account deletion fingerprints for bookmarks, history and normal tabs, applies those markers before cloud upload, and acknowledges only the snapshot confirmed in the cloud. The journal stores hashes rather than URLs/titles.
- Browser snapshot application and combined browser/password-vault restore attempt rollback if any repository write fails.
- Auto-sync recovery credentials are persisted only after the selected upload or restore succeeds.
- AI page summaries are bound to the originating tab/engine/navigation and are disabled for Guest/Tor and 1VPN routes whose proxy is not inherited by provider API calls.
- Protected Cefrium routes fail closed after proxy errors and reject localhost/loopback destinations. Tab engine creation/activation failures roll back without silently switching to a direct route.
- Deferred cloud-tab refresh no longer writes stale in-memory tabs back to storage; UI tab-save failures are reported without crashing.
- Offline capture makes a bounded attempt to trigger lazy-loaded images/frames. This improves coverage but does not make archives complete for every dynamic site or engine.
- These are source changes pending the current PR's CI/review results; they do not replace BrowserStack, physical-device, Supabase SMTP or release-signing acceptance.
