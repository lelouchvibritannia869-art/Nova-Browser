# Nova Browser roadmap

Last audited: 2026-12-06 against Find in Page PR #105 at `d469409`, based on `main` at `d0ba5e7`. Status reflects source and CI, not physical-device acceptance.

## Current source baseline

The Android source includes the dual-engine browser shell, Normal-tab Cefrium default, isolated GeckoView Private and Guest modes, verified embedded Guest Tor routing, local bookmarks/history/downloads, a Cefrium-only offline archive and Data Saver, password vault/Autofill, AI providers and user-started browser-agent phases 1–4. The app also includes on-demand RSS/news, Nova Flow sharing, and engine-native Find in Page for Cefrium and GeckoView. The initial implementation passed Android debug build and unit tests, CodeQL, shared-core checks, and desktop/iOS CI. Navigation invalidation and accessibility fixes are under fresh CI validation; physical-device find behavior remains unverified.

See [Phase status](PHASE_STATUS.md), [Phase 2 feature audit](PHASE2_OPERA_FEATURES.md), and [product decisions](PRODUCT_DECISIONS.md) for feature boundaries. An implementation in source is not production acceptance.

## Priority 0 — physical and release acceptance

- Verify install, cold start, navigation, search, tab/session restore, file chooser, downloads, Autofill, Private/Guest storage isolation, Guest Tor startup/disconnect, offline replay, Data Saver, Find in Page, media and PiP on Android 10+ devices, including the 4 GB target.
- Exercise accessibility, keyboard/IME behavior, system bars, permissions and error recovery on the target devices.
- Test email OTP with a configured SMTP provider, and test encrypted sync/restore/conflicts on two devices. Live Supabase schema, RLS, RPC and SMTP configuration were not verified in this audit.
- Run the configured BrowserStack smoke workflow when its credentials and app artifact are available.
- Configure Android signing secrets and verify signed release APKs. Release builds without them are unsigned and are not store-ready.
- Validate desktop packages and the iOS Simulator archive; configure Apple signing before device distribution.

## Priority 1 — privacy and engine gaps

- Keep Private and Guest on GeckoView with distinct ephemeral profiles; keep Guest Tor fail-closed and verify actual DNS/WebRTC behavior on device.
- Improve Cefrium/Gecko per-site cookie, JavaScript, tracker and GPC parity only where each engine exposes reliable controls. Do not imply a unified site-permission manager exists.
- Keep offline save explicitly limited to Cefrium Normal tabs until GeckoView and dynamic-resource capture can be made safe and verifiable.
- Add reverse GeckoView-to-Cefrium handoff only when request-method safety can be proven.
- Expand offline coverage for lazy/dynamic resources and service-worker content without replaying unsafe requests.
- Keep 1VPN browser-scoped. Android-wide VPNService would require provider/server integration, credential handling and DNS/WebRTC leak validation.

## Priority 2 — browser experience and data accounting

- Verify Reading List persistence, search, read/unread state and removal on device. It is local to Normal mode and does not claim offline availability; offline snapshots remain a separate Cefrium-only feature.
- Add split view only with a tested lifecycle and a memory budget suitable for 4 GB devices.
- Add a unified site-permission and revocation surface only after both engines can report and revoke equivalent permissions.
- Extend Data Saver only with engine-specific accounting that distinguishes received bytes from measured avoided transfer; add session/cumulative totals before claiming them.
- Continue improving media and PiP recovery per engine without claiming identical playback or DRM support.

## Priority 3 — AI and account quality

- Keep provider and model support grounded in live API contracts; model names remain editable and provider-specific failures must be visible.
- Preserve cancellation, key rotation and usage reporting only where the provider exposes reliable usage data.
- Keep page extraction on-demand, treat page text as untrusted, and never persist Private/Guest conversations.
- Keep Private/Guest AI actions unavailable where their provider traffic cannot follow the selected route.
- Preserve local-only search suggestions by default; any online suggestions must be opt-in with clear query-sharing disclosure.

## Priority 4 — performance and maintainability

- Profile startup, tab switching, engine teardown and memory pressure on 4 GB Android devices. Keep the live native-engine cap conservative without sacrificing recovery.
- Keep Gradle, NDK, Rust and SDK versions aligned with CI, and make local build instructions reproducible.
- Expand desktop/iOS only with platform-specific UX and tests; do not claim Android feature parity.
- Add real-device regression automation only when the target device and credentials are configured.

## Explicit non-claims

1VPN is a browser-scoped proxy, not Android-wide VPNService. Guest Tor is not Tor Browser equivalence and has not passed an anonymity audit. Nova does not claim complete ad blocking, complete DNS/WebRTC protection, full per-site privacy parity, complete offline copies for every engine, reverse engine handoff, or production-verified media behavior on every Android device.

## Batch E — optional browser experience features (2026-12-01)

- Added on-demand AI image generation using the locally stored user API key; generated images are saved to Pictures/Nova. Prompts go to the selected provider and are not stored in Nova chat history. Requests are disabled on Guest/Tor and 1VPN routes because the provider connection does not inherit those routes.
- Added an explicit-on-demand Google News RSS reader for India, World, Sports and Cricket. Feed requests are not scheduled or backgrounded; Guest/Tor and 1VPN routes are blocked because RSS uses a direct app connection.
- Expanded Share page into Nova Flow: a user-triggered Android Sharesheet action for sending a page title, web link and optional note to another app/device. Nova does not retain a Flow history or claim automatic cross-device Nova sync. Guest mode warns that the link leaves the Tor route.
- Unit tests cover feed URL policy and safe Flow share payload construction. Physical device acceptance and live provider/RSS network tests remain part of release validation.
