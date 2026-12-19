# Nova Browser — verified phase status

Last audited: 2026-12-09 against `main` at `18b12f00`. Phase status distinguishes merged code, open pull requests, CI results and physical-device acceptance.

| Phase | Implemented in source | Remaining verification / work |
|---|---|---|
| 1 — Build and architecture | Android/Kotlin shell, Rust core, JNI/CMake bridge and ABI-split Android builds. | Install/launch and performance-test on Android 10+ and the 4 GB target device. |
| 2 — Core browsing | Local Nova start page, search provider selector, local history/bookmark suggestions, navigation, downloads, sharing, failure feedback, and engine-native Find in Page in Cefrium and GeckoView. Find in Page passed Android unit tests, debug/release APK builds, CodeQL, shared-core checks, and desktop/iOS CI; device acceptance remains pending. | Physical navigation, find match/count behavior, file chooser, upload/download and TalkBack acceptance. |
| 3 — Tabs and sessions | Normal tabs use Cefrium by default. Private and Guest open in a dedicated GeckoView process with separate ephemeral profiles; Private is direct and Guest uses the embedded Tor service with no direct fallback; route recovery/cancellation and non-public IP literal checks were hardened in merged PR #119, with device leak testing still pending. Normal tabs persist and are restored; engine eviction and cleanup retries are implemented. Split View for two Normal tabs is implemented in PR #120 with orientation-aware panes, engine lifecycle forwarding and preflight memory-budget checks (not yet merged). | Verify storage isolation, session restore, cleanup/retry, split-pane rotation/close/recovery and memory behavior on device. GeckoView's cleanup API has no completion callback, so disk erasure is not independently verified. |
| 4 — Bookmarks, history, Reading List and downloads | Local repositories and UI; the Reading List is saved for Normal tabs only and is not cloud-synced; shared cross-engine history; normal-tab browser state participates in encrypted sync. Downloaded files are not cloud-synced. | Large-history, interrupted-download and Android storage tests. Reading List persistence/search is merged from PR #108; physical-device acceptance remains pending. |
| 5 — Password vault and security | Android Keystore AES-GCM vault, device-credential unlock, manual save/generator, HTTPS origin validation and Android Autofill datasets/SaveInfo callback. | Test Autofill with real login forms and Android Autofill framework on device. |
| 6 — Account and cloud sync | Supabase email OTP client, encrypted recovery-passphrase bundle, optimistic concurrency, conflict choice and opt-in WorkManager browser-only sync about every six hours. Automatic sync now keeps a per-account SHA-256 deletion baseline so deleted bookmarks/history/tabs are not resurrected; browser and vault restore uses rollback on failure. Auto-sync credentials are saved only after a successful upload/restore. | Verify SMTP delivery and restore/conflict behavior on two physical devices. WorkManager timing is best-effort. Downloads/offline archives are excluded. Existing installs need a successful manual sync to seed the new deletion baseline. |
| 7 — Nova Shield | GeckoView tracking protection, GPC/fingerprinting preferences and secure DNS; Cefrium best-effort filtering, GPC signals and DoH modes; browser-scoped 1VPN HTTPS proxy for Normal Cefrium tabs; embedded Tor routing for Guest only. | Validate each route on device. 1VPN is not Android-wide VPNService; Private Gecko sessions are direct. Full DNS/WebRTC/per-site privacy parity is not claimed. Nova does not claim Tor Browser equivalence or complete ad blocking. |
| 8 — Multiple engines | Cefrium for Normal tabs by default; GeckoView for Private and Guest sessions; safe GET-only Cefrium-to-Gecko fallback with activation-result checking and rollback; shared history without sharing website storage. Protected routes fail closed on proxy errors and block loopback destinations; proxy errors are dispatched by failing browser identity. Gecko page-reader session registrations are rolled back on failed setup/replacement. | Physical validation. Reverse Gecko-to-Cefrium handoff is not implemented; Cefrium remains pre-1.0. |
| 9 — Offline pages and Data Saver | Cefrium Normal-tab GET resource archives, SHA-256 integrity checks, offline-only replay, partial-response exclusion, body-free HEAD replay, a 512-resource capture ceiling, managed-path validation, safer metadata retention, and a guided empty state in the offline-pages manager. Capture triggers a bounded lazy-resource scroll before finalizing. | Lazy/dynamic resources may still be missed; service workers, authenticated POST pages and GeckoView pages are not archived. Capture can be partial; verify on device. Data Saver remains Cefrium Normal-tab only. |
| 10 — Video and PiP | GeckoView media-session events and Cefrium page media detection feed the shared PiP lifecycle. PiP entry is currently restricted to Normal mode; Private and Guest are disabled. | Verify real playback, rotation, backgrounding, PiP entry/exit and recovery on device. |
| 11 — Desktop and iOS | Qt WebEngine desktop packaging and SwiftUI/WKWebView iOS starter with resolver tests and platform CI. | Cross-platform CI and physical platform acceptance; iOS archive is unsigned and not App Store ready. Feature parity is not claimed. |
| 12 — Release quality | PR #119 passed Android build/tests, Kotlin analysis, CodeQL, Rust/web/structure and Qt desktop checks before merge. The latest available arm64 debug artifact archive is 226.6 MB; this is the archive size, not a verified APK size. The user target below 200 MB is not yet demonstrated; the release workflow gate allows 250 MiB per APK. | No BrowserStack device session or physical-phone acceptance was run. The BrowserStack connector is linked, but this session does not expose the quota/app-upload action for Mobile Device Control; BrowserStack and Android signing secret names are absent from repository secrets. Local Android builds were not run in this workspace. |

## Batch C — AI and memory

- Providers: ChatGPT, Claude, Perplexity, Grok, Gemini, DeepSeek and Kimi; models are editable.
- User-supplied API keys are AES-GCM encrypted with Android Keystore and sent only to the selected provider.
- AI chat history is per tab. Normal-tab history persists locally; Private/Guest history is memory-only.
- Page text is extracted only after the user requests a summary. Cefrium uses its page evaluator; GeckoView page reading is allowed only when exactly one GeckoSession is registered; requests fail closed while multiple Gecko sessions are open, preventing same-URL cross-session text leakage under the pinned GeckoView 149 API. Page text is sent to the selected provider and is treated as untrusted input.
- Devices with 5 GB physical RAM or less, including 4 GB phones, retain one live native engine; larger devices may retain two. Android memory-pressure callbacks reduce the cap to one.

## Supabase verification

The repository contains an email-OTP client, encrypted sync payload handling, and a migration for a fresh Supabase project. Live project configuration, SMTP delivery, deployed schema, RLS policies and RPC behavior were not independently verified in this audit. Do not treat source implementation as proof that the backend is provisioned or reachable. Never put SMTP or service-role credentials in the app or repository.

## Remaining release gates

- SMTP provider configuration and email OTP delivery.
- BrowserStack smoke run and physical Android 10+/4 GB device checks.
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
- These behaviors are present on the audited `main` commit. They do not replace BrowserStack, physical-device, Supabase SMTP or release-signing acceptance.
