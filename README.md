# Nova Browser

Nova is a cross-platform browser project targeting Android, iOS, Windows, Linux and macOS.

## Shared technology architecture
- Rust: shared browser policy/core, URL validation and portable logic.
- C++: native engine/OS bridges and desktop application integration.
- HTML + JavaScript: shared browser interface.
- Kotlin: Android application and native integrations.
- Swift: iOS application shell using Apple's required WebKit APIs.
- Qt/C++: desktop shell for Windows, Linux and macOS.
- Python: build, packaging and test orchestration; not required at runtime.

## Current implementation status
- Android: initial GeckoView browsing shell in app/.
- Rust: shared core crate with URL resolution and GET-only handoff policy tests.
- Web: responsive UI starter and input validation tests.
- Desktop: Qt WebEngine shell starter.
- iOS: SwiftUI/WebKit shell starter.

These are foundation slices, not a feature-complete browser. Native engine adapters,
secure storage, full tab/session management, offline snapshots, Data Saver, PiP, sync
and platform release packaging remain to be implemented and tested. iOS uses WebKit;
engine parity across platforms is not assumed.

## Build checks
Rust: cargo test --workspace
Web: npm --prefix web test
Android: JDK 17, Android SDK 36, Gradle 8.13; gradle :app:assembleDebug
Desktop: Qt 6 WebEngine and CMake
iOS: Xcode and an iOS app target

See docs/ARCHITECTURE.md for architecture boundaries and constraints.
