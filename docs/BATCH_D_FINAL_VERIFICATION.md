# Batch D — final verification and release readiness

Batch D is the final verification layer for the Batch A/B/C feature stack and Phases 1–12. Last updated: 2026-12-18. It distinguishes automated repository checks from acceptance that requires external credentials, a physical device, or a second authenticated device. A green CI result alone is not a release certification.

## Automated checks

- Android JVM unit tests and the full API 35 emulator instrumentation suite.
- ABI-split debug and release APK generation; each release APK must remain at or below 250 MB.
- Shared Rust/core tests, repository structure checks, web checks, CodeQL and CodeRabbit review.
- Linux/Windows desktop CI and macOS/iOS Simulator CI (the iOS artifact is an unsigned simulator build, not an App Store IPA).
- Phase 1–12 acceptance-document consistency check and a credential-readiness report that never prints secret values.
- GitHub Actions runs the full API 35 emulator instrumentation suite on PRs; BrowserStack is optional and is not used.

## External acceptance gates — not satisfied by source code or CI alone

| Gate | Required evidence | Current state at 2026-12-18 |
|---|---|---|
| Optional BrowserStack smoke | Not required; GitHub Actions API 35 emulator instrumentation is the automated browser smoke path | Not used; no BrowserStack credentials are needed |
| Signed Android release | `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEY_ALIAS`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_PASSWORD`; verify signature on produced APK | Blocked: signing secret names are not configured; current artifacts are unsigned |
| Physical Android acceptance | Install and test on Android 10+ and the 4 GB target device | Pending: requires the actual phone |
| Email OTP | Working Supabase SMTP provider and observed email delivery | Pending: dashboard/provider configuration and delivery test required |
| Two-device sync | Restore with the same recovery passphrase and verify concurrent-update conflict behavior on two devices | Pending: two authenticated devices required |
| Autofill, downloads and file picker | Real login forms, interrupted downloads, uploads and storage permission flows | Pending: device acceptance required |
| Offline pages and Data Saver | Airplane-mode replay, capture-gap reporting and measured byte behavior | Pending: device acceptance required |
| Video/PiP | Real playback, rotation, background audio, PiP entry/exit and renderer recovery | Pending: device acceptance required |
| Desktop/iOS distribution | Desktop package validation; Apple signing before iOS device distribution | CI/Simulator checks only; Apple signing and physical acceptance pending |

## Explicit product limitations retained

- Secure DNS is not a VPN or Tor route.
- BrowserStack or emulator checks do not replace physical-device testing.
- Offline archives are not complete for every engine or every dynamic resource; GeckoView offline capture remains future work.
- Reverse GeckoView-to-Cefrium handoff and complete per-site privacy parity remain future work.
- The current iOS target is an unsigned starter, not App Store-ready or feature-parity complete.

## Definition of done

Batch D is release-accepted only when all required CI checks pass on the final `main` candidate, the APK size gate passes, the Android release is signed and verified, and the physical-device / SMTP / two-device acceptance gates above have evidence. BrowserStack is optional and is not a release prerequisite. Missing secrets or unavailable devices are recorded as blockers, never silently skipped or reported as success.
