# Blood Android integration spike

**Status:** Phase 3 JNI/APK packaging spike.
**Production navigation:** unchanged; the prototype is not yet a source of runtime policy decisions.

## Integration boundary

- Blood exports the pure Guest Tor readiness predicate from the ARM64 cdylib.
- Nova's existing C++ JNI library links the Blood cdylib only when the generated ARM64 library is present.
- When the library is linked, C++ uses a strong symbol reference so the linker cannot discard the dependency under `--as-needed`; when absent, the weak optional reference keeps non-Blood and unsupported-ABI builds loadable.
- A Kotlin test adapter calls a narrow JNI method. The JNI wrapper returns -1 if the Blood library is absent.
- The instrumentation test verifies false/true behaviour on ARM64 and skips on ABIs for which Blood 0.0.27 does not publish an Android target.
- No existing Kotlin navigation, Tor, GeckoView, Cefrium, vault or networking behaviour is replaced by this spike.

## Build

The workflow builds the Rust core for all currently packaged Android ABIs, compiles the Blood policy library for android-arm64, places it in app/src/main/jniLibs/arm64-v8a, then builds the existing debug APKs. It verifies the APK contains libnova_policy.so.

## Limits

APK packaging and JNI compilation are not a physical-device runtime test. The instrumentation test is compiled by the Android project but requires an ARM64 Android emulator/device to execute. The C++ JNI adapter, Kotlin test adapter, Gradle, manifest and CMake remain platform glue for now. The next work must reduce this boundary only when Blood can safely and completely replace it.
