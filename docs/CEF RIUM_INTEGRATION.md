# Cefrium integration

Nova selects Cefrium for Normal tabs and GeckoView for Private and Guest tabs.

## Build requirements

Cefrium 0.22.0 requires JDK 25, Gradle 9.7.1, Android Gradle Plugin 9.4 and compileSdk 37. CI uses the same toolchain. The com.cefrium Gradle plugin generates engine resources; the SDK manifest contributes multiprocess services.

## Runtime behavior

- Normal tabs use Cefrium's default persistent profile.
- Private and Guest tabs stay on GeckoView isolated contexts.
- The Cefrium surface attaches to Nova's existing browser content container.
- Nova forwards Activity lifecycle, Activity results and runtime permission results.
- Navigation URLs and titles feed the common tab/history repositories.
- Cefrium is public beta/pre-1.0. Validate startup, media, downloads, permissions, file chooser, renderer recovery and memory on physical devices.

## Size and licensing

The full SDK is used for H.264/AAC codec support. The vendor reports roughly 91 MB per native architecture; ABI splits/App Bundles should deliver only the device ABI. Cefrium is LGPL-3.0-or-later; preserve upstream notices and source-offer obligations when distributing builds.

## Privacy parity

Nova applies the configured DoH endpoint to Cefrium in strict mode (RFC 8484 URI template); unlike GeckoView's DoH-first mode, Cefrium does not fall back to the system resolver if the endpoint fails. Global Privacy Control, fingerprinting protection and GeckoView's native tracking-protection setting are not yet mirrored in Cefrium, so those protections are not active on Normal Chromium tabs. Cefrium's component updater remains enabled for security-data freshness and contacts update.googleapis.com with component metadata and a random component identifier, not browsing URLs or typed data.

## Shared Android Application Zygote

GeckoView and Cefrium both declare an application-level zygote preload class. Nova resolves the manifest collision with NovaZygotePreload, which invokes both vendor preload hooks so neither engine loses its preload initialization on Android versions that use Application Zygotes.

## Nova integration follow-up

Nova enables Cefrium's native EasyList and YouTube ad rules when tracker protection is enabled, and routes Cefrium downloads into the same public Downloads/Nova library used by the GeckoView adapter. The GPC signal is exposed as navigator.globalPrivacyControl and navigator.doNotTrack; Cefrium's public request interceptor cannot mutate outgoing headers, so Nova does not claim that Sec-GPC is sent on every request. Fingerprinting reduction is limited to conservative JavaScript entropy values and is not native Chromium anti-fingerprinting.

Secure DNS exposes Automatic (system DoH where available, system fallback) and Strict (custom resolver only, fail-closed). The custom resolver URL is used in Strict mode; Automatic mode follows the platform resolver's configured DoH provider.

The Cefrium adapter tracks main-frame request methods and allows an explicit GET-only handoff to GeckoView. POSTs, redirects following POST, reload and history traversal disable handoff; no request body or session state is copied. GeckoView-to-Cefrium handoff remains disabled until GeckoView provides a reliable request-method signal.

For PiP, Cefrium checks active video/audio elements in the current document as well as audible media sessions, so muted inline video can qualify. Cross-origin iframe media may not be detected by this top-document check. Device-level validation remains outstanding.


## Resource interception, offline pages and Data Saver

- Cefrium 0.22.0 `CefriumResourceInterceptor` is installed per browser. The `onResourceLoadComplete` callback supplies received-byte counts used by Nova's per-page network usage display; the UI does not estimate bytes saved from blocked requests.
- The opt-in Data Saver policy blocks `IMAGE`, `MEDIA` and `PREFETCH` request types only. Main documents, scripts, stylesheets, fonts and XHR/fetch remain available. This policy currently applies to Cefrium Normal tabs, not GeckoView tabs.
- Saving a page offline reloads the current safe-GET page and captures GET response chunks. The local ZIP archive contains a URL-to-resource manifest and SHA-256 hash. Offline replay verifies the archive and serves only resources present in it; missing HTTP(S) resources return 504 rather than falling back to the network.
- Capture is capped at 25.17 MB (24 × 1024 × 1024 bytes) and finalizes after a 1.5-second post-load settle window. Lazy/dynamic content, service workers, POST bodies, cookies, login state and resources requested after capture finalization are not guaranteed. A capture with failed or blocked resources is labeled partial; a no-known-gaps status does not prove every lazy or dynamic resource was captured.
- Offline archives remain in app-private device storage and are not included in cloud sync. Physical-device testing is required before claiming complete offline-site compatibility.
