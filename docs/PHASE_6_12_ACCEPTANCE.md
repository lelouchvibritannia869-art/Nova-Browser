# Nova Browser — Phase 6–12 release acceptance

This checklist separates implemented source from automated validation, external configuration and physical-device acceptance. Passing CI does not certify every browser behavior.

## Phase 6 — account and encrypted sync

- Supabase email OTP and client-side encrypted sync are implemented.
- Manual sync can include bookmarks, history, Normal tabs, settings and the unlocked password vault. The recovery passphrase is user-held and never uploaded.
- Opt-in background sync runs approximately every six hours when Android WorkManager has network/battery opportunity. Private/Guest state, downloads and offline archives are excluded.
- The checked-in migration provisions owner-scoped RLS and a timestamp-checked RPC. Backend schema checks do not prove email OTP delivery or two-device restore.
- Live SMTP delivery and two-device restore/conflict acceptance remain external gates. No SMTP credentials are required for the Android CI artifact workflow.

## Phase 7 — Nova Shield

- GeckoView uses native tracking protection; Nova exposes GPC/fingerprinting preferences and secure DNS. Cefrium protections are best-effort and not engine-equivalent.
- 1VPN is a browser-scoped HTTPS proxy for Normal Cefrium tabs, not Android-wide VPNService. Guest mode uses the embedded Tor route and fails closed; Private Gecko sessions remain direct.
- This does not guarantee system-wide DNS/WebRTC or complete per-site privacy parity. Nova does not claim Tor Browser equivalence.

## Phase 8 — engine handling

- Normal tabs use Cefrium by default. Private and Guest sessions use GeckoView in a dedicated process with separate ephemeral profiles. Private is direct; Guest requires the embedded Tor route and never falls back to direct networking.
- Cefrium-to-Gecko fallback is limited to validated HTTP(S) GET navigation and rolls back if Gecko cannot start. POST bodies and form state are not transferred.
- Reverse Gecko-to-Cefrium handoff is not implemented.

## Phase 9 — offline and Data Saver

- Offline capture is limited to Cefrium Normal tabs and resources observed during a page reload/capture window. HTTP 206 partial responses are excluded; HEAD replay has no response body; SHA-256 archive verification is used.
- Lazy/dynamic resources, service workers, authenticated POST state and GeckoView pages are not guaranteed to be archived. Capture can be partial and the UI reports gaps.
- Data Saver blocks optional image, image-set, media and speculative/prefetch requests in Cefrium and GeckoView. Main documents, scripts, styles, fonts and XHR are preserved.
- Gecko per-page byte accounting is not claimed. Blocked-request counts must not be presented as measured byte savings.

## Phase 10 — media and PiP

- GeckoView media-session events and Cefrium page media detection feed the shared PiP lifecycle. PiP entry is restricted to Normal mode; Private and Guest are disabled.
- Validate real video surfaces, captions, rotation, background playback, PiP entry/exit, return-to-tab and renderer recovery on physical devices. Cefrium can miss media inside inaccessible cross-origin frames.

## Phase 11 — desktop and iOS

- Qt WebEngine desktop targets and a SwiftUI/WKWebView iOS starter are included with CI.
- iOS CI creates an unsigned Simulator artifact, not a signed App Store IPA. Desktop/iOS feature parity with Android is not claimed.
- Cross-platform CI must pass on the final PR head; physical platform acceptance is separate.

## Phase 12 — release quality

- Android CI runs unit tests, emulator instrumentation, ABI-split packaging and the 250 MB per-APK size gate.
- CodeQL, shared-core, native security checks and desktop/iOS CI run separately.
- BrowserStack is optional and is not required; GitHub Actions emulator instrumentation is the automated browser smoke path.
- Pull requests build ABI-split release APKs without accessing signing secrets. A one-run temporary key signs the preview artifact so it can be installed; the private key is not uploaded or committed.
- Preview APKs are labelled `ephemeral-preview-signed`; because the key is discarded, uninstall the previous preview before installing a later one. They are not production-signed or Play Store-ready.
- Only a manually dispatched run on `main` with all four production signing secrets may create a stable production-signed artifact.

## Final physical-device checklist (intentionally not performed here)

- Install the arm64 APK on the 4 GB target; verify cold start, search suggestions, Find in Page counts/highlights/navigation, engine selection, tab switching, downloads, uploads and restore.
- Verify Private/Guest cookies, storage, history, AI history and sync exclusion.
- Test Autofill on real login forms and password-save prompts.
- Save an offline page, enable airplane mode and inspect captured resources and gap reporting.
- Test video playback, PiP entry/exit, audio continuity and process recovery.
- Test email OTP, manual encrypted sync, second-device restore and conflict behavior.

Do not mark the release physically accepted until these checks pass.
