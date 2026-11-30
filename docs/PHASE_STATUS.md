# Nova Browser — verified phase status

Last audited: 2026-11-30. Phases 6–12 are consolidated in PR #32 (`feature/phases-6-12-final-updated-20261130`); the protected `main` branch remains unchanged until review and required checks pass. See `docs/PHASE_6_12_ACCEPTANCE.md` for the exact external acceptance gates.

This document distinguishes source code from CI verification and physical-device acceptance. A successful APK build does not prove real-device behavior.

| Phase | Implemented in source | Remaining verification / work |
|---|---|---|
| 1 — Build and architecture | Android/Kotlin shell, Rust core, JNI/CMake integration and three-ABI Android build workflow. Baseline Android/Rust/web checks passed on an earlier foundation commit. | Re-run Android unit tests and ABI APK build on the latest commit; install/launch and memory-test on Android 10+ and the 4 GB target device. |
| 2 — Core browsing | GeckoView navigation, start page, search providers, suggestions, file prompts, downloads, sharing and failure feedback. Shared URL-keyed history is used by the browser. | Complete GeckoView and lazy/dynamic-resource archive coverage; validate Cefrium per-page received-byte accounting and safe GET-only Cefrium-to-Gecko handoff on devices. Physical navigation, upload/download and accessibility regression tests. |
| 3 — Tabs and sessions | Normal/Private/Guest descriptors, switching, groups/workspaces, persistence exclusions and a low-memory session budget. | Device verification of storage isolation, cleanup/retry, session restoration and memory behavior. |
| 4 — Bookmarks, history and downloads | Local repositories and UI; normal tabs/history/bookmarks/download records are available to manual encrypted sync. | Migration, large-history, interrupted-download and Android storage behavior tests. Downloaded files themselves are not cloud-synced. |
| 5 — Password vault and security | Android Keystore AES-GCM vault, device-credential unlock, manual save, password generator, HTTPS origin normalization, Android Autofill datasets and SaveInfo save callback. | Latest Android CI plus real Android Autofill framework tests across login forms/accessibility services. |
| 6 — Account and cloud sync | Supabase email-OTP UI/client, Keystore-encrypted session storage, refresh-token rotation and sign-out. Manual sync exports/imports bookmarks, history, normal tabs, settings and unlocked vault credentials. Browser/vault payloads use a recoverable PBKDF2-HMAC-SHA256 + AES-256-GCM envelope; cloud upload uses the user-scoped optimistic-concurrency RPC and explicit upload-vs-restore conflict choice. PR #32 also adds a reproducible Supabase migration for the RLS tables, timestamp triggers and authenticated RPC. | Email OTP delivery requires a valid SMTP provider; the configured host is a placeholder, so delivery is not verified. Sync is manual, not automatic. Downloads and offline snapshots are excluded. Physical multi-device restore/conflict testing remains. The recovery passphrase is not stored by Nova and cannot be recovered if lost. |
| 7 — Nova Shield and privacy | GeckoView native tracking protection, Global Privacy Control signaling and fingerprinting protection are user-configurable. Added DNS-over-HTTPS using GeckoView's trusted resolver in `TRR_MODE_FIRST` (DoH first, system DNS fallback); private tabs keep fingerprinting protection enabled. | Verify DNS behavior and tracker/fingerprinting block events on-device. This is not a comprehensive ad blocker, per-site JavaScript/cookie control suite, VPN or Tor. |
| 8 — Multiple engines | Cefrium 0.22.0 surface renderer is wired for Normal tabs; GeckoView remains the renderer for Private and Guest tabs. A shared BrowserEngine contract routes navigation, tab visibility, host lifecycle, desktop user-agent mode and navigation history. Engine-selection unit tests cover all three tab modes. | CI must validate the JDK 25 / Gradle 9.7.1 / AGP 9.4 / compileSdk 37 toolchain and all ABI APKs. Real-device validation remains for startup, media, file chooser, downloads, permissions, renderer recovery, memory and tab cleanup. Cefrium is pre-1.0/public beta. Reverse GeckoView-to-Cefrium handoff remains unavailable. |
| 9 — Offline pages and Data Saver | Cefrium normal tabs now capture GET response bodies through the resource interceptor, package the captured page/resources into a ZIP archive with a SHA-256 integrity hash, and replay only saved GET resources without network fallback. Data Saver blocks IMAGE, MEDIA and PREFETCH requests on Cefrium and reports Cefrium-reported received bytes plus blocked-request counts. | Batch A in PR #32 excludes HTTP 206 partial responses that cannot be replayed faithfully, returns body-free HEAD responses, resets per-navigation resource ownership and reports capture gaps. Capture is still limited to resources requested during a reload and a short network-idle settle window; lazy/dynamic resources, service-worker state, authenticated POST state and GeckoView pages are not archived. The 24 MB capture cap can produce a partial archive. Device verification of offline reopen, resource completeness and byte totals remains. |
| 10 — Video and media | GeckoView media-session play/pause/stop events and Cefrium active-page video/audio detection feed the shared Activity PiP path; engine lifecycle hooks forward PiP transitions to each renderer. Browser chrome hides in PiP and the manifest enables PiP. | Verify both renderer surfaces, rotation, background playback, app return, media-session loss and process recovery on real devices. Cefrium polling can miss inaccessible cross-origin frames. |
| 11 — Desktop and iOS | Qt WebEngine desktop packaging for Windows/Linux/macOS; XcodeGen SwiftUI/WKWebView iOS app target, HTTP(S) resolver tests and iOS Simulator archive workflow. | Platform CI must pass on all runners. iOS archive is unsigned; physical iOS distribution requires Apple signing assets. Cross-platform feature parity is not claimed. |
| 12 — Release quality | Android offline/sync instrumentation, manual BrowserStack launch/address-bar smoke workflow, ABI-split release build, SHA-256 manifest and 250 MiB per-APK size gate are implemented. Release signing is restricted to `main`. | Verify latest Android emulator/release-size and desktop/iOS CI. BrowserStack requires its two repository secrets; signed Android releases require the four keystore secrets. Physical Android 10+/4 GB performance, real device install/upgrade and iOS signing remain. Dependency Review remains disabled while the repository dependency graph is unavailable. |

