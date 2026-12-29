# Nova Browser — verified phase status

Last updated: 2026-12-29 against the current PR #258 head. This record separates source implementation, automated validation and physical-device acceptance. A green build is not a substitute for target-device testing.

| Phase | Implemented in source | Remaining verification / work |
|---|---|---|
| 1 — Build and architecture | Android/Kotlin shell, C++20 navigation core, JNI/CMake bridge and ABI-split Android builds. | Physical install, launch and performance testing on Android 10+ and the 4 GB target. |
| 2 — Core browsing | Nova start page, search providers, navigation, history/bookmarks, downloads, sharing, failure feedback and native Find in Page in Cefrium and GeckoView. | Physical navigation, file picker, upload/download and TalkBack acceptance. |
| 3 — Tabs and sessions | Cefrium is the default for Normal tabs. Private and Guest use GeckoView with separate ephemeral profiles; Guest Tor has no direct fallback. Normal tabs persist and restore. | Physical storage-isolation, session-restore, cleanup and memory-pressure validation. |
| 4 — Bookmarks, history, Reading List and downloads | Local repositories/UI, shared history, Reading List, download records and encrypted sync participation for eligible browser state. | Large-history, interrupted-download, scoped-storage and recovery checks on device. |
| 5 — Password vault and security | Android Keystore AES-GCM vault, credential-gated unlock, password generator, HTTPS-only origins and origin-bound Autofill. | Real login-form Autofill/save prompts and keyguard interaction on device. |
| 6 — Account and cloud sync | Supabase email OTP client, encrypted recovery bundle, conflict handling, browser-only WorkManager sync and owner-scoped RLS migration. | Live SMTP OTP delivery and two-device restore/conflict acceptance. These do not require repository signing secrets. |
| 7 — Nova Shield | Gecko tracking protection, GPC/fingerprinting preferences, secure DNS, Cefrium best-effort filtering, browser-scoped 1VPN and Guest-only Tor route. | Physical route validation. 1VPN is not Android-wide VPNService; Tor Browser equivalence and full privacy parity are not claimed. |
| 8 — Multiple engines | Common browser-engine contract, Cefrium Normal default, GeckoView Private/Guest, safe GET-only Cefrium-to-Gecko fallback, rollback and isolated storage. | Physical lifecycle and fallback validation; reverse Gecko-to-Cefrium handoff remains future work. |
| 9 — Offline pages and Data Saver | Cefrium Normal-tab GET resource archives with SHA-256 verification, offline replay, bounded capture and gap reporting. Data Saver blocks optional image, image-set, media and speculative/prefetch subresources in both Cefrium and GeckoView. | GeckoView offline archives and service-worker/authenticated POST capture remain unsupported. Gecko per-page byte accounting is not claimed; dynamic resources can be missed. |
| 10 — Video and PiP | GeckoView media-session events and Cefrium media detection feed the shared PiP lifecycle. PiP is Normal-mode-only; Private and Guest are excluded. | Real playback, captions, rotation, backgrounding, PiP entry/exit and renderer recovery on device. |
| 11 — Desktop and iOS | Qt WebEngine desktop targets and SwiftUI/WKWebView iOS starter with resolver tests and platform CI. | Finish current Linux/Windows/macOS/iOS CI matrix. iOS output is an unsigned Simulator artifact, not an App Store IPA; feature parity is not claimed. |
| 12 — Release quality | Native parity/security checks, Android CI, emulator instrumentation, CodeQL, platform CI, 250 MB per-APK gate and PR preview-signed release artifacts with SHA-256 manifest. | Finish current-head CI and merge review. Ephemeral preview signing is not a stable production signature; production signing requires a keystore. Physical-device, SMTP and two-device acceptance remain separate. |

## Latest non-device work

- GeckoView Data Saver uses the existing privileged WebExtension/native policy bridge. It blocks image, image-set, media and speculative/prefetch requests while preserving main documents, scripts, styles, fonts and XHR.
- Pull requests build ABI-split release APKs without repository signing secrets. A one-run temporary key signs the preview APK so it can be installed; the key is not uploaded or committed. The artifact is labelled `ephemeral-preview-signed` and includes `SHA256SUMS.txt`.
- Because the preview key is discarded after the run, a later preview build cannot update that installation in place; uninstall the previous preview first. This is not a stable production signature or a Play Store-ready release.
- Only a manually dispatched run on `main` with all four production signing secrets can create a production-signed artifact.
- The macOS/iOS matrix's first macOS job attempt was cancelled before runner allocation. A standard workflow rerun was started; treat it as pending CI, not a source test pass. No physical-device tests are represented here.

## Explicit product boundaries

- Offline archives are currently Cefrium Normal-tab-only. GeckoView session-state persistence is not an offline archive; an HTML-only substitute would falsely imply resource completeness.
- Data Saver request blocking in GeckoView does not provide measured per-page byte savings.
- 1VPN is a browser-scoped proxy, not Android-wide VPNService. Guest Tor is not claimed to be Tor Browser-equivalent.
- Private and Guest storage are not shared with Normal tabs.
- Physical-device acceptance is deliberately excluded from this non-device work.

## External release gates

- Live Supabase SMTP/email OTP delivery and two-device encrypted sync acceptance.
- Physical Android 10+/4 GB target testing and real media/PiP, Autofill, offline and download behavior.
- Production-signed Android distribution requires signing secrets; without them, CI produces ephemeral-preview-signed APKs for install testing only.
- Apple signing is required for iOS device/App Store distribution. BrowserStack is optional and not required for CI.

Changes remain subject to protected-branch checks and review. No branch-protection bypass is used.
