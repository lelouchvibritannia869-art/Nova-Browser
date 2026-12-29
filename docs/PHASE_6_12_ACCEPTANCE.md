

## 2026-12-29 non-device update

- Data Saver now blocks optional image, image-set, media and speculative/prefetch subresources in GeckoView through the existing privileged WebExtension/native policy bridge. Core document, scripts, styles, fonts and XHR remain allowed. Gecko resource-byte accounting is not claimed.
- Offline archive capture remains Cefrium Normal-tab-only. GeckoView does not expose the same response-body capture path used by Cefrium's request interceptor; session-state persistence is not a substitute for an offline resource archive. A partial HTML-only workaround would misrepresent completeness and is intentionally not shipped.
- Android release CI now produces unsigned ABI-split release APK artifacts on pull requests without reading secrets. The SHA-256 manifest and APK-size gate still run. Signed distribution remains intentionally unavailable without a keystore.
- The latest PR #258 Android CI, emulator smoke, CodeQL, shared-core, native and Windows/Linux desktop jobs passed. The macOS/iOS job was cancelled before runner allocation on its first attempt and is being retried. Physical-device acceptance remains excluded.