## Repository protection

- Repository rulesets block branch deletion and non-fast-forward updates across all branches.
- Separate rulesets block both deletion and updates of all tags.
- Pull requests are required for all branches except the active `rebuild/android-foundation` maintenance branch. The temporary PR #24 and Batch A branch exceptions were removed after their work was consolidated into PR #32.
- `main` retains its required status checks and conversation-resolution protection.
- Secret scanning and push protection are enabled; private vulnerability reporting is enabled.
- A dedicated CodeQL workflow scans Java/Kotlin on pushes and PRs to `main`, plus weekly, using a manual Gradle 8.13 Kotlin compilation with Android SDK 36 and CodeQL Action v4. Default setup remains unavailable because `main` currently has no recognized source-language files. Rust is not covered by CodeQL.
- Dependabot weekly version-update PRs are configured for Gradle, Cargo and GitHub Actions. Automated security-update alerts/fixes remain disabled in repository settings.

## Non-negotiable project constraints

- Continue this rebuild; do not create another repository or rewrite history.
- Keep Nova branding and do not reintroduce browser extensions.
- Do not claim production-verified dual-engine behavior, VPN/Tor, comprehensive ad blocking, complete-site offline archives, automatic cloud sync or production-verified cross-engine PiP until physical acceptance tests pass.
- Do not upload plaintext browser data or a device-only Keystore key. Cross-device sync must use the user-held recovery passphrase envelope.
- Keep `main` protected; merge consolidated PR #32 only after required CI passes, CodeRabbit review is addressed and remaining runtime caveats are clear.


## Cefrium integration notes

- Normal tabs use Cefrium 0.22.0; Private and Guest tabs remain on GeckoView.
- Cefrium uses its default persistent profile for Normal tabs. Private/Guest data remains in GeckoView isolated contexts.
- Cefrium 0.22.0 requires JDK 25, Gradle 9.7.1, AGP 9.4 and compileSdk 37; CI uses this toolchain.
- The full SDK variant is used for H.264/AAC playback. The vendor quotes roughly 91 MB per native architecture before delivery optimization.
- Desktop mode changes Cefrium's user agent; viewport parity needs device validation.
- Activity and runtime permission results are forwarded. Cefrium downloads are routed through Nova's download repository and MediaStore. Richer Chrome-style permission/context-menu handlers still need native integration.
- Do not describe this as production-verified until physical Android testing passes. Cefrium's API is pre-1.0 and may change.

- Cefrium secure DNS is configured from Nova settings using RFC 8484 templates. Its strict mode has no system-DNS fallback; the GeckoView resolver retains DoH-first fallback behavior.
- Cefrium's component updater remains enabled by default to keep certificate-revocation and other security data current; it makes a maintenance request to update.googleapis.com carrying component versions and a random per-component install identifier, not browsing URLs or typed data.
- Cefrium now applies EasyList/YouTube filtering, JavaScript GPC signals and best-effort JavaScript entropy reduction, but does not attach Sec-GPC to every request and does not match GeckoView's native tracking/fingerprinting protection. Do not describe Nova Shield as engine-parity complete.

