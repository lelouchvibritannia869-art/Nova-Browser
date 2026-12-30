# Blood Android integration spike

**Status:** Phase 3 JNI/APK packaging and primitive-policy ABI validation.
**Production navigation:** unchanged; the prototypes are not yet a source of production policy decisions.

## Integration boundary

- Blood exports the pure Guest Tor readiness predicate and selected primitive browser policies from the ARM64 cdylib.
- Nova's existing C++ JNI library links the Blood cdylib only when the generated ARM64 library is present.
- When the library is linked, C++ uses strong symbol references so the linker cannot discard the dependency under `--as-needed`; when absent, weak optional references keep non-Blood and unsupported-ABI builds loadable.
- Kotlin test adapters call narrow JNI methods for Guest Tor readiness, memory-budget decisions, Normal-tab engine eviction, PiP eligibility, and safe handoff decisions.
- Blood-native tests and ARM64 instrumentation assertions cover these pure policy primitives. The Kotlin implementations remain the production reference; no runtime caller is switched in this phase.
- GeckoView and Cefrium remain external engine integrations. No engine source is rewritten.

## Build

The workflow builds the Rust core for all currently packaged Android ABIs, compiles the Blood policy library for android-arm64, places it in app/src/main/jniLibs/arm64-v8a, then builds the existing debug APKs. It verifies the APK contains libnova_policy.so.

## Limits

APK packaging and JNI compilation are not a physical-device runtime test. The instrumentation tests require an ARM64 Android emulator/device to execute; other ABIs skip Blood-specific tests and continue using the existing native implementation. The C++ JNI adapter, Kotlin test adapter, Gradle, manifest and CMake remain platform glue. Production call sites are not switched until differential tests and all shipped ABI/runtime gates pass.
