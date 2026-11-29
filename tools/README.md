# Development tools

Python coordinates repository checks, packaging and test orchestration. It is not a
mandatory runtime dependency.

Checks: cargo test --workspace; npm --prefix web test; gradle :app:assembleDebug.
Desktop requires Qt 6 WebEngine and CMake. iOS requires Xcode and an iOS app target.
