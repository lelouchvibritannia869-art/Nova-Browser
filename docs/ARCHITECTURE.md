# Nova architecture

## Boundaries

- Rust: portable URL resolution and navigation policy primitives. No UI or platform APIs.
- C++: Android JNI boundary and desktop native shell.
- Kotlin: Android lifecycle, GeckoView integration, local browser data and settings.
- Swift: iOS-native shell backed by WKWebView.
- HTML/CSS/JavaScript: shared browser home/navigation prototype.
- Python: repository validation and development automation only.

## Android

The Android application uses GeckoView for the current runtime. BrowserEngine is the engine abstraction; Cefrium is not enabled until an implementation is integrated and runtime-tested. The Rust static library is linked by CMake through the JNI bridge. CI builds arm64-v8a, armeabi-v7a, and x86_64, matching the configured Rust targets.

## Persistence

Normal navigation history, bookmarks, settings, download metadata and normal-tab descriptors use separate local stores. Private and guest tab descriptors are excluded from normal-session persistence. This is local-only persistence; cloud sync is not implemented.

## Engine handoff

Only safe top-level GET requests with HTTP(S) URLs and no embedded credentials may be handed to another engine. POST bodies, unsupported schemes and credential-bearing URLs must stay with the current engine or be rejected. A future implementation must preserve navigation state without replaying non-idempotent requests.

## Platform limits

Desktop currently uses Qt WebEngine; iOS uses WKWebView; Android uses GeckoView. Their APIs and capabilities differ. Shared policy does not imply identical rendering, extension, media, DRM, or privacy capabilities.
