# Nova Browser roadmap

Last audited: 2026-12-09 against `main` at `18b12f00`. Phase status distinguishes merged code, open pull requests, CI results and physical-device acceptance.

## Current source baseline

The Android source includes the dual-engine browser shell, Normal-tab Cefrium default, isolated GeckoView Private and Guest modes, verified embedded Guest Tor routing, local bookmarks/history/Reading List/downloads, a Cefrium-only offline archive and Data Saver, password vault/Autofill, AI providers and user-started browser-agent phases 1–4. The app also includes on-demand RSS/news, Nova Flow sharing, and engine-native Find in Page for Cefrium and GeckoView. Find in Page passed Android unit tests, debug/release APK builds, CodeQL, shared-core checks, and desktop/iOS CI; physical-device behavior remains unverified. The Reading List implementation is merged in PR #108; physical-device acceptance remains pending.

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
- Split View is implemented in PR #120 for Normal tabs, with portrait/landscape panes, engine lifecycle forwarding, failed-pane recovery and a preflight engine-budget check. CI and physical-device acceptance remain pending; the feature is not yet in `main`.
- Add a unified site-permission and revocation surface only after both engines can report and revoke equivalent permissions.
- Data Saver PR #111 adds session and lifetime received-byte totals and blocked-request counts for eligible Cefrium Normal network resources. Validate persistence and accounting on-device; do not call received bytes “saved bytes” or infer avoided transfer from blocked-request counts.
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

## Guest Mode Tor mission (in progress)

A deep security engineering mission is auditing Nova Guest Mode against modern
Tor Browser standards (network-routing integrity, fail-closed handling,
fingerprinting resistance, storage isolation, lifecycle/recovery). See
`docs/TOR_BROWSER_PARITY_AUDIT.md` for the gap analysis and
`docs/TOR_GUEST_MISSION_PROGRESS.md` for the mission tracker.

Completed:
- Guest Tor fail-closed handler (`handleTorLoss()`) in
  `IsolatedGeckoActivity.kt`: STATUS_OFF and service-disconnection handling,
  navigation/network suspension, Gecko session deactivation, in-flight
  download/AI cancellation, Guest runtime close, no direct fallback, recovery
  via fresh bootstrap + IsTor=true.
- Recovery lifecycle fix: fail-closed state (`torLost`, `torLossHandled`,
  `guestNavigationSuspended`) is reset only after a verified, successful Tor
  recovery (verified SOCKS exit + IsTor=true); navigation/controls are
  re-enabled only after recovery; failed recovery stays fail-closed.
- AI/download cancellation fix: active planning token and runtime task are
  cancelled, callback generation is bumped to drop stale callbacks, pending
  downloads/exports abandoned; executors are not permanently shut down.
- Destination policy fix: `blocksNonPublicDestination()` blocks loopback,
  unspecified (`0.0.0.0`, `::`), private, link-local, site-local, multicast
  and IPv4-mapped IPv6 for non-direct routes; navigation uses this policy.
- Regression tests in
  `app/src/test/java/com/nova/browser/engine/TorFailClosedTest.kt` and
  `BrowserNetworkLoopbackPolicyTest.kt`.

Outstanding (device-level, requires Android SDK + physical device):
- Network-leak acceptance tests: DNS, IPv6, WebRTC, WebSocket, downloads,
  redirects, background requests, direct-fallback prevention.
- Storage isolation and abnormal-termination cleanup.
- Fingerprinting-resistance assessment on device.

No physical-device tests have been performed; they are explicitly listed as
outstanding, not claimed.

## Batch E — optional browser experience features (2026-12-01)

- Added on-demand AI image generation using the locally stored user API key; generated images are saved to Pictures/Nova. Prompts go to the selected provider and are not stored in Nova chat history. Requests are disabled on Guest/Tor and 1VPN routes because the provider connection does not inherit those routes.
- Added an explicit-on-demand Google News RSS reader for India, World, Sports and Cricket. Feed requests are not scheduled or backgrounded; Guest/Tor and 1VPN routes are blocked because RSS uses a direct app connection.
- Expanded Share page into Nova Flow: a user-triggered Android Sharesheet action for sending a page title, web link and optional note to another app/device. Nova does not retain a Flow history or claim automatic cross-device Nova sync. Guest mode warns that the link leaves the Tor route.
- Unit tests cover feed URL policy and safe Flow share payload construction. Physical device acceptance and live provider/RSS network tests remain part of release validation.

## Guest Tor routing upgrade — eight-phase roadmap

