<div align="center">

# Nova Browser

**A privacy-focused, engine-neutral browser. Android first.**

[![Android CI](https://github.com/lelouchvibritannia869-art/Nova-Browser/actions/workflows/android-ci.yml/badge.svg)](https://github.com/lelouchvibritannia869-art/Nova-Browser/actions/workflows/android-ci.yml)
[![Shared Core CI](https://github.com/lelouchvibritannia869-art/Nova-Browser/actions/workflows/core-ci.yml/badge.svg)](https://github.com/lelouchvibritannia869-art/Nova-Browser/actions/workflows/core-ci.yml)
[![License: MPL 2.0](https://img.shields.io/badge/License-MPL_2.0-brightgreen.svg)](LICENSE)
![Status: pre-alpha](https://img.shields.io/badge/status-pre--alpha-orange)
![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)

</div>

> **Status: pre-alpha.** Nova is an active foundation, not yet a feature-complete browser. This README describes only what the code does today. Planned work lives in the [roadmap](docs/ROADMAP.md).

## Native implementation

The Android JNI library links the versioned C++20 core. Rust `crates/nova-core` is retained only for host-side differential tests and benchmarks; it is not built into or packaged with Android APKs.

## Overview

Nova pairs platform-native shells with a small shared core. Android uses Cefrium 0.22.0 for Normal tabs and GeckoView for isolated Private/Guest tabs. A shared `BrowserEngine` abstraction keeps tab and navigation policy independent of the renderer. Cefrium is pre-1.0; physical-device validation is still required.

## What works today

- **Android shell** (Kotlin) with Cefrium-backed Normal tabs and GeckoView-backed Private/Guest tabs behind an engine-neutral `BrowserEngine` / `BrowserTab` contract.
- **Tabs and sessions**: normal, Private and Guest tab modes; tab switching, rename, groups, workspaces, normal-tab restore and private/guest exclusion from persisted tab descriptors.
- **Nova start page**: local `data:` start page with search form, quick links and a visible provider selector; opening a new tab does not redirect to an external homepage by default.
- **Low-memory policy**: up to 50 normal tabs are persisted; one live engine is retained on devices with 5 GB RAM or less; larger devices may keep two. An evicted tab reopens at its last committed URL, without its in-page back/forward stack. Failed engine closes are retained for retry rather than deleting their storage context.
- **Local browser library**: searchable bookmarks with folders, searchable/removable history, and a download manager view with DownloadManager progress/status and open/cancel actions. Cancel rechecks status and warns about Android's narrow completion race; removing a completed item from Nova's list keeps the downloaded file.
- **Session privacy**: Private and Guest sessions use GeckoView private mode with separate per-mode storage contexts. A process-wide registry tracks Activity owners and live tabs. Retired context IDs remain in a durable cleanup journal and cleanup is reissued on later launches; GeckoView exposes no completion callback, so Nova does not claim independently verified erasure. Private/Guest tabs are not persisted as normal tabs or written to normal navigation history.
- **C++20 native core** (`native/`): URL resolution and conservative top-level engine-handoff validation, exposed through a versioned C ABI and Android JNI. The Rust `nova-core` crate remains a host-side parity oracle only.
- **Navigation policy and suggestions** with unit tests.
- **Early desktop (Qt) and iOS (SwiftUI) shells** and a shared web home/navigation prototype.
- **Offline pages (Cefrium Normal tabs)**: reload-based GET resource capture, local ZIP archive, SHA-256 verification and offline-only replay. Capture is capped at 25.17 MB/512 resources (24 × 1024 × 1024 bytes) and may be partial for lazy/dynamic sites.
- **Data Saver (Cefrium Normal tabs)**: blocks images, media and prefetches; displays actual received-byte counts and blocked-request counts separately.
- **Privacy controls**: GeckoView native protections; Cefrium EasyList/YouTube filters, JavaScript GPC signals, best-effort entropy reduction and secure DNS modes.
- **Account and sync**: manual encrypted password-vault sync plus opt-in automatic browser-only sync (about every six hours, best-effort) through Supabase. The recovery passphrase is stored locally under Android Keystore protection when auto sync is enabled; vault changes remain manual.
- **Password vault**: Android Keystore-backed AES-GCM storage, device-credential unlock, password generation and Autofill integration.
- **AI assistant**: ChatGPT, Claude, Perplexity, Grok, Gemini, DeepSeek and Kimi; user API keys are encrypted locally, and chat history is per tab. Page text is sent to the selected provider only when the user taps Summarize.
- **CI**: Android unit/instrumentation tests, ABI-split debug/release builds, Rust/web checks, CodeQL, desktop/iOS CI and a manual device smoke workflow (not part of automated CI).

Still incomplete or not production-verified: physical-device acceptance for both engines, complete offline coverage (GeckoView/lazy resources), GeckoView Data Saver, reverse Gecko-to-Cefrium handoff, verified OTP delivery, VPN/Tor routing, per-site privacy parity and production-grade security/performance acceptance. Browser extensions remain intentionally excluded. See the [roadmap](docs/ROADMAP.md).

Feature batches are staged on protected branches and must pass required checks before they are merged to `main`. Physical-device launch, privacy isolation, media/PiP, file chooser, offline and download tests are still required; automated build success is not represented as a device test.

## AI assistant

Nova supports ChatGPT, Claude, Perplexity, Grok, Gemini, DeepSeek and Kimi through user-provided API keys. Keys are encrypted with Android Keystore and sent only to the chosen provider. Page text is extracted only after an explicit Summarize action; Private/Guest chat history is not written to disk.

## Platforms

| Platform | Shell | Engine |
| --- | --- | --- |
| Android | Kotlin app, C++20 native core and JNI | Cefrium (Normal), GeckoView (Private/Guest) |
| Windows / Linux / macOS | Qt Widgets desktop shell | Qt WebEngine |
| iOS | SwiftUI shell | WKWebView |

Engines are platform-specific. Nova does not claim identical rendering, extension support or feature parity across platforms.

## Quick start (Android)

**Requirements:** JDK 25, Android SDK 37.2, NDK 27.2.12479018, CMake 3.22.1 and Gradle 9.7.1. Rust stable is needed only for host-side reference tests.

```bash
git clone https://github.com/lelouchvibritannia869-art/Nova-Browser.git
cd Nova-Browser

# Rust targets for the three supported ABIs
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android

# Build the shared core, then the debug APKs
gradle :app:assembleDebug
```

The commands mirror [`android-ci.yml`](.github/workflows/android-ci.yml). APKs are split per ABI (`arm64-v8a`, `armeabi-v7a`, `x86_64`) and land in `app/build/outputs/apk/debug/`.

### Run the tests

```bash
cargo test --workspace            # Rust reference oracle / parity tests
npm --prefix web test             # web prototype
gradle :app:testDebugUnitTest     # Android unit tests
python tools/validate_repo.py     # repository structure check
```

### Desktop and iOS

- **Desktop:** install Qt 6 with Widgets and WebEngineWidgets, configure `platforms/desktop` with CMake, then build the generated project.
- **iOS:** install XcodeGen, run `xcodegen generate --spec platforms/ios/project.yml` from the repository root, then open `platforms/ios/Nova.xcodeproj`. The generated app target includes both `NovaApp.swift` and `AddressResolver.swift`. iOS uses WKWebView, as Apple's platform rules require.

## Project layout

```text
app/                 Android app (Kotlin, Cefrium + GeckoView) and JNI/CMake glue
crates/nova-core/    Rust reference oracle for host parity tests and benchmarks (not packaged)
native/              C++20 navigation core, versioned C ABI and native adapters
platforms/desktop/   Qt desktop shell (CMake)
platforms/ios/       SwiftUI shell (WKWebView)
web/                 Shared home/navigation prototype (HTML, CSS, JavaScript)
tools/               Repository validation and dev automation (Python, not shipped)
docs/                Architecture and roadmap
```

## Design principles

- **Honest claims.** Documentation describes implemented behavior only. Anything else is labeled planned.
- **Engine-neutral.** Browser logic talks to an abstraction, never directly to an engine.
- **Local-first.** Browsing data stays on the device by default. Normal-tab AI chat history is stored per tab; Private/Guest AI history is memory-only. Password-vault sync is manual; automatic sync is opt-in and updates browser data only, preserving the encrypted vault payload. Offline archives and downloads are not synced.
- **Conservative handoff.** Only safe top-level HTTP(S) GET navigations without embedded credentials may move between engines. POST bodies and unsupported schemes stay put or are rejected.
- **Small trusted core.** Shared Android navigation policy lives in a portable C++20 core with no UI or platform APIs; the Rust implementation remains a host-side behavioral oracle.

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [Roadmap](docs/ROADMAP.md)
- [Product decisions](docs/PRODUCT_DECISIONS.md)
- [Phase 2 browser feature audit](docs/PHASE2_OPERA_FEATURES.md)
- [Changelog](CHANGELOG.md)
- [Contributing](CONTRIBUTING.md)
- [Security policy](SECURITY.md)

## Contributing

Contributions are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) first and follow the [Code of Conduct](CODE_OF_CONDUCT.md). For bugs and ideas, [open an issue](https://github.com/lelouchvibritannia869-art/Nova-Browser/issues/new/choose).

## Security

Please do not report vulnerabilities in public issues. Follow [SECURITY.md](SECURITY.md) to report them privately.

## License

Nova Browser is licensed under the [Mozilla Public License 2.0](LICENSE). Third-party components such as GeckoView, Qt and their dependencies keep their own licenses. Nova is an independent project and is not affiliated with or endorsed by Mozilla.


## Cross-platform and release automation

- **Desktop:** Qt WebEngine builds are packaged by CI for Windows, Linux and macOS. These are early desktop packages, not feature-parity releases.
- **iOS:** XcodeGen generates the SwiftUI/WKWebView project. CI runs resolver tests and uploads an unsigned iOS Simulator app archive; a signed device IPA requires Apple Developer signing assets.
- **Android acceptance:** CI runs offline-snapshot replay and encrypted sync-codec instrumentation tests on an Android emulator. A manually dispatched BrowserStack App Automate workflow covers Activity launch and address-bar rendering on a hosted device when credentials are configured.
- **Android release:** a manually dispatched ABI-split release build emits SHA-256 checksums and signs APKs only when release keystore secrets are configured.
- **Security:** CodeQL remains enabled. GitHub Dependency Review is not enabled because the repository dependency graph is currently unavailable.
