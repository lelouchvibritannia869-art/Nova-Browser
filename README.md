# Nova Browser

Nova is a cross-platform browser project built from shared policy/core components and platform-native shells.

## Current rebuild status

This repository is an active foundation, not yet a feature-complete browser.

| Platform | Current shell | Engine |
| --- | --- | --- |
| Android | Kotlin app, C++ JNI bridge, shared Rust core | GeckoView |
| Windows / Linux / macOS | Qt Widgets desktop shell | Qt WebEngine |
| iOS | SwiftUI shell | WKWebView |

Engine implementations are platform-specific. The project does not claim identical rendering engines or feature parity across platforms.

## Shared core

The Rust nova-core crate provides URL resolution and conservative top-level engine-handoff validation. Android builds it as a native library through the C ABI/JNI bridge. Python scripts are development tooling only and are not shipped in the app.

## Android build requirements

JDK 17, Android SDK 36, NDK 27.2.12479018, CMake 3.22.1, Rust stable, and cargo-ndk.

Build Rust for arm64-v8a, armeabi-v7a, and x86_64, then run the Gradle task :app:assembleDebug. The Android Gradle configuration is restricted to those same three ABIs.

## Desktop build

Install Qt 6 with Widgets and WebEngineWidgets, configure platforms/desktop with CMake, then build the generated project.

## iOS build

Open platforms/ios/NovaApp.swift in an Xcode iOS App target. iOS uses WKWebView in accordance with Apple's platform requirements.

## Security and product claims

- Engine handoff is limited to top-level HTTP(S) GET navigation and rejects URLs containing embedded credentials.
- Private/guest tab descriptors are excluded from normal-session persistence.
- No VPN, Tor routing, extension support, or production Cefrium engine is claimed by this foundation.
- Complete offline snapshots, cross-device sync, production-grade content blocking, and complete desktop/iOS packaging still require implementation and tests.

## Validation

Run the Python repository validator, web npm tests, and cargo workspace tests in their respective directories.
