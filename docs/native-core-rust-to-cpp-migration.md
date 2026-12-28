# Nova native-core Rust-to-C++20 migration

## Supervised toolchain

The isolated workflow `.github/workflows/native-core-migration-lab.yml` evaluates three open-source projects without changing the production Android build:

- [rusty-cpp](https://github.com/shuaimu/rusty-cpp), pinned to commit `94baa1d97923ac94cf6eea8970f1f1bb64825fe6`, builds its Rust-to-C++20 transpiler and C++ ownership/lifetime checker, then attempts to translate the real `crates/nova-core` crate. The generated files are retained as a CI artifact for review.
- [CXX](https://github.com/dtolnay/cxx) is exercised as a temporary, tested Rust/C++ bridge. It is an interoperability layer, not a source-to-source converter.
- [Corrosion](https://github.com/corrosion-rs/corrosion), pinned to `v0.6.1`, is exercised in a standalone CMake smoke project. It integrates Cargo crates into CMake; it does not translate Rust.

These tools are intentionally kept out of the shipping app until their value and compatibility are demonstrated. The CXX/Corrosion smoke project is isolated under `tools/native-migration-lab` and is not part of Android Gradle builds.

## Migration gates

1. Preserve the current Rust implementation and its tests as the behavioral oracle.
2. Review every transpiler diagnostic and generated module; never accept generated output without inspection.
3. Port URL parsing/resolution and engine-handoff validation while preserving the current C ABI and Kotlin/JNI contract.
4. Add shared golden vectors and differential tests that execute the Rust and C++ implementations on the same inputs.
5. Verify UTF-8, ownership, allocation/free behavior, null handling, errors, and ABI versioning.
6. Build the Android native library for `arm64-v8a`, `armeabi-v7a`, and `x86_64`; run host tests and reproducible benchmarks.
7. Remove Rust from Android builds only after parity, ABI, all-ABI build, and benchmark gates pass. Keep the Rust reference tests available until the migration is accepted.

## Important constraints

RustyCpp emits C++20 modules and its documentation calls for a Clang toolchain with C++20 module support; that does not establish compatibility with Nova's Android NDK/CMake toolchain. The CI lab is an evaluation, not proof of Android compatibility. The C++ replacement must not silently substitute a different URL parser behavior. No production Rust dependency is removed by this toolchain setup.
