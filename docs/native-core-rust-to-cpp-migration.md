# Nova native-core Rust-to-C++20 migration

## Supervised toolchain

The isolated workflow `.github/workflows/native-core-migration-lab.yml` evaluates three open-source projects without trusting their output blindly:

- [rusty-cpp](https://github.com/shuaimu/rusty-cpp), pinned to commit `94baa1d97923ac94cf6eea8970f1f1bb64825fe6`, builds its Rust-to-C++20 transpiler and ownership/lifetime checker, then attempts to translate the real `crates/nova-core` crate. Generated output is retained as a CI artifact for review.
- [CXX](https://github.com/dtolnay/cxx) is exercised as a temporary Rust/C++ bridge. It is interoperability tooling, not a source-to-source converter.
- [Corrosion](https://github.com/corrosion-rs/corrosion), pinned to `v0.6.1`, is exercised in a standalone CMake smoke project. It integrates Cargo with CMake; it does not translate Rust.

The production C++20 core uses [Ada URL](https://github.com/ada-url/ada), pinned to commit `c30382ee3fd4cb05be2d8302113ef172d60d064f`. Ada is a WHATWG URL parser; shared fixtures compare its behavior with the existing Rust `url` crate implementation.

The seven supervised open-source components are RustyCpp, CXX, Corrosion, Ada URL, Clang-Tidy, Cppcheck, and ClangFormat. The first three are isolated migration/build experiments; Ada URL is the production parser; the final three provide static analysis and an advisory formatting report. No tool's generated output is applied automatically.

### RustyCpp evaluation decision

The generated artifact was inspected rather than copied into the Android source. It is **not production-usable**:

- It leaves an unresolved hand-override TODO for the external Rust `url` crate and reports that the Rust `#[cfg(test)]` module was omitted.
- Its generated CMake project requests C++23, while Nova's Android native target is C++20.
- It emits only the older NUL-terminated navigation C ABI and does not implement the new length-aware entry points or exported handoff-validation bridge.
- It contains unsafe FFI markers and unsupported-conversion placeholders that require manual review.

The migration therefore uses the independently implemented and parity-tested C++20/Ada URL core. RustyCpp remains an evaluation aid only; its generated module is rejected and is not linked into Nova. The CI summary explicitly reports unresolved hand slots or a C++23 requirement so a successful transpiler build cannot be mistaken for a safe migration.

## Software migration

1. Established a versioned C ABI in `native/include/nova_core.h`.
2. Ported URL/navigation resolution and engine-handoff validation to `native/core/nova_core.cpp`.
3. Added shared navigation and handoff fixtures executed independently by both the Rust reference tests and C++ tests; Release-mode C++ tests explicitly retain assertions.
4. Added length-aware UTF-8 C ABI entry points, NUL/invalid-UTF-8 rejection, explicit allocation/free ownership, and JNI UTF-16/UTF-8 conversion.
5. Added a JNI ABI-version handshake, exposed both native navigation resolution and native engine-handoff validation, and preserved the Kotlin `NovaCore.resolveNavigation` API.
6. Linked the Android JNI library to the C++20 core; Android Gradle packaging and CI build no longer include a Rust static library. The Rust crate remains a host-side reference oracle only.
7. Added matched release microbenchmarks with equivalent C-ABI allocation behavior and Android NDK builds for `arm64-v8a`, `armeabi-v7a`, and `x86_64`.

## Safety boundary

The Rust implementation remains as a host-side parity oracle; it is not included in Android APKs. CXX, Corrosion, and RustyCpp remain CI-only tools. Transpiler output is advisory and must pass review and tests before any use.

The Android build gate uses JDK 25 because the current Cefrium Gradle plugin requires it. A successful CI build does not replace physical-device verification. No physical-device or network-capture claim is made here.
