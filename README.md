# Nova Browser

Android browser rebuild targeting API 29–36.

## Rebuild baseline
- Kotlin Android app, package `com.nova.browser`.
- GeckoView-backed browser shell; no Android WebView.
- Engine-neutral `BrowserEngine` contract.
- Persistent shared navigation-history repository designed for cross-engine use.
- GitHub Actions debug APK build.

## Engine status
GeckoView is the only integrated engine in this bootstrap. Cefrium remains an integration point and is not enabled for normal tabs until its Android artifact, API, lifecycle, and runtime behavior are verified.

## Not yet implemented
Offline snapshots and resources; safe GET-only engine handoff and restoration; measured Data Saver; video PiP; Private/Guest isolation; Shield, DNS and VPN enforcement; cloud sync; AI providers; downloads/bookmarks; and full recovery flows.

## Build
JDK 17, Android SDK 36, Gradle 8.13; run `gradle :app:assembleDebug`.
