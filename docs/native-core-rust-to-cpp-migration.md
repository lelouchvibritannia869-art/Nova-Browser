# Nova native-core Rust-to-C++20 migration

## Supervised toolchain

The isolated workflow `.github/workflows/native-core-migration-lab.yml` evaluates three open-source projects without changing the shipping Android implementation:

- [rusty-cpp](https://github.com/shuaimu/rusty-cpp), pinned to commit `94baa1d97923ac94cf6eea8970f1f1bb64825fe6`, builds its Rust-to-C++20 transpiler and C++ ownership/lifetime checker, then attempts to translate the real `crates/nova-core` crate. Generated files are retained as a CI artifact for review.
- [CXX](https://github.com/dtolnay/cxx) is exercised as a temporary, tested Rust/C++ bridge. It is an interoperability layer, not a source-to-source converter.
- [Corrosion](https://github.com/corrosion-rs/corrosion), pinned to `v0.6.1`, is exercised in a standalone CMake smoke project. It integrates Cargo crates into CMake; it does not translate Rust.

The handwritten candidate core is C++20 and uses [Ada URL](https://github.com/ada-url/ada), pinned to commit `c30382ee3fd4cb05be2d8302113ef172d60d064f`. Ada is a WHATWG URL parser, not a claim of automatic Rust URL crate equivalence. Shared fixtures are run against both the existing Rust implementation and the C++ candidate.

## Migration gates

1. Keep the Rust implementation and tests as the behavioral oracle.
2. Review all transpiler diagnostics and generated modules; do not accept generated output without inspection.
3. Port URL resolution and engine-handoff validation while preserving the existing JNI navigation symbol and introducing a versioned C ABI for the candidate.
4. Run the shared navigation and handoff fixtures against both implementations; expand them for edge cases and malformed UTF-8.
5. Verify allocation/free ownership, errors, ABI versioning, and the JNI/Kotlin boundary.
6. Build the C++ candidate for `arm64-v8a`, `armeabi-v7a`, and `x86_64`; compare release microbenchmarks on identical inputs.
7. Remove Rust from Android builds only after parity, ABI, and benchmark gates pass. Keep Rust reference tests until the migration is accepted.

## Current safety boundary

The Android JNI target still links the Rust core. CMake also builds the C++ candidate for each configured Android ABI, but it is not yet the shipping implementation. The migration lab is an evaluation, not proof of physical-device behavior or production readiness. CXX and Corrosion remain isolated from the app's production dependency graph.
