# Nova Browser roadmap

Status changes only after source implementation and automated checks. Physical-device acceptance is tracked separately.

## Priority 0 — finish the current feature stack

- Complete and merge Batch A, B and C plus the Phase 6–12 acceptance integration through a small number of reviewed PRs.
- Keep `main` protected; do not bypass required checks or branch rules.
- Re-run Android unit/instrumentation, ABI release-size, CodeQL, shared-core and desktop/iOS CI on the final head.

## Priority 1 — release acceptance

- Test install, cold start, search, tabs, file chooser, downloads, Autofill, Private/Guest isolation, offline pages, Data Saver, media and PiP on the 4 GB Android target.
- Verify email OTP delivery with a real SMTP provider.
- Run BrowserStack launch/address-bar smoke and a real two-device sync/restore/conflict test.
- Configure Android signing secrets and verify a signed release artifact.
- Validate desktop packages and the iOS Simulator build; configure Apple signing before device distribution.

## Priority 2 — privacy and engine gaps

- Extend browser-scoped 1VPN to Android VPNService only after provider/server integration, credential handling and DNS/WebRTC leak validation; do not label secure DNS as a VPN.
- Improve Cefrium/Gecko per-site cookie, JavaScript, tracker and GPC parity; verify `Sec-GPC` behavior on every request.
- Add GeckoView offline capture or clearly keep offline save limited to Cefrium until a resource-complete path exists.
- Add reverse GeckoView-to-Cefrium handoff only when request-method safety can be proven.
- Expand offline coverage for lazy/dynamic resources and service-worker content without replaying unsafe requests.

## Priority 3 — AI and browser experience

- Keep model names editable and update defaults only after provider API verification.
- Add request cancellation, provider error recovery, usage display where provider APIs expose reliable usage, and API-key rotation UX.
- Keep page text extraction on-demand, treat it as untrusted content, and never persist Private/Guest conversations.
- Preserve local-only search suggestions by default; any online suggestions must be opt-in with clear query-sharing disclosure.

## Priority 4 — platform quality

- Expand desktop/iOS shells only with tests and platform-specific UX; do not claim Android feature parity.
- Continue memory profiling on 4 GB devices and keep the native-engine cap conservative under memory pressure.
- Add real-device regression automation only when the target device and credentials are configured.

## Explicit non-claims

Nova provides 1VPN only as a browser-scoped HTTPS proxy for regular Cefrium tabs and Guest-only Tor routing through Orbot; it does not provide Android-wide VPNService or guarantee complete DNS/WebRTC/per-site privacy parity. It also does not provide complete offline copies for every engine, reverse engine handoff, or production-verified media behavior on every Android device.


## Batch A/B and C follow-up (2026-12-01)
- Added selectable Nova start-page themes (Kali-inspired dark dragon mark, Midnight, Light); theme is part of the encrypted browser settings snapshot.
- Settings writes now use a checked synchronous commit so a failed save is reported instead of being silently accepted.
- Added regression tests for protected-route localhost/IPv4/IPv6 loopback blocking. Tor and 1VPN still require on-device DNS/WebRTC leak testing; these tests do not prove anonymity or system-wide VPN coverage.
- Split-screen is intentionally not enabled on the 4 GB target profile: the current memory policy keeps one live engine on low-memory devices. Per-site controls remain scoped to normal Cefrium tabs; Gecko Private/Guest per-site parity is not claimed.


## Batch C reliability update (2026-12-01)
- Cloud snapshots now sync appearance and homepage preferences, while Data Saver, tracker protection, DNS, GPC, fingerprinting and VPN routing remain device-local. Older snapshots may contain these fields, but imports ignore them and preserve each device's current privacy choices.
- Snapshot imports already use rollback-protected apply; the automatic worker already persists hashed deletion baselines and reapplies deletion markers across runs. Regression tests cover the deletion-marker behavior.
- Guest/Tor tabs no longer receive a Gecko fallback offer; fallback stays limited to eligible normal tabs.
- iOS scheme configuration already associates NovaTests with the Nova scheme; no duplicate change was needed.


## Batch C AI reliability update (2026-12-01)
- AI provider requests now have an explicit Cancel control. Cancelling disconnects the active HTTP connection, prevents a cancelled response from being appended, and is triggered when clearing chat, closing the AI dialog, closing the tab, or destroying the activity.
- Added unit tests for request cancellation and device-local privacy settings during cloud restore.

- Engine construction no longer registers an engine as a side effect. The active-tab path publishes it only after the view is attached; the explicit engine handoff keeps its own rollback path.
