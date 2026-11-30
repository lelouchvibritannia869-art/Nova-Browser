# Nova Browser roadmap

Status changes only after implementation and automated checks. A passing build is not a substitute for runtime verification on a physical device.

**Current consolidation:** Phase 6–12 implementation, Batch A fixes and the Supabase sync migration are in PR #32 (`feature/phases-6-12-final-updated-20261130`). The latest main ZIP-backup workflow is preserved in that branch. Do not mark the phases fully accepted until the SMTP, BrowserStack, signing and physical-device gates in `docs/PHASE_6_12_ACCEPTANCE.md` pass.

## Phase 1 — Build stability and architecture

**Status: CI complete; physical-device launch verification pending.**

- Android/Kotlin app (`com.nova.browser`), minSdk 29 / targetSdk 36.
- Rust shared core, C ABI, Android JNI/CMake bridge.
- Android builds for `arm64-v8a`, `armeabi-v7a`, and `x86_64`.
- JDK 17, Android SDK 36, NDK 27 and CMake build configuration.
- GitHub Actions for Android APK, Rust and web tests.

## Phase 2 — Core browsing

**Status: implementation and CI complete; physical-device behavior pending.**

- Local Nova start page with quick links, address bar, visible search-provider selector, URL/search resolution, four providers and local history/bookmark suggestions.
- Back, forward, reload, home and desktop-site mode.
- File uploads, downloads, share sheet and download notifications.
- Page-load failure feedback and Gecko content-process recovery.
- Conservative Rust navigation policy; no claim of a second Android engine.

## Phase 3 — Tabs and sessions

**Status: implementation added; CI verification pending.**

- Multiple independently owned Gecko sessions and tab switching.
- Normal, Private and Guest tab modes; private/guest sessions use GeckoView private mode.
- Normal-tab persistence and restoration (up to 50 normal tabs); private/guest descriptors are never persisted.
- Tab rename, groups and named workspaces with workspace filtering.
- Separate ephemeral Private and Guest Gecko storage contexts, managed by a process-wide owner/tab registry; cleanup requests are retried on next launch if the GeckoView call throws or the process stops before returning. GeckoView provides no completion callback, so physical erasure is not independently verified.
- Inactive-session deactivation and a five-live-session LRU budget for lower-memory devices. Evicted tabs reopen at their last URL; their in-page back/forward stack is not retained.

## Phase 4 — Bookmarks, history and downloads

**Status: implementation added; CI verification pending.**

- Bookmark search, folders, rename, move and delete.
- History search, per-entry removal and clear-all.
- Download list with DownloadManager status, measured byte progress, open and cancel/remove actions.
- Homepage and search-provider settings editor.

## Phase 5 — Password vault and security

**Status: implementation added; real Android Autofill validation pending.**

- Android Keystore AES-GCM local vault, device-credential unlock, manual save, password generation, HTTPS origin normalization and Android Autofill datasets/SaveInfo callback.
- Verify on current Android versions with real login forms, password managers and accessibility services.

## Phase 6 — Account and cloud sync

**Status: manual encrypted sync implemented; delivery and multi-device acceptance pending.**

- Supabase email OTP, secure token storage/refresh, recoverable PBKDF2-HMAC-SHA256 + AES-256-GCM recovery-passphrase envelope, manual upload/restore and optimistic-concurrency conflict choice.
- The configured SMTP host is a placeholder, so OTP delivery is not verified. Sync is manual, not automatic; downloads/offline archives are excluded. The user-held recovery passphrase cannot be recovered by Nova.

## Phase 7 — Nova Shield and privacy controls

**Status: core engine enforcement implemented; parity and device validation pending.**

- GeckoView native tracking protection, GPC and fingerprinting settings; secure DNS with DoH-first or strict custom-resolver modes. Cefrium uses EasyList/YouTube rules, JavaScript GPC signals, best-effort entropy reduction and secure DNS.
- Cefrium does not yet attach Sec-GPC to every request and its fingerprinting controls are not equivalent to GeckoView native protection. Data Saver's image/media/prefetch blocking is a separate opt-in setting. This is not a VPN or Tor.

## Phase 8 — Multiple Android engines

**Status: Cefrium 0.22.0 integrated for Normal tabs; runtime acceptance pending.**

- Normal tabs prefer Cefrium; Private/Guest use isolated GeckoView contexts. Shared engine lifecycle, tab visibility, desktop mode, navigation and history contract is in place.
- Cefrium-to-Gecko handoff is limited to safe top-level GET navigation; POST bodies/cookies/form state are never replayed. Reverse GeckoView-to-Cefrium handoff is unavailable. Cefrium is pre-1.0 and its full SDK adds substantial APK size.