**Status:** Phases 1–7 are implemented in PR #215; phase 8 integration, automated review and CI/merge gates are in progress. Physical-device leak acceptance remains separate. This work builds on Nova's existing Guest Tor implementation and adapts selected architectural ideas from [Veil](https://github.com/nishant-Tiwari24/veil) for Android and GeckoView. It is not a replacement browser or a claim of Tor Browser equivalence.

**Scope and invariants**

- Applies to **Guest Tor mode only**, using GeckoView and its isolated Guest profile.
- Preserve the existing normal-tab Cefrium preference and GeckoView-only Private/Guest architecture.
- Keep Tor browser-scoped; do not introduce Android-wide `VpnService`.
- Do not share cookies, storage, identities, or profile data with Normal or Private modes.
- Never silently fall back to a direct connection when Tor routing is unavailable.
- Reuse existing working Nova components where they meet the requirements; avoid duplicate managers or relays.
- Verify GeckoView and Android capabilities before selecting a custom SOCKS relay or other platform-specific mechanism.

### Eight implementation phases

1. **Audit the existing Tor stack** — inspect daemon/runtime management, GeckoView proxy configuration, SOCKS routing, DNS, Guest profile isolation, control-port support, identity/circuit controls, lifecycle handling, and existing tests. Record verified capabilities, gaps, and components to retain.
2. **Strengthen Tor runtime management** — establish a dedicated lifecycle boundary for startup, bootstrap state, shutdown, crash detection, safe recovery, ownership, and temporary-data cleanup. A listening SOCKS port alone must not mean Tor is ready.
3. **Add per-site circuit isolation** — evaluate Tor SOCKS authentication and GeckoView proxy support; use distinct isolation credentials for unrelated first-party sites while keeping a site's related subresources in the same isolation context. Rotate identities safely and test concurrency. Implement a relay only if the platform's supported proxy path cannot meet the requirement.
4. **Harden fail-closed routing** — block navigation and network activity while Tor is starting, unavailable, crashed, or recovering; prevent direct proxy fallback and ensure routing is re-verified before browsing resumes.
5. **Strengthen network leak protection** — validate remote DNS behavior, WebRTC, QUIC/UDP, IPv4/IPv6, proxy bypass, referrers, prefetch/speculative connections, background requests, and onion-service routing. Apply controls to the complete Guest Tor context.
6. **Improve Tor control and identity operations** — integrate the Tor Control Protocol where supported for bootstrap and circuit/stream health, status events, New Circuit, New Identity, and safe connection teardown/re-establishment. Make UI status reflect verified state.
7. **Build automated security regression tests** — cover exit-IP routing, DNS, proxy failure, daemon loss/recovery, per-site isolation, identity rotation, IPv6/WebRTC/UDP bypass, onion connectivity, and Guest profile separation. Keep physical-device acceptance explicitly separate from CI results.
8. **Integrate, review, and release** — run builds and existing/new tests, inspect security-sensitive changes, obtain available CodeRabbit/Qodo/Greptile reviews, fix findings, and merge only verified focused changes. Keep PR count small and avoid overlapping changes.

### Acceptance and reporting

- Each phase must report what was changed, what was tested, and what remains unverified.
- A passing unit or CI test is not proof of end-to-end anonymity or complete leak prevention.
- Device-level DNS, IPv6, WebRTC, background-traffic, abnormal-termination, and storage-isolation checks remain pending until exercised on supported physical Android devices.
- Do not claim Tor Browser equivalence or an anonymity audit without independent evidence.

**Reference:** [Veil repository](https://github.com/nishant-Tiwari24/veil). Its Electron/Chromium-specific code is architectural reference material only and must not be copied unchanged into Nova's Android/GeckoView stack.



### Current implementation record — phases 5–6

- Phase 5 source hardening: Guest-only IPv6 resolver disablement, HTTP/3 and Alt-Svc disablement, predictor/prefetch suppression, strict cross-origin referrer trimming, SOCKS remote DNS, no proxy bypass, no direct failover and WebRTC disabled. Tests assert Guest-only settings and verify 1VPN does not inherit the new Guest-only settings.
- Phase 6 source integration: authenticated `TorService.getTorControlConnection()` is reused; Nova subscribes to `STATUS_CLIENT`, `CIRC`, `STREAM` and `ORCONN`, reports aggregate circuit/stream/relay health, requests fresh circuits with `SIGNAL NEWNYM`, and rotates the relay's per-site credentials/closes existing streams for New Identity. It does not take ownership of or shut down the Tor control connection.
- Not yet accepted: automated device-level leak tests and live Tor control behavior on physical Android hardware. CI/unit tests are not anonymity or leak-proof certification.


Phase 7–8 acceptance details and the automated-versus-device verification boundary are recorded in `docs/TOR_PHASE_7_8_ACCEPTANCE.md`.
