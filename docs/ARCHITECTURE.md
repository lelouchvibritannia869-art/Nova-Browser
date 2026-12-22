# Nova architecture

## Language choices

The language list is a recommendation, not a restriction. Use the best-supported language and native API for each component:

- Rust: portable URL resolution, navigation policy and future shared non-UI logic.
- C++: Android JNI boundary, native integration and Qt desktop shell.
- Kotlin: Android lifecycle, GeckoView sessions, UI and local browser data.
- Swift: native iOS shell and WKWebView integration.
- HTML/CSS/JavaScript: shared browser home/navigation UI where it improves cross-platform reuse.
- Python: repository validation and development automation only.

## Android

The Android application uses a dual-engine `BrowserEngine` abstraction. Normal tabs prefer Cefrium 0.22.0; Private and Guest tabs use GeckoView with isolated per-mode storage contexts. Rust is linked through CMake and a narrow C ABI/JNI bridge. Cefrium is pre-1.0 and adds a large native payload; this branch is not yet production-verified on physical devices.

Normal tabs use Cefrium's persistent profile. Private and Guest modes create Gecko sessions with `GeckoSessionSettings.Builder.usePrivateMode(true)` and distinct per-mode storage context IDs. A process-wide registry shares those IDs across Activity instances and counts live tabs/owners. If an engine close fails, the engine is retained by the registry and retried when a later Activity acquires the contexts; the context is not retired while that session remains live. Pending IDs are stored before cleanup is requested and retried at the next process launch. GeckoView exposes `clearDataForSessionContext` as a void API with no completion callback, so a successful return is not independent proof of erasure. Private and Guest tab descriptors are not persisted and their URLs are not written to normal browsing history. Inactive sessions are marked inactive; a two-live-engine budget closes least-recently-used background engines only after a successful close. Those evicted tabs are recreated at their last committed URL, so their in-page back/forward stack is not retained.

## Start page and search

Android's default homepage is the internal `nova://home` sentinel. `NovaHomePage` renders a self-contained `data:text/html;base64` document inside the active Gecko session, so opening a new tab does not navigate to an external search engine. The form action is selected from the user's configured provider; the toolbar also exposes a provider selector beside the address field. The native address bar supplies local history/bookmark suggestions. The local start page is excluded from normal navigation history.

## Persistence

Normal tabs, their active selection, workspace and group labels are stored locally. Private/Guest tabs are filtered out before persistence. History, bookmarks, settings and download metadata use separate local stores. History is engine-neutral and stores the engine identifier alongside each entry. Manual Supabase sync supports bookmarks, history, normal tabs, settings and unlocked vault credentials inside a user-held PBKDF2-HMAC-SHA256 + AES-256-GCM recovery envelope. It is not automatic; email OTP delivery needs a valid SMTP provider. Downloads, Private/Guest tabs and offline archives are excluded. The recovery passphrase is not stored by Nova.

## Browser library

Bookmarks support folders, filtering, rename, move and deletion. History supports text search, per-entry removal and clear-all. Downloads use Android DownloadManager for queue/progress/status and MediaStore for Cefrium response bodies. Download byte progress is read from DownloadManager; it is not estimated. Cancel rechecks the transfer status before calling DownloadManager.remove; Android still has a narrow completion race, which the UI warns about. Removing a completed item from Nova's list does not delete its file.

## Engine handoff

Only safe top-level GET requests with HTTP(S) URLs and no embedded credentials may be handed to another engine. Cefrium-to-Gecko handoff is implemented for eligible Normal-tab navigation. POST bodies, cookies, form state, unsupported schemes and credential-bearing URLs are never transferred. Reverse Gecko-to-Cefrium handoff remains unavailable because the Gecko adapter does not reliably expose the navigation method.

## Offline pages and Data Saver

Offline capture is exposed for Cefrium Normal tabs. Nova reloads the current safe-GET page, captures response bodies observed by the Cefrium resource interceptor, and stores a local ZIP archive with a URL manifest and SHA-256 integrity hash. Offline replay serves only saved GET/HEAD resources; missing HTTP(S) resources return 504 instead of falling through to the network. Archives are private to the app and are not cloud-synced. Capture is limited to resources requested during the reload and a short settle window, capped at 25.17 MB/512 resources (24 × 1024 × 1024 bytes), and may omit lazy or later dynamic resources, service workers, login state and POST-backed content. A no-known-gaps label means no failed/blocked requests were observed; it is not proof of complete site coverage.

The opt-in Data Saver blocks IMAGE, MEDIA and PREFETCH resources on Cefrium Normal tabs. It preserves main documents, scripts, stylesheets, fonts and XHR/fetch. The displayed transferred-byte count uses Cefrium's resource-completion received-byte values; blocked-request counts are shown separately and are not presented as estimated bytes saved. GeckoView tabs do not yet apply this policy.

