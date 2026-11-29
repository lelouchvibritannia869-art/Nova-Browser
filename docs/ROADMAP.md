# Nova Browser roadmap

Status changes only after implementation and automated checks. A passing build is not a substitute for runtime verification on a physical device.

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

Planned: Android Keystore-backed encrypted local vault, explicit save/autofill UX, lock/unlock and password generation.

## Phase 6 — Account and cloud sync

Planned: Supabase email OTP, secure token handling, encrypted sync, conflict-aware merge and cross-device restore. No cloud sync is currently shipped.

## Phase 7 — Nova Shield and privacy controls

Planned: request-level tracker/ad blocking, site controls, JavaScript control, cookie/site-data management and protected DNS. UI preferences alone will not count as enforcement.

## Phase 8 — Multiple Android engines

Planned: integrate and runtime-test Cefrium before enabling it. Normal browsing may prefer Cefrium; Private/Guest remain GeckoView by default. Only safe top-level GET handoff may occur; POST requests and bodies must never be replayed.

## Phase 9 — Offline pages and Data Saver

Planned: complete resource snapshots, offline verification and real transferred-byte measurements. No estimates presented as measured savings.

## Phase 10 — Video and media

Planned: real video PiP, playback lifecycle handling and recovery per engine.

## Phase 11 — Desktop and iOS

Planned: packaged Windows/Linux/macOS Qt WebEngine builds and a packaged iOS WKWebView app, with platform capability differences documented.

## Phase 12 — Release quality

Planned: physical-device and BrowserStack regression tests, 4 GB RAM performance, security and recovery testing, signing, reproducible release builds and release documentation.

## Architecture rules

- Choose languages per component; the proposed language list is guidance, not a constraint.
- No extensions are planned or to be reintroduced.
- No VPN/Tor or second-engine claims without real routing/integration and tests.
- Protect `main`; implement on feature branches and merge only after required checks and review pass.
