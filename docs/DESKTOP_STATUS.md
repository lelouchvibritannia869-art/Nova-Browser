# Windows and Linux desktop implementation status

This document records the desktop capabilities actually present in this branch. It deliberately separates implemented local foundations from integrations that need additional providers or platform validation.

## Implemented in this batch

- A persistent Normal Qt WebEngine profile with an app-owned data directory and disk cache.
- Separate in-memory Private and Guest profiles. Their cookies and HTTP cache are not persisted.
- A small local browser library storing safe HTTP(S) bookmarks and the last 1,000 successful normal-profile visits. Writes use QSaveFile so a partial write does not replace the previous valid file.
- Navigation input validation that rejects credential-bearing URLs and dangerous explicit schemes such as file:, javascript: and data:.
- Qt Test coverage for URL resolution, unsafe input rejection, persistence, and history clearing.
- Windows/Linux CI continues to build and package the desktop target and now runs the desktop service tests.

## Not yet implemented or not safe to claim

- Guest traffic is **not Tor-routed**. The Guest profile is isolated from the normal profile but uses the regular network. Do not describe it as anonymous or Tor-protected.
- No per-profile VPN/Tor routing is enabled. Qt WebEngine proxy configuration is not treated as per-tab isolation.
- No desktop AI provider, API-key vault, Supabase account/sync adapter, or automatic cloud sync is connected. These need provider credentials and a reviewed secure-storage design.
- No production tracker/ad blocking or secure-DNS guarantee is claimed for desktop.
- A complete downloads UI/lifecycle, multi-tab UI, bookmark/history management UI, updater, signing, installer validation, and device-level privacy/leak testing remain future work.
- The current shell remains intentionally visually unchanged; UI work is tracked separately.

## Validation

The CI workflow is the source of truth for Windows and Linux compilation, packaging, and service tests. A successful compile is not evidence of Tor, VPN, AI, cloud sync, or privacy-leak protection.
