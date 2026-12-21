# Nova browser engine architecture

This document records the runtime boundaries that code changes must preserve. It describes Nova's current implementation; it does not claim Tor Browser equivalence or device-wide VPN coverage.

## Engine and storage selection

| Browser context | Engine | Network route | Storage boundary |
| --- | --- | --- | --- |
| Normal tab | Cefrium by default; GeckoView only for an explicit supported fallback/override | Direct or browser-scoped 1VPN through the Cefrium profile | Normal browser profile |
| Private tab | GeckoView only | Direct | Dedicated Private Gecko runtime/profile and ephemeral context |
| Guest tab | GeckoView only | Embedded Tor SOCKS, fail-closed | Dedicated Guest Gecko runtime/profile and ephemeral context |

`BrowserNetworkRoutingPolicy` is the authoritative mapping from tab mode and 1VPN state to an engine/route plan. `EngineSelectionPolicy` supplies the default engine preference. Keep both policies pure and covered by JVM unit tests.

## Core ownership map

- `BrowserEngine` is the UI-facing engine contract. It owns no profile selection and performs no cross-engine storage migration.
- `BrowserEngineFactory` validates that only Normal tabs are constructed in `MainActivity`, applies the pure network plan, and creates the selected Cefrium or Gecko fallback adapter. Private and Guest creation stays in the isolated Gecko Activity.
- `BrowserTab` and `BrowserTabManager` own tab metadata and active-tab selection, not WebView/Gecko session instances.
- `EngineSelectionPolicy`, `BrowserNetworkRoutingPolicy`, `BrowserEngineEvictionPolicy`, `SafeEngineHandoffPolicy`, `PictureInPicturePolicy`, `SplitViewPolicy`, and `MemoryBudgetPolicy` are policy-only components. They should remain independent of Android UI classes wherever practical.
- `CefriumBrowserEngine` owns its Cefrium browser instance, content interception, navigation callbacks, offline capture, and page-data accounting.
- `CefriumBrowserEngine` marks the adapter as closing before native shutdown and ignores late callbacks, preventing closed-browser access during Activity teardown.
- `CefriumNetworkRouteController` owns Cefrium profile proxy configuration, 1VPN host rotation, protected-route failure state, and proxy callback cleanup. `CefriumProxyFailureRegistry` dispatches failures to the owning browser only.
- `GeckoBrowserEngine` adapts GeckoView for normal-tab fallback and native Gecko features. `GeckoRuntimeSettingsConfigurator` applies shared secure-DNS and runtime privacy settings to both normal fallback and isolated Gecko runtimes.
- `IsolatedGeckoActivity` owns the dedicated Private/Guest UI and GeckoSession delegates. It remains the integration boundary for navigation, page-reader/firewall bridges, and the isolated browser-agent adapter.
- `IsolatedGeckoRuntimeOwner` creates and releases the isolated GeckoRuntime, profile directory, and Guest Tor YAML file. Runtime/profile cleanup is centralized there; session delegates remain with the Activity.
- `GuestTorServiceController` owns embedded Tor service binding, status receiver registration, SOCKS-port readiness waiting, generation cancellation, and external Tor-exit verification. It does not create or control Gecko sessions.
- `GuestTorIsolationState` owns only the thread-safe loss/recovery transition flags. Android service and Gecko side effects remain in their respective owners.
- `GeckoTorRuntimeConfig` configures SOCKS5, remote DNS, and no direct proxy failover. `TorProxyAvailability` verifies the SOCKS handshake and requires the Tor check API's JSON boolean `IsTor: true` before Guest startup/recovery is accepted.

## Guest Tor lifecycle

1. Guest mode creates a `GuestTorServiceController`; Private mode does not start or stop the Tor service.
2. The controller binds the embedded Tor service and waits for a valid SOCKS port. Stale callbacks are rejected using a binding generation.
3. The controller verifies a real Tor exit before invoking the Activity's Gecko startup callback.
4. `IsolatedGeckoRuntimeOwner` creates a fresh Guest profile and Tor-only Gecko runtime configuration. The Activity opens a new GeckoSession and waits for the required firewall bridge before allowing navigation.
5. On Tor loss, `GuestTorIsolationState` accepts only the first loss transition. The Activity suspends controls, cancels Guest network work, closes the Gecko session/runtime, and offers an explicit retry.
6. Recovery requires a new SOCKS port and a fresh `IsTor: true` check. Only then is a new Guest Gecko runtime/session created and navigation restored.
7. Shutdown closes the session before the runtime/profile and Tor service are released. Temporary profile/config artifacts are removed by the runtime owner.

There is no direct or 1VPN fallback for Guest. A failed Tor bootstrap or verification leaves Guest browsing unavailable. Source-level tests do not replace physical-device Tor verification.

## Cefrium and 1VPN boundaries

- Cefrium's protected route must be configured successfully before protected browsing continues. A proxy failure marks the route failed and blocks requests; it must never silently become direct traffic.
- 1VPN is browser-scoped through the Cefrium profile. It is not an Android `VpnService` and does not route unrelated apps.
- Guest Tor is not routed through Cefrium; Guest remains GeckoView-only.
- Do not share cookies, caches, profiles, or session state across Cefrium and GeckoView. Do not claim storage continuity after an engine handoff.

## Change and verification rules

- Keep route and lifecycle policies independent of Android UI classes where possible so they can be unit tested.
- Treat engine shutdown and profile cleanup as fallible operations; preserve ownership state until cleanup has been attempted.
- Validate changes with JVM unit tests, Android builds, and instrumentation tests. Source-level Tor policy tests do not prove physical-device anonymity or leak resistance.
- `ktlintCheck` and `detekt` are wired into Android CI in report-only mode while the existing baseline is inventoried. Review and fix findings in focused batches, then make new violations blocking once the baseline is clean.