## Phase 9 — Offline pages and Data Saver

**Status: Cefrium Normal-tab implementation added; complete-site and device validation pending.**

- Reload-based GET resource capture, local ZIP archives, manifest, SHA-256 integrity verification and offline replay of saved resources without network fallback.
- Data Saver blocks images, media and prefetches on Cefrium and displays actual received bytes from Cefrium's resource-completion callbacks. Blocked request counts are not presented as byte savings.
- Lazy/dynamic resources, service workers, authenticated POST state and GeckoView snapshots are not covered. Capture is capped at 24 MiB and can be partial.

## Phase 10 — Video and media

**Status: GeckoView media-session and Cefrium media-detection/PiP hooks implemented; device acceptance pending.**

- GeckoView forwards media-session state; Cefrium polls active page video/audio elements and preserves page visibility through PiP transitions.
- Validate actual video surfaces, rotation, background playback, return-to-app, media-session loss and process recovery on Android devices. Cross-origin iframe media can be missed by Cefrium polling.

## Phase 11 — Desktop and iOS

**Status: implementation added; cross-platform CI and simulator acceptance pending.**

- Qt WebEngine desktop packaging for Windows, Linux and macOS, including runtime deployment and platform artifacts.
- XcodeGen SwiftUI/WKWebView iOS app target with a separate HTTP(S)-only address resolver and unit tests.
- iOS Simulator build/archive is unsigned; device distribution still requires Apple Developer signing assets.

## Phase 12 — Release quality

**Status: automated acceptance workflows added; CI and physical-device acceptance pending.**

- Android emulator instrumentation covers offline snapshot replay/resource integrity and encrypted sync snapshot codec validation.
- A separately dispatched BrowserStack App Automate workflow covers Activity launch and address-bar rendering; it requires BrowserStack credentials and runs only from protected `main`.
- Android ABI-split release APKs are built in CI and each APK is checked against a 250 MiB ceiling. The manual release workflow creates SHA-256 manifests and signs only when the Android keystore secrets are configured; it runs only from protected `main`.
- CodeQL remains enabled. Dependency Review is deferred because the repository dependency graph is unavailable.
- Remaining acceptance: successful current CI, BrowserStack run, physical Android 10+ / 4 GB device testing, install/upgrade checks, iOS signing and reproducible signed release outputs.

## Architecture rules

- Choose languages per component; the proposed language list is guidance, not a constraint.
- No extensions are planned or to be reintroduced.
- No VPN/Tor or second-engine claims without real routing/integration and tests.
- Protect `main`; implement on feature branches and merge only after required checks and review pass.


## Phase 11 — Desktop and iOS

**Status: native starter packaging and CI implementation are included in consolidated PR #32; latest desktop/iOS runner and physical-platform acceptance are pending.**

- Qt WebEngine desktop target has install/deployment rules and CI package jobs for Windows, Linux and macOS.
- SwiftUI/WKWebView has a generated Xcode project, HTTP(S)-only address resolver tests and an iOS Simulator package job.
- The iOS Simulator archive is not an App Store IPA. Device distribution still requires Apple signing certificates, provisioning profiles and a registered team. Platform feature parity with Android is not claimed.

## Phase 12 — Release quality

**Status: Android offline/sync instrumentation, BrowserStack launch/address-bar smoke and release workflows are implemented in PR #32; final Android emulator/release-size and macOS/iOS CI are running or queued. External device acceptance remains pending. GitHub Dependency Review is not enabled because the repository dependency graph is unavailable.**

- Android emulator instrumentation covers offline snapshot archive/replay, resource integrity and encrypted sync snapshot codec validation.
- Activity launch and address-bar rendering are covered by the separately dispatched BrowserStack App Automate workflow when its credentials and target device are available.
- A manually dispatched BrowserStack App Automate workflow can run the arm64 APK on a hosted Android device when `BROWSERSTACK_USERNAME` and `BROWSERSTACK_ACCESS_KEY` repository secrets are configured.
- GitHub CodeQL remains enabled. GitHub Dependency Review is deferred because this repository currently has its dependency graph disabled; the action fails before analysis when the graph is unavailable.
- A manually dispatched Android release workflow creates ABI-split release APKs, SHA-256 manifests and signs packages when the four Android keystore/alias secrets are configured. Without those secrets, it uploads unsigned artifacts only.
- Remaining acceptance gates: successful workflow runs, Android 10+ physical-device checks including the 4 GB target, Apple signing for device distribution, release install/upgrade checks and reproducible signed outputs.
