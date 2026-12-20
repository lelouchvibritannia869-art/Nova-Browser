# Development tools

Python coordinates repository checks, packaging and test orchestration. It is not a mandatory app runtime dependency.

## Repository checks

- `cargo test --workspace`
- `npm --prefix web test`
- `gradle :app:testDebugUnitTest`
- `gradle :app:assembleDebug`
- `python tools/validate_repo.py`

Android JNI builds require Rust targets, cargo-ndk, Android NDK 27.2 and CMake 3.22.1. Desktop requires Qt 6 WebEngine and CMake. iOS requires Xcode and an iOS app target.

## Maintainability reports

Run `python tools/report_code_hotspots.py` to see the largest source files, line totals by repository area/language, and Kotlin package/folder mismatches.

- `--threshold 400` changes the informational hotspot threshold.
- `--strict` returns a failing exit code while hotspots or Kotlin package/folder mismatches remain.

The report is intentionally informational by default. Use it to guide incremental extraction; do not mechanically split code just to satisfy a line count.
