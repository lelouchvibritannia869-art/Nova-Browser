# Guest Tor RSA Authentication Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax for tracking.

**Goal:** Add ephemeral RSA/SHA-256 challenge-response authentication and encrypted credential handoff to the existing Guest Tor loopback relay without changing GeckoView's supported proxy-auth mechanism.

**Architecture:** The relay and Guest session perform an in-process, one-use RSA challenge-response. RSA-PSS/SHA-256 authenticates both sides; RSA-OAEP/SHA-256 wraps a fresh AES-256 key; AES-256-GCM encrypts the short-lived Basic proxy credentials. GeckoView continues using its existing HTTP Basic proxy prompt.

**Tech Stack:** Kotlin/JVM cryptography, Android API 29+, Java Cryptography Architecture, JUnit 4, GeckoView AuthOptions.Flags.PROXY callback.

**Spec:** docs/TOR_RELAY_AUTHENTICATION_DECISION.md

## Global Constraints

- Guest remains GeckoView-only and Tor-only.
- No direct-network fallback; startup remains fail-closed.
- The relay remains bound to 127.0.0.1.
- 1VPN and Private routing remain unchanged.
- RSA private keys are ephemeral, never transmitted, and never persisted.
- SHA-256 remains in signature and OAEP operations; AES-GCM authenticates encrypted credential payloads.
- Physical-device acceptance is separate from source-level CI evidence.

## Review Focus

- A public key without its matching private key must not complete authentication.
- Challenges must be bound to the client key, expire, and be single-use.
- Ciphertext tampering or decryption with a different private key must fail.
- New Identity must rotate both RSA key pairs and invalidate old proxy credentials.
- RSA startup work must not run on the Android main thread.

---

### Task 1: RSA handshake primitives

**Files:**
- Create: app/src/main/java/com/nova/browser/engine/GuestTorRsaAuthentication.kt
- Test: app/src/test/java/com/nova/browser/engine/GuestTorRsaAuthenticationTest.kt
- Instrumented test: app/src/androidTest/java/com/nova/browser/engine/GuestTorRsaAuthenticationInstrumentedTest.kt

- [x] Implement RSA-3072, RSA-PSS/SHA-256, RSA-OAEP/SHA-256 and AES-256-GCM.
- [x] Bind single-use challenges to client public-key fingerprints and a 15-second expiry.
- [x] Test successful proof, public-key-only rejection, expiry, replay, confidentiality, integrity and relay-key rotation.
- [x] Add Android instrumentation coverage for the platform cryptographic providers.

### Task 2: Relay and GeckoView integration

**Files:**
- Modify: app/src/main/java/com/nova/browser/engine/GuestTorIsolationRelay.kt
- Modify: app/src/main/java/com/nova/browser/IsolatedGeckoActivity.kt
- Test: app/src/test/java/com/nova/browser/engine/GuestTorIsolationRelayTest.kt

- [x] Require RSA bootstrap before the loopback listener starts.
- [x] Rotate RSA identities and proxy credentials on New Identity.
- [x] Move RSA key generation and relay startup onto the existing worker executor.
- [x] Preserve GeckoView Basic proxy auth and fail-closed behavior.

### Task 3: Security documentation and CI review

**Files:**
- Modify: docs/TOR_RELAY_AUTHENTICATION_DECISION.md
- Modify: docs/TOR_SECURITY_ARCHITECTURE.md
- Create: docs/superpowers/plans/2026-12-24-guest-tor-rsa-auth.md

- [x] Document the RSA/SHA-256/AES-GCM boundary and limitations.
- [ ] Run Android CI and independent PR reviews.
- [ ] Complete physical-device acceptance separately.
