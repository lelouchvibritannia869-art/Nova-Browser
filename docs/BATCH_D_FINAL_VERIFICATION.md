

## 2026-12-29 non-device update

- Pull requests now build ABI-split unsigned release APKs without repository secrets, verify the 250 MB per-APK budget, and publish a SHA-256 manifest. Only a manual workflow dispatch on `main` is allowed to inspect signing secrets. Unsigned output is not store-ready.
- GeckoView Data Saver now blocks image, image-set, media and speculative/prefetch subresources through the existing WebExtension request hook. Gecko byte accounting is not claimed.
- GeckoView offline archive capture remains unimplemented because the current GeckoView integration does not expose the response-body capture pipeline used by Cefrium. No misleading HTML-only substitute was added.
- PR #258's Android, emulator, CodeQL, shared-core, native and Windows/Linux desktop jobs passed on the last recorded head. The macOS/iOS matrix retry is in progress. Physical-device tests, SMTP delivery and two-device sync remain separate gates.
