# Phase 2 — Opera-inspired browser feature audit

Last audited: 2026-12-09 against `main` at `18b12f00`. Phase status distinguishes merged code, open pull requests, CI results and physical-device acceptance.

This is a source-status matrix for the browser features requested for the Phase 2 experience. “Implemented” means the current source contains the behavior; it does not imply physical-device acceptance. Nova is not an Opera rebrand or a feature-for-feature Opera clone.

| Feature | Current status | Boundaries and verification |
| --- | --- | --- |
| Address bar and navigation | Implemented | URL/search resolution and top-level navigation are covered by policy tests. Engine handoff is limited to safe GET requests. |
| Find in page | Implemented in source | Available for HTTP(S) pages in Cefrium and GeckoView, with engine-native highlighting, previous/next controls, and active/total match counts. Dismissing the panel clears highlights. Physical-device behavior still needs acceptance. |
| Search provider selection | Implemented | The selected provider drives the toolbar and start-page form. Provider availability is subject to the configured endpoint. |
| Suggestions | Implemented locally | Nova uses browser history/bookmarks and on-device start-page suggestions; remote query suggestions are not enabled by default. |
| Start page and quick links | Implemented | The local Nova start page supports provider selection, quick links and built-in Kali Dragon, Midnight and Light themes. It does not support arbitrary user wallpaper. |
| App dark mode | Implemented in source | The settings panel exposes a persisted dark/light mode choice. Check system-bar contrast and all dialogs on physical devices. |
| Tabs, groups and workspaces | Implemented | Normal tab metadata is persisted. Private and Guest launch isolated GeckoView sessions and are not restored as Normal tabs. Physical lifecycle testing remains required. |
| Private browsing | Implemented in source | GeckoView only, direct network route, separate ephemeral profile/context. Secure erasure is not independently verified by GeckoView. |
| Guest browsing | Implemented in source | GeckoView only, embedded Tor service, isolated profile/context, verified Tor route and no direct fallback. This is not Tor Browser equivalence. |
| Bookmarks and history | Implemented | Local storage, filtering/search and deletion exist. They do not share engine cookies or web storage. |
| Downloads | Implemented with engine limits | Normal downloads use Android DownloadManager and browser response handling. Isolated Private/Guest browser downloads are disabled in the audited `main` UI. |
| Offline pages | Partial | Cefrium Normal-tab capture and integrity-checked replay exist. Dynamic, authenticated, lazy-loaded and GeckoView content may be missing. |
| Data Saver | Partial | Cefrium Normal tabs block selected images, media and prefetches. PR #111 adds session and lifetime totals for eligible received bytes and blocked requests. These are not measured savings; GeckoView, Private/Guest and offline replay are outside this accounting. Device acceptance remains pending. |
| Nova Shield | Partial and engine-specific | Tracking protections, GPC, secure DNS and best-effort filters exist. Complete ad blocking and cross-engine privacy parity are not claimed. |
| 1VPN | Implemented as a browser proxy | Normal Cefrium tabs only. It is not an Android-wide VPN and does not protect unrelated app traffic. |
| Discover/news | Implemented on demand | RSS feed requests are user-triggered; they are not scheduled or backgrounded and are unavailable on routes they cannot inherit. |
| AI assistant | Implemented with user credentials | Provider selection, editable model names, encrypted local keys and per-tab conversation handling exist. Page summaries require explicit user action. Provider/model support depends on real API availability. |
| AI browser agent | Implemented in limited phases | Normal-mode user-started tasks use bounded actions and approval policies. Isolated Gecko has an internal adapter but no agent UI in its browser chrome; Guest provider planning remains blocked until provider traffic follows Tor. Isolated downloads default to unavailable. |
| Password vault and Autofill | Implemented in source | Android Keystore-backed storage and Autofill integration exist. Real login forms and platform Autofill acceptance remain device checks. |
| Cloud sync and OTP | Client implementation exists | Encrypted browser sync, manual vault sync and optional background sync are implemented. Live backend policy, SMTP delivery and multi-device recovery are not verified in this audit. |
| Video and Picture-in-Picture | Implemented with acceptance pending | Engine-specific media signals feed the shared PiP lifecycle. PiP entry is limited to Normal mode; Private and Guest are disabled. Real playback, rotation, backgrounding and PiP recovery require device testing. |
| Web permissions | Partial | Engine permission callbacks exist, but there is no complete cross-engine per-site permission manager and revocation surface. |
| Reading list | Implemented in source | Normal tabs can save, search, open, mark read/unread, and remove local HTTP(S) entries. Reading List data is excluded from Private/Guest sessions, cloud sync and offline-copy claims. Android CI passed in PR #108; physical-device acceptance remains pending. |
| Split view | Implemented in PR #120; not merged | Normal tabs can open two panes with portrait/landscape layouts, pane swapping, lifecycle forwarding, activation-failure recovery and a preflight engine-budget check. CI and physical-device acceptance remain pending. Private/Guest are excluded. |
| Unified site-permission manager | Not present | Engine permission handling is not a complete cross-engine site-permission and revocation feature. |
| Browser extensions | Out of scope | Nova does not include extensions or an extension manager. |

## Phase 2 acceptance gates

Before calling this experience production-ready, verify the remaining physical-device workflows in [Phase 6–12 release acceptance](PHASE_6_12_ACCEPTANCE.md), including Private/Guest storage isolation, Guest Tor disconnect behavior, downloads and file pickers, Data Saver accounting, media/PiP, Autofill, permissions, offline replay and low-memory engine recovery. A green CI run does not complete those gates.
