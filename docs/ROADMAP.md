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

Nova provides 1VPN only as a browser-scoped HTTPS proxy for regular Cefrium tabs. Android Guest mode uses an isolated GeckoView session routed through TorService after SOCKS readiness and Tor-exit verification; it fails closed if Tor is unavailable or lost. Private mode uses a direct GeckoView route. These mode-specific routes are not an Android-wide VPNService or a general Tor route for Normal/Private modes. Nova does not guarantee complete DNS/WebRTC/per-site privacy parity. It also does not provide complete offline copies for every engine, reverse engine handoff, or production-verified media behavior on every Android device.


## Batch E — optional browser experience features (2026-12-01)
- Added on-demand AI image generation using the user's locally stored ChatGPT/OpenAI API key and `gpt-image-1`; generated images are saved to Pictures/Nova. Prompts are sent directly to OpenAI, are not stored in Nova chat history, and provider charges may apply. Requests are disabled on Guest/Tor and 1VPN routes because the provider connection does not inherit those routes.
- Added an explicit-on-demand Google News RSS reader for India, World, Sports and Cricket. Feed requests are not scheduled or backgrounded; Guest/Tor and 1VPN routes are blocked because RSS uses a direct app connection. Headlines are external and may vary by region/source availability.
- Expanded Share page into Nova Flow: a user-triggered Android Sharesheet action for sending a page title, web link and optional note to another app/device (including Quick Share where available). Nova does not retain a Flow history or claim automatic cross-device Nova sync. Guest mode warns that the link leaves the Tor route.
- Added unit tests for feed URL policy and safe Flow share payload construction. Physical device acceptance and live OpenAI/RSS network tests remain part of release validation.
