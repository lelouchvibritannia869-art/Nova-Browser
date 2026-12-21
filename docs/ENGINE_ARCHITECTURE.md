# Nova browser engine architecture

This document records the runtime boundaries that code changes must preserve. It describes Nova's current architecture; it does not claim Tor Browser equivalence or device-wide VPN coverage.

## Engine selection

| Browser context | Engine | Network route | Storage boundary |
| --- | --- | --- | --- |
| Normal tab | Cefrium by default; GeckoView only when an explicit supported fallback/override is selected | Direct, or 1VPN through the Cefrium profile | Normal browser profile |
| Private tab | GeckoView only | Direct | Private Gecko context/profile, separate from normal and Guest |
| Guest tab | GeckoView only | Tor SOCKS, fail-closed | Guest Gecko context/profile, separate from normal and Private |

`BrowserNetworkRoutingPolicy` is the authoritative mapping from tab mode and 1VPN state to an engine/route plan. `EngineSelectionPolicy` provides the default engine preference. Keep both policies pure and covered by unit tests.

## Core ownership

- `BrowserEngine` is the UI-facing engine contract. It owns no profile selection or cross-engine storage migration.
- `BrowserTabManager` owns tab metadata and active-tab selection, not WebView/Gecko session instances.
- `BrowserNetworkRoutingPolicy` decides which engine and browser-scoped route are valid for a tab mode. It must never create an Android-wide VPN.
- `CefriumBrowserEngine` adapts Cefrium APIs and owns its Cefrium browser/profile lifecycle. The 1VPN proxy must be configured successfully before protected browsing continues; proxy failure must not silently become direct traffic. `CefriumProxyFailureRegistry` routes proxy failures to the owning browser.
- `GeckoBrowserEngine` adapts GeckoView for normal-tab fallback and native Gecko features.
- `IsolatedGeckoActivity` owns the dedicated Private/Guest activity lifecycle and Gecko runtime/session. Guest Tor startup, verification, and Android/Gecko side effects remain here. `GuestTorIsolationState` owns the thread-safe loss/recovery transition flags and is unit tested.
- `EphemeralContextRegistry` tracks Private and Guest context ownership and cleanup. A failed session close must retain its context identity until cleanup succeeds; never reuse a context while an older session may still be alive.
- `GeckoTorRuntimeConfig` configures SOCKS5 remote DNS and disables direct proxy fallback. `TorProxyAvailability` verifies both the local SOCKS handshake and an external Tor exit before Guest navigation is enabled.

## Guest Tor lifecycle

1. Bind the embedded Tor service and wait for its SOCKS port.
2. Verify the SOCKS handshake and verify the external Tor check response (`IsTor` must be the JSON boolean `true`).
3. Create a fresh Gecko runtime profile and a Guest-only context; configure SOCKS5, remote DNS, no direct fallback, and disable WebRTC paths that could bypass Tor.
4. Enable navigation only after Gecko's required security bridge is ready.
5. On Tor loss, suspend navigation and in-flight Guest network operations. Do not fall back to direct or 1VPN.
6. Resume only after a new Tor exit has been verified and the Guest session has been safely recreated.
7. On close, clear Guest profile artifacts and context only after the owning Gecko session has closed successfully.

## Change rules

- Do not share cookies, caches, profiles, or session state across Cefrium and GeckoView.
- Do not migrate an active page between engines unless a separate, explicit safe-handoff policy permits it; never claim storage continuity.
- Private and Guest remain GeckoView-only. Guest is Tor-only.
- Keep route and lifecycle policies independent of Android UI classes so they can be unit tested.
- Treat engine shutdown and profile cleanup as fallible operations; retain ownership state on failure.
- Validate changes with unit tests, Android build, and instrumentation tests. Source-level policy tests do not replace physical-device Tor verification.

## Kotlin quality checks

`ktlintCheck` and `detekt` are wired into Android CI. Their initial adoption is report-only because the repository has existing code that has not yet been normalized. Findings must be reviewed and fixed in focused batches; once the existing baseline is clean, change both plugins to fail CI on new violations.
