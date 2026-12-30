# Blood module layout and migration rules

## Goal

Adopt Blood for Nova-owned logic wherever the compiler, runtime, platform ABI, and target architecture are demonstrably supported. Keep each package small, cohesive, independently testable, and easy for future contributors and automated agents to understand.

## Package boundaries

- Give each bounded domain its own Blood package under `blood/`.
- Keep public APIs small and typed. Prefer pure deterministic functions for policy and decision logic.
- Keep platform I/O, Android framework calls, JNI, and external SDK integration behind narrow adapters.
- Avoid duplicating domain rules in Kotlin, Rust, C++, Swift, and Blood. During migration, designate one implementation as the reference and add parity tests before switching callers.
- Do not introduce a generic framework or compatibility layer unless a concrete integration requires it.

## Required validation for each migrated module

1. Add Blood-native unit tests beside the implementation, using the compiler's supported test mechanism.
2. Cover normal cases, boundaries, invalid inputs, and fail-closed/security-sensitive outcomes.
3. Add differential tests against the existing implementation where the old implementation is still available.
4. Compile the package with the pinned compiler version in CI.
5. Cross-compile every target ABI that the module claims to support and verify exported symbols and linkage.
6. Run the relevant existing Nova unit, integration, and packaging tests before wiring the new implementation into production paths.
7. Record unsupported targets explicitly; keep the existing tested implementation for those targets rather than dropping device support.

## Platform and dependency boundaries

- Android application UI and lifecycle code remains on the supported Android platform stack until Blood has proven framework and runtime support for the required APIs.
- GeckoView and Cefrium are external browser-engine integrations. Keep their supported adapters and SDK boundaries; do not attempt to rewrite upstream engine code as Nova-owned Blood modules.
- Keep TLS, cryptography, operating-system services, and other security-critical platform dependencies on audited, supported implementations until equivalent Blood implementations have been independently reviewed and validated.
- Keep existing desktop, iOS, and web targets supported. A Blood migration on one architecture is not evidence that other targets are supported.

## Explicitly excluded component

The existing password manager is out of scope and must remain untouched. Do not modify its source, tests, credential handling, autofill, storage, encryption, database formats, schemas, or related files as part of this migration.

## Rollout strategy

Migrate one bounded module per pull request. Keep the old implementation available until parity and platform validation pass. Wire production callers only after the relevant checks are green. Do not merge a phase that reduces supported device or architecture coverage, weakens privacy isolation, or changes existing user-visible behavior without an explicit design decision.

## Current status

The current Blood work is a compiler-pinned policy runtime and Android ARM64 native-library packaging integration. Selected deterministic policy callers now use Blood-first dispatch with retained Kotlin fallbacks. This does not establish a completed navigation migration or general Kotlin/Rust replacement; Rust URL resolution and Kotlin search URL encoding remain in their existing layers. ARM64 CI/runtime evidence and all-ABI compatibility gates remain distinct.
