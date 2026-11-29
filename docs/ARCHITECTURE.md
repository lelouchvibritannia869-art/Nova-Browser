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

The Android application uses GeckoView. `BrowserEngine` is the engine abstraction; Cefrium is not enabled until its implementation is integrated and runtime-tested. Rust is linked through CMake and a narrow C ABI/JNI bridge.

Each tab owns a Gecko session. Normal tabs use regular Gecko sessions; Private and Guest modes create sessions with `GeckoSessionSettings.Builder.usePrivateMode(true)` and distinct per-mode storage context IDs. A process-wide registry shares those IDs across Activity instances, counts live tabs/owners, and requests context cleanup after the last tab of a mode closes or the final Activity owner exits. Active IDs are persisted only as cleanup handles; pending IDs are stored before cleanup is requested and retried at the next process launch if the call throws or the process stops before it returns. GeckoView exposes `clearDataForSessionContext` as a void API with no completion callback, so the app can record a successful request but cannot independently verify erasure. Private and Guest tab descriptors are not persisted and their URLs are not written to normal browsing history. Inactive sessions are marked inactive; a five-session live-engine budget closes least-recently-used background sessions. Those evicted tabs are recreated at their last committed URL, so their in-page back/forward stack is not retained.

## Start page and search

Android's default homepage is the internal `nova://home` sentinel. `NovaHomePage` renders a self-contained `data:text/html;base64` document inside the active Gecko session, so opening a new tab does not navigate to an external search engine. The form action is selected from the user's configured provider; the toolbar also exposes a provider selector beside the address field. The native address bar supplies local history/bookmark suggestions. The local start page is excluded from normal navigation history.

## Persistence

Normal tabs, their active selection, workspace and group labels are stored locally. Private/Guest tabs are filtered out before persistence. History, bookmarks, settings and download metadata use separate local stores. History is engine-neutral and stores the engine identifier alongside each entry. Cloud sync is not implemented.

## Browser library

Bookmarks support folders, filtering, rename, move and deletion. History supports text search, per-entry removal and clear-all. Downloads use Android DownloadManager for queue/progress/status and MediaStore for streamed response bodies. Download byte progress is read from DownloadManager; it is not estimated.

## Engine handoff

Only safe top-level GET requests with HTTP(S) URLs and no embedded credentials may be handed to another engine. POST bodies, unsupported schemes and credential-bearing URLs must stay with the current engine or be rejected. Cefrium handoff is not yet implemented.

## Platform limits

Desktop currently uses a Qt WebEngine starter; iOS uses a WKWebView starter; Android uses GeckoView. Their APIs and capabilities differ. Shared policy does not imply identical rendering, DRM, privacy, PiP or media capabilities.
