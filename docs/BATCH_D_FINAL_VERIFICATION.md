# Batch D — final verification and release readiness

Batch D is the final verification layer for the Batch A/B/C feature stack and Phases 1–12. It distinguishes automated repository checks from acceptance that requires external credentials, a physical device, or a second authenticated device. A green CI result alone is not a release certification.

## Automated checks

- Android JVM unit tests and GitHub Actions emulator instrumentation.
- ABI-split debug and release APK generation; each release APK must remain at or below 250 MB.
- Shared Rust/C++ core tests, native static analysis, repository structure checks, web checks and CodeQL.
- Linux/Windows desktop CI and macOS/iOS Simulator CI. The iOS artifact is an unsigned Simulator build, not an App Store IPA.
- Phase 1–12 acceptance-document consistency check and a credential-readiness report that never prints secret values.
- Pull requests build ABI-split release APKs without repository secrets, generate a one-run signing key, sign installable preview APKs, enforce the size gate and upload a SHA-256 manifest. The temporary key is not uploaded or committed.
- BrowserStack is optional and is not required for automated CI.

## External acceptance gates — not satisfied by source code or CI alone

| Gate | Required evidence | Current state |
|---|---|---|
| Optional BrowserStack smoke | Not required; GitHub Actions emulator instrumentation is the automated browser smoke path | Not used; no BrowserStack credentials needed |
| Production-signed Android release | Stable keystore and alias/password secrets; verify signature on produced APK | Not configured by user; CI creates one-run ephemeral preview signatures instead |
| Physical Android acceptance | Install and test on Android 10+ and the 4 GB target device | Pending; intentionally excluded from this work |
| Email OTP | Working Supabase SMTP provider and observed email delivery | Pending external provider configuration |
| Two-device sync | Restore with the same recovery passphrase and verify concurrent-update conflict behavior on two devices | Pending two authenticated devices |
| Autofill, downloads and file picker | Real login forms, interrupted downloads, uploads and storage permission flows | Pending device acceptance |
| Offline pages and Data Saver | Airplane-mode replay, capture-gap reporting and measured byte behavior | Cefrium archive and Gecko/Cefrium request blocking implemented; full device acceptance pending; Gecko archive and Gecko byte accounting unsupported |
| Video/PiP | Real playback, rotation, background audio, PiP entry/exit and renderer recovery | Source wiring present; device acceptance pending |
| Desktop/iOS distribution | Desktop package validation; Apple signing before iOS device distribution | CI/Simulator checks only; Apple signing and physical acceptance pending |

## Explicit product limitations retained

- Secure DNS is not a VPN or Tor route.
- BrowserStack or emulator checks do not replace physical-device testing.
- Offline archives are not complete for every engine or every dynamic resource; GeckoView offline capture remains future work.
- GeckoView Data Saver blocks optional image/media/speculative resource types, but Gecko per-page byte accounting is not claimed.
- Reverse GeckoView-to-Cefrium handoff and complete per-site privacy parity remain future work.
- The current iOS target is an unsigned starter, not App Store-ready or feature-parity complete.
- Ephemeral preview signing makes an APK installable without secrets, but the key is discarded after the workflow. A subsequent preview cannot update it in place; uninstall the previous preview first.

## Definition of done

Batch D is release-accepted only when all required CI checks pass on the final `main` candidate, the APK size gate passes, production-signed Android output is verified if production distribution is required, and the physical-device / SMTP / two-device acceptance gates have evidence. BrowserStack is optional and is not a release prerequisite. Missing secrets or unavailable devices are recorded as blockers, never silently skipped or reported as success.