- Android manifest integration uses one NovaZygotePreload dispatcher to invoke both GeckoView and Cefrium preload hooks, resolving their conflicting android:zygotePreloadName declarations without disabling either engine's preloading.

## Cefrium parity follow-up (0.22.0)

- Normal tabs load EasyList and YouTube ad rules, with Cefrium's native per-browser ad-block switch tied to Nova's tracker-protection preference.
- Cefrium exposes navigator.globalPrivacyControl and navigator.doNotTrack at document start when GPC is enabled. It does not currently attach the standardized Sec-GPC HTTP header to every request.
- Cefrium's fingerprinting preference applies conservative JavaScript entropy reduction (hardwareConcurrency and deviceMemory). This is best-effort and is not equivalent to GeckoView's native fingerprinting protection.
- Secure DNS has two explicit modes: automatic (DoH when the system resolver offers it, with system fallback) and strict custom resolver (custom DoH only, fail-closed). GeckoView uses TRR first or TRR-only respectively; Cefrium uses AUTOMATIC or SECURE.
- Cefrium downloads are routed through Nova's download callback, copied into public Downloads/Nova, and registered in Nova's downloads list.
- Cefrium exposes explicit GET-only handoff to GeckoView. Top-level POST navigation and redirects originating from POST invalidate handoff eligibility; back/forward and reload are conservatively marked unsafe. No POST body, cookies or form state are transferred. Reverse GeckoView-to-Cefrium handoff remains unavailable because the current GeckoView adapter does not expose the request method reliably.
- Cefrium PiP eligibility checks active HTML video/audio elements (including muted video) in addition to audible media state. Detection polls the active page and is not guaranteed for media inside inaccessible cross-origin frames.
- Physical-device validation is still required; do not mark dual-engine support production-verified until PiP, downloads, DoH and media playback are tested on Android devices.

## Offline archive and Data Saver implementation notes

- Offline capture is currently exposed only for Normal tabs using Cefrium. It reloads the current HTTP(S) page and records GET response bodies observed by `CefriumResourceInterceptor`; the page and captured resources are stored in a local ZIP archive with a manifest and SHA-256 integrity check.
- Offline replay serves only URLs present in that archive. Missing HTTP(S) resources return an offline error instead of silently reaching the network. Non-GET requests are rejected.
- Capture is bounded to 24 MiB of response bodies and a 1.5-second post-load settle period. A capture with failed/blocked requests is labeled partial; a no-known-gaps label only means no such failures were observed during capture, not that every lazy or dynamic resource was discovered. Sites that rely on lazy loading, later fetches, service workers, login state or POST form submissions may not work offline. Archives are device-local and excluded from cloud sync.
- Data Saver blocks images, audio/video media and prefetches in Cefrium normal tabs. Its byte figure uses Cefrium's `onResourceLoadComplete` received-byte values; blocked-request counts are shown separately and are not converted into estimated bytes saved. GeckoView tabs do not yet apply this Data Saver policy.


## Consolidated Phase 6–12 implementation checkpoint (2026-11-30)

PR #32 consolidates the Phase 1–12 implementation, Batch A offline/history/PiP fixes, corrective Phase 11–12 CI work, the encrypted-sync URL validation tests and a reproducible Supabase migration. It includes Qt desktop packaging for Windows/Linux/macOS; an XcodeGen SwiftUI/WKWebView iOS project with resolver tests and an iOS Simulator archive; Android emulator instrumentation; manually dispatched BrowserStack App Automate smoke testing; and an Android ABI release workflow with SHA-256 manifests, a 250 MiB per-APK gate and optional `apksigner` signing. The six-hour source ZIP email-backup workflow from latest `main` is preserved in the branch.

These additions are implementation, not completed acceptance. At the time of this audit, PR #32 is open and its final Android emulator/release-size and macOS/iOS checks are still running or queued. Supabase SMTP must be configured before OTP delivery can pass. BrowserStack requires `BROWSERSTACK_USERNAME` and `BROWSERSTACK_ACCESS_KEY`; signed Android packages require `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEY_ALIAS`, `ANDROID_KEYSTORE_PASSWORD` and `ANDROID_KEY_PASSWORD`; signed iOS device distribution requires Apple Developer signing assets. Phase 1–10 remain open wherever the roadmap calls for physical-device or integration verification. Android 10+ behavior, 4 GB memory/performance, engine privacy, media/PiP, sync, Autofill and real download/offline flows still need runtime acceptance.
