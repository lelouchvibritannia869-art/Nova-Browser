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

## Overview

Nova pairs platform-native shells with a small shared core. On Android it renders with GeckoView today. A `BrowserEngine` abstraction keeps browser logic independent of the rendering engine, so another engine can be integrated and runtime-tested without rewriting the app.

## What works today

- **Android shell** (Kotlin) browsing through GeckoView behind an engine-neutral `BrowserEngine` / `BrowserTab` contract.
- **Tabs and sessions**: normal, Private and Guest tab modes; tab switching, rename, groups, workspaces, normal-tab restore and private/guest exclusion from persisted tab descriptors.
- **Nova start page**: local `data:` start page with search form, quick links and a visible provider selector; opening a new tab does not redirect to an external homepage by default.
- **Low-memory policy**: up to 50 normal tabs are persisted; inactive Gecko sessions are deactivated and only five live engine sessions are retained. An evicted tab reopens at its last URL.
- **Local browser library**: searchable bookmarks with folders, searchable/removable history, and a download manager view with DownloadManager progress/status and cancel/open actions.
- **Session privacy**: Private and Guest sessions use GeckoView private mode with separate per-mode storage contexts. A process-wide registry tracks Activity owners and live tabs. Retired context IDs remain in a durable cleanup journal and cleanup is reissued on later launches; GeckoView exposes no completion callback, so Nova does not claim independently verified erasure. Private/Guest tabs are not persisted as normal tabs or written to normal navigation history.
- **Shared Rust core** (`nova-core`): URL resolution and conservative top-level engine-handoff validation, exposed through a narrow C ABI and an Android JNI bridge.
- **Navigation policy and suggestions** with unit tests.
- **Early desktop (Qt) and iOS (SwiftUI) shells** and a shared web home/navigation prototype.
- **CI**: Android debug build and unit tests, Rust and web tests, repository structure check.

Not implemented yet: Cefrium engine, Tor routing, VPN, extensions (intentionally excluded), production-grade content blocking, complete offline snapshots, measured Data Saver, cross-device sync, password vault and AI assistant. See the [roadmap](docs/ROADMAP.md).

Phase 1–4 implementation is in the current PR. Automated Rust/web/Android tests and APK assembly are being rerun on the latest changes. Physical-device launch and interaction tests are still required; automated build success is not represented as a device test.

## Platforms

| Platform | Shell | Engine |
| --- | --- | --- |
| Android | Kotlin app, C++ JNI bridge, shared Rust core | GeckoView |
| Windows / Linux / macOS | Qt Widgets desktop shell | Qt WebEngine |
| iOS | SwiftUI shell | WKWebView |

Engines are platform-specific. Nova does not claim identical rendering, extension support or feature parity across platforms.

## Quick start (Android)

**Requirements:** JDK 17, Android SDK 36, NDK 27.2.12479018, CMake 3.22.1, Gradle 8.13, Rust (stable) and `cargo-ndk`.

```bash
git clone https://github.com/lelouchvibritannia869-art/Nova-Browser.git
cd Nova-Browser

# Rust targets for the three supported ABIs
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk --locked

# Build the shared core, then the debug APKs
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 build --release -p nova-core
gradle :app:assembleDebug
```

The commands mirror [`android-ci.yml`](.github/workflows/android-ci.yml). APKs are split per ABI (`arm64-v8a`, `armeabi-v7a`, `x86_64`) and land in `app/build/outputs/apk/debug/`.

### Run the tests

```bash
cargo test --workspace            # Rust core
npm --prefix web test             # web prototype
gradle :app:testDebugUnitTest     # Android unit tests
python tools/validate_repo.py     # repository structure check
```

### Desktop and iOS

- **Desktop:** install Qt 6 with Widgets and WebEngineWidgets, configure `platforms/desktop` with CMake, then build the generated project.
- **iOS:** add `platforms/ios/NovaApp.swift` to an Xcode iOS App target. iOS uses WKWebView, as Apple's platform rules require.

## Project layout

```text
app/                 Android app (Kotlin, GeckoView) and JNI/CMake glue
crates/nova-core/    Shared Rust core: URL resolution and navigation-policy primitives
native/              C++ integration boundary for native adapters
platforms/desktop/   Qt desktop shell (CMake)
platforms/ios/       SwiftUI shell (WKWebView)
web/                 Shared home/navigation prototype (HTML, CSS, JavaScript)
tools/               Repository validation and dev automation (Python, not shipped)
docs/                Architecture and roadmap
```

## Design principles

- **Honest claims.** Documentation describes implemented behavior only. Anything else is labeled planned.
- **Engine-neutral.** Browser logic talks to an abstraction, never directly to an engine.
- **Local-first.** Browsing data stays on the device. Cloud sync is not implemented.
- **Conservative handoff.** Only safe top-level HTTP(S) GET navigations without embedded credentials may move between engines. POST bodies and unsupported schemes stay put or are rejected.
- **Small trusted core.** Shared policy lives in a portable Rust crate with no UI or platform APIs.

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [Roadmap](docs/ROADMAP.md)
- [Changelog](CHANGELOG.md)
- [Contributing](CONTRIBUTING.md)
- [Security policy](SECURITY.md)

## Contributing

Contributions are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) first and follow the [Code of Conduct](CODE_OF_CONDUCT.md). For bugs and ideas, [open an issue](https://github.com/lelouchvibritannia869-art/Nova-Browser/issues/new/choose).

## Security

Please do not report vulnerabilities in public issues. Follow [SECURITY.md](SECURITY.md) to report them privately.

## License

Nova Browser is licensed under the [Mozilla Public License 2.0](LICENSE). Third-party components such as GeckoView, Qt and their dependencies keep their own licenses. Nova is an independent project and is not affiliated with or endorsed by Mozilla.
