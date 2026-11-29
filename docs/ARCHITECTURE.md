# Nova architecture

## Principles
1. Shared policy, platform-native rendering.
2. Only safe top-level HTTP(S) GET requests may be handed between engines.
3. Engine capability checks gate features; unsupported operations fail visibly.
4. UI code does not own engine lifecycle or security policy.
5. Python coordinates builds and tests; it is not a shipped runtime dependency.

## Layers
- Rust nova-core: URL parsing, navigation policy and handoff validation.
- C ABI: narrow boundary for Kotlin/JNI, Swift/C FFI and C++ adapters.
- C++: native engine adapters and desktop/platform integration.
- Web UI: common address bar, home surface and controls.
- Platform shells: Android/Kotlin, iOS/Swift + WKWebView, desktop Qt/C++.

## Platform constraints
Android can host GeckoView or another verified embeddable engine. iOS uses WKWebView
under Apple's applicable platform rules. Desktop Qt WebEngine is the initial shell.
Identical engine behavior across platforms is not assumed.

## Privacy and profiles
Private and Guest profiles require isolated engine contexts, storage partitions and
history stores. A UI label alone is not privacy isolation. VPN claims require verified
traffic routing and leak tests on each platform.
