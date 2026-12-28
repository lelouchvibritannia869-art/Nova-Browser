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


## Phase 3 — native networking and relay policy core

The C++20 core now owns deterministic Guest Tor route selection, request-gate decisions, and relay admission. Guest mode can select only the authenticated relay when Tor is verified, the service is bound, the SOCKS port is valid, and the relay is running. Loss, invalid ports, unbound service, and unknown mode values fail closed. JNI exposes these decisions to the Kotlin request-gate and relay adapters. Socket accept/pump workers, Android service binding, GeckoView proxy configuration, and HTTP/SOCKS wire I/O remain in Kotlin because they depend on Android/JVM lifecycle and APIs; no duplicate native socket relay was introduced.

## Phase 4 — native identity and isolation state core

The native core validates canonical destination-site keys, owns monotonic generation advancement with overflow rejection, and provides stale-generation comparison. The Kotlin relay uses these operations for destination-site identity keys and navigation/rotation invalidation. HMAC-SHA256 site-identity derivation now uses pinned Mbed TLS in the native core; Nova does not introduce handwritten cryptography. Ephemeral RSA-PSS/OAEP and AES-GCM session bootstrap remain on platform crypto APIs. This preserves the established destination-site (eTLD+1) model, private-suffix behavior supplied by Guava's Public Suffix List, .onion destination handling, and remote DNS through SOCKS domain-address forwarding.

The C ABI is now version 2. Native tests cover route matrices, fail-closed request policy, relay admission, generation overflow/staleness, and site-key validation. Android CI verifies the new JNI exports for all configured ABIs. These phases do not claim top-level-site partitioning: GeckoView's proxy API still does not expose the initiating top-level origin to the relay. They also do not establish physical-device packet-level leak resistance or Tor Browser equivalence.


Phase 3 also moves the non-resolving destination-host policy into C++: strict IPv4/IPv6 parsing, mapped/compatible IPv4 normalization, private/loopback/link-local/CGNAT/multicast rejection, malformed numeric-address rejection, and local-name rejection. Kotlin performs Android's IDNA conversion and delegates the canonical ASCII host to JNI. The JVM-only fallback remains for local unit tests when the Android native library is unavailable.

Phase 4 also derives the per-destination SOCKS isolation username in native code using Mbed TLS HMAC-SHA-256. The 256-bit session nonce remains the HMAC key and the canonical destination-site key remains the message, preserving the existing wire identity. Digest scratch memory is zeroized after encoding. Mbed TLS is pinned to the 3.6.2 release and used as a vetted crypto implementation; RSA-PSS/OAEP and AES-GCM relay bootstrap remain on Android/JVM providers.