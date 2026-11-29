# Development tools

Python coordinates repository checks, packaging and test orchestration. It is not a
mandatory runtime dependency.

Checks: cargo test --workspace; npm --prefix web test; gradle :app:assembleDebug.
Android JNI builds require Rust targets, cargo-ndk, Android NDK 27.2 and CMake 3.22.1.
Desktop requires Qt 6 WebEngine and CMake. iOS requires Xcode and an iOS app target.