## Privacy and engine-specific behavior

GeckoView provides native tracking/fingerprinting controls and DoH-first or strict resolver modes. Cefrium uses EasyList/YouTube filtering, JavaScript GPC signals, best-effort JavaScript entropy reduction and automatic/strict secure-DNS modes. Cefrium does not attach Sec-GPC to every request and its fingerprinting controls are not equivalent to GeckoView native protection. Tor is used only by Android Guest mode: its isolated GeckoView runtime receives a Tor SOCKS configuration after TorService reports ready and a Tor-exit check succeeds. If Tor is lost, Guest has no direct fallback. Private mode uses a direct GeckoView route. 1VPN remains a browser-scoped HTTPS proxy for regular Cefrium tabs; Nova does not provide Android-wide VPNService or Tor routing for Normal/Private modes.

## Platform limits

Desktop currently uses a Qt WebEngine starter; iOS uses a WKWebView starter; Android uses Cefrium for Normal tabs and GeckoView for Private/Guest tabs. Their APIs and capabilities differ. Shared policy does not imply identical rendering, DRM, privacy, PiP or media capabilities. The current arm64 debug APK is approximately 294 MB, above the earlier 100 MB goal; dynamic engine delivery or a packaging change is needed rather than assuming minification alone will solve it.


## Feature ownership and build boundaries

The Android application currently remains a single `:app` module. The code is being separated by feature ownership first; splitting Gradle modules is deliberately deferred until dependency direction and Android lifecycle seams are stable. Do not create empty modules or move Android SDK-bound classes merely to make the module count larger.

| Responsibility | Current owner / boundary | Rule |
| --- | --- | --- |
| Activity composition and browser chrome | `MainActivity` plus `ui/` feature helpers | Activity wires lifecycle and dependencies; dialogs and feature presentation belong to feature UI classes. |
| Engine construction | `BrowserEngineFactory` | Only Normal tabs are created here. Private and Guest use the isolated Gecko activity. |
| Tab state and restoration | `BrowserTabManager`, `BrowserTabRestorePolicy`, `TabRepository` | Ephemeral tabs are never persisted or restored from cloud snapshots. |
| AI conversation and provider UI | `ai/AiAssistantScreen`, provider-selection controller and conversation repository | Provider selection, conversation presentation, and task execution are separate seams. |
| AI task safety | `BrowserAgentTaskCoordinator`, task-start policy, permission policy, checkpoint store and control API | Coordinator binds a task to the exact tab/engine; permissions and checkpoints fail closed. |
| Cefrium | `engine/Cefrium*` | Navigation tracking, page-resource accounting, proxy failures and route selection remain independent policy components. |
| Gecko and Tor | `engine/Gecko*`, `IsolatedGeckoActivity`, `GuestTor*` | Runtime/session ownership is separate from browser chrome; Private and Guest profiles stay isolated. |
| Network and privacy | `BrowserNetworkRoutingPolicy`, route controllers, firewall repositories and engine bridges | Browser proxy routes are not Android-wide VPN services; Guest Tor must fail closed. |
| Data and sync | `data/*Repository`, sync codec and credential store | Repositories own persistence/network operations; UI does not serialize storage formats. |
| Vault and autofill | `PasswordVaultRepository`, `PasswordVaultUi`, `NovaAutofillService` | Device authentication stays in the Activity; encrypted storage, UI and autofill service have separate ownership. |
| Build configuration | `gradle/libs.versions.toml` and root/app Gradle scripts | Plugin and dependency versions are declared once; app-specific Android configuration remains in `:app`. |
| Tests | `app/src/test` and `app/src/androidTest` | Pure policies use JVM tests; Android storage and lifecycle integration use instrumentation tests. |

### Refactoring acceptance rules

- Preserve the existing public behavior and persisted formats unless a migration is explicitly designed and tested.
- Keep Private and Guest state out of normal-tab persistence, sync, and shared engine profiles.
- Do not introduce placeholder implementations, duplicate policy objects, or a second owner for an engine/session.
- Every extracted policy must be used by production code and have focused tests for its boundary conditions.
- A Gradle module split requires a dependency graph, an agreed public API, and a separate build-validation change; it is not bundled with mechanical file moves.


## Validation commands

- `./gradlew :app:testDebugUnitTest` runs the JVM policy and repository tests.
- `./gradlew :app:assembleDebug` validates Android compilation and packaging.
- `./gradlew :app:connectedDebugAndroidTest` runs device/emulator integration tests when a compatible Android target is available.
- `./gradlew :app:ktlintCheck :app:detekt` reports Kotlin style and static-analysis findings; current report-only configuration must not be mistaken for a clean or blocking lint baseline.

Physical-device acceptance remains a separate release gate. A green JVM suite does not prove Gecko/Cefrium runtime behavior, Tor isolation, autofill integration, or memory behavior on a 4 GB device.
