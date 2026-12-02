# Windows and Linux desktop implementation status

This document records the desktop capabilities implemented by the current desktop foundation and follow-up service layer. It separates local foundations from integrations that still need external runtimes, credentials, UI work, or device validation.

## Implemented foundations

- Persistent Normal Qt WebEngine profile with an app-owned data directory and bounded disk cache. Explicitly expiring cookies may persist; browser-session cookies are not forced onto disk.
- Separate in-memory Private and Guest profiles. Their cookies and HTTP cache are not persisted.
- Local bookmark/history storage with atomic, lock-protected writes, reload-before-mutation, surfaced persistence errors, safe HTTP(S)-only URLs, and history capped at 1,000 visits.
- Safe navigation input resolution that rejects credential-bearing URLs and dangerous explicit schemes such as `file:`, `javascript:`, and `data:`.
- Session persistence model that restores Normal tabs only; Private and Guest tab records are deliberately excluded.
- Domain request-blocking interceptor attached independently to each profile. It supports exact domains and subdomains; a UI/settings layer must supply the block list.
- Download lifecycle manager attached to each profile, with destination sanitization, progress/state records, cancellation, and atomic metadata persistence for Normal mode. Private/Guest download metadata stays in memory; downloaded files themselves remain on disk in the configured downloads folder.
- Qt service tests cover navigation validation, bookmark/history persistence, Normal-only session restoration, and domain matching/normalization.
- Windows/Linux CI builds the desktop target, runs CTest, stages Qt runtime dependencies, and packages artifacts.

## Not yet implemented or not safe to claim

- Guest traffic is **not Tor-routed**. Guest is isolated from the other profiles but uses the regular network. Do not describe it as anonymous or Tor-protected.
- No per-profile VPN/Tor routing is enabled. Qt WebEngine proxy configuration is not treated as per-tab isolation.
- No production tracker/ad-block lists, cosmetic filtering, or secure-DNS guarantee are supplied. The interceptor is a configurable foundation, not a finished protection product.
- No desktop multi-tab UI, download UI, bookmark/history management UI, or settings UI is included in this non-UI batch. The bookmark/history service APIs report storage failures, but clear-history and bookmark actions are not yet wired to desktop controls.
- No desktop AI provider, secure API-key vault, Supabase account/sync adapter, or automatic cloud sync is connected. These need provider credentials and reviewed secure storage.
- Updater, signed installers, certificate signing, distro-specific packages, and physical-machine privacy/leak testing remain future work.

## Validation

Windows and Linux CI is configured to compile the desktop target, execute `nova-desktop-services` through CTest, and package the application. A successful compile alone is not evidence of Tor, VPN, AI, cloud sync, or privacy-leak protection.
