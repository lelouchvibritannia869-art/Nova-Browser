

## 2026-12-29 non-device verification update (PR #258)

- The C++20 migration branch is at `2a0d204f9a6db699cd2fa5d2c9b2c844a6aa3d3f` at the time of this update. Android CI, Appium emulator smoke, CodeQL, shared-core CI, native migration checks, Linux desktop and Windows desktop passed on that head.
- The macOS/iOS matrix's first macOS job attempt was cancelled before a runner was assigned. A normal workflow rerun is in progress; this is a CI capacity/runner result, not a source test pass. No physical-device tests are represented here.
- GeckoView's built-in request-policy bridge now applies Data Saver blocking to image, image-set, media and speculative/prefetch subresources while preserving documents, scripts, styles, fonts and XHR. This is request blocking, not measured byte savings; Gecko per-page byte accounting and Gecko offline archives remain unsupported.
- The Android release workflow now builds ABI-split release APKs on pull requests without accessing signing secrets, enforces the existing 250 MB per-APK limit, and uploads an explicitly labelled unsigned artifact with SHA-256 manifest. Only a manually dispatched run on `main` can read signing secrets. Unsigned APKs are CI/install-test artifacts, not Play Store-ready releases.
- GeckoView offline capture, service-worker/authenticated POST capture, complete dynamic-resource capture, live SMTP OTP delivery, two-device sync acceptance and signed distribution remain outside the completed software checks.
