# Native migration tools

The Android app ships the C++20 core in `native/` through the stable C ABI and JNI facade.

The Rust `crates/nova-core` implementation remains in the repository only as a host-side behavioral oracle for differential tests and benchmarks. It is not linked into Android APKs; Android builds no longer need a Rust static library.

The isolated migration lab evaluates:

- [rusty-cpp](https://github.com/shuaimu/rusty-cpp): transpiler and Rust-style C++ ownership checker.
- [CXX](https://github.com/dtolnay/cxx): temporary Rust/C++ interoperability bridge.
- [Corrosion](https://github.com/corrosion-rs/corrosion): Cargo integration with CMake.

These tools are CI-only. Their generated output is reviewed and tested; none is trusted to rewrite production code without supervision.

Android build requirements: JDK 25, Android SDK API 37.2, NDK 27.2.12479018, and CMake 3.22.1.

Host parity checks:
```sh
cargo test --manifest-path crates/nova-core/Cargo.toml
cmake -S native -B build/native -DBUILD_TESTING=ON
cmake --build build/native
ctest --test-dir build/native --output-on-failure
```
