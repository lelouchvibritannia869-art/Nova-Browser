# NOVA Browser security and isolation audit

**Date:** 2026-12-23  
**Scope:** Source-level review of Vault/Autofill, Guest Tor isolation, browser policy boundaries, and related tests. This is not a penetration test or physical-device acceptance report.

## Password Vault and Autofill

- Vault credentials are encrypted with AES-GCM using a key held by Android Keystore; ciphertext and the IV are stored in app-private preferences rather than plaintext credential fields.
- Opening the vault is gated by the Android device-credential confirmation flow. The repository applies a short unlock window and exposes an explicit lock action.
- Autofill context is accepted only for a Normal tab with a valid HTTPS origin. The page-context policy requires an exact host and port match and rejects stale context older than five minutes.
- Private and Guest navigation clear or refuse the Normal-tab Autofill context. Credential saves are handled through Android's explicit Autofill save callback.
- Existing coverage includes vault repository instrumentation tests, Autofill page-context instrumentation tests, origin normalization tests, and pure policy tests.

## Guest Tor and profile isolation

- Guest browsing uses the isolated Gecko runtime and its dedicated profile; it does not silently fall back to a direct connection when the Tor route is unavailable.
- The Tor route is configured through a local SOCKS proxy with remote DNS. The runtime disables DNS prefetch, HTTP/3, and WebRTC paths that could bypass the intended route.
- Tor readiness is verified before navigation is enabled. Loss of the Tor route transitions the Guest session into a blocked state rather than switching to an unprotected route.
- Normal tabs and Private tabs remain separate from the Guest Tor profile. Private mode is not represented as Tor, and Nova does not claim Tor Browser equivalence or device-wide VPN protection.
- Existing coverage includes Tor runtime configuration, SOCKS remote-DNS behavior, Tor proxy availability, Guest isolation state, and fail-closed lifecycle tests.

## Browser policy and core infrastructure

- Navigation-input validation, find-in-page query validation, and isolated Gecko download decisions are moved into the platform-independent core/browser-policy module.
- The module has focused unit tests and is consumed by the Android app through an explicit Gradle project dependency.
- Tab restoration and AI task-start checks are expressed as small policies with dedicated tests, keeping persistence and stale-context decisions out of UI code.

## Findings and remaining validation

- No high-confidence source-level P1/P2 defect was identified in the reviewed Vault/Autofill or Guest Tor paths.
- The Vault unlock window is persisted in app-private preferences until expiry. This is a deliberate short-lived session behavior, but it should be reconsidered if future requirements demand process-death or screen-lock to force immediate re-authentication.
- Physical-device Autofill UX, Tor leak testing, process-death behavior, and acceptance on the target 4 GB device remain unverified. CI and source-level tests do not replace those checks.
