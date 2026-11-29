# Roadmap

This roadmap states intent, not promises. Items move only when they are implemented and tested.

**Legend:** `Done` shipped in the codebase, `In progress` actively being built, `Planned` accepted but not started, `Exploring` needs design or feasibility work first.

## Now: Android foundation

| Item | Status |
| --- | --- |
| Kotlin app shell on GeckoView behind `BrowserEngine` / `BrowserTab` | Done |
| Local repositories: history, bookmarks, settings, downloads, tabs | Done |
| Navigation policy and URL suggestions with unit tests | Done |
| Shared Rust `nova-core` with C ABI and JNI bridge | Done |
| CI for Android, Rust and web | Done |
| Runtime testing on real devices | In progress |

## Next: Phase 2 resilience

| Item | Status |
| --- | --- |
| Offline snapshots and resources | Planned |
| Safe GET-only engine handoff that preserves navigation state without replaying non-idempotent requests | Planned |
| Measured Data Saver (report measured savings, never estimates) | Planned |
| Video picture-in-picture and playback recovery | Planned |

## Browser essentials

| Item | Status |
| --- | --- |
| Tab UI and tab groups | Planned |
| Bookmarks and history screens | Planned |
| Download manager screen | Planned |
| Homepage customization | Planned |
| Settings screens | Planned |

## Privacy and security

| Item | Status |
| --- | --- |
| Private browsing mode | Planned |
| Guest mode | Planned |
| Ad and tracker blocking, measured against real-world lists | Planned |
| Tor-routed guest browsing | Exploring |

Nothing in this section is claimed until it is implemented, tested and documented.

## Engines

| Item | Status |
| --- | --- |
| Engine split: normal browsing on Cefrium, private and guest browsing on GeckoView | Planned |

GeckoView is the only integrated engine today. Cefrium stays disabled until an implementation is integrated and runtime-tested.

## Assistant

| Item | Status |
| --- | --- |
| Opt-in AI assistant, with the privacy model defined before any code ships | Exploring |

## Platforms

| Item | Status |
| --- | --- |
| Desktop (Qt WebEngine) and iOS (WKWebView) shells: packaging and feature work | Planned |

## Quality and release

| Item | Status |
| --- | --- |
| First tagged pre-release | Planned |
| Signed release builds and a documented release process | Planned |
| Instrumented UI tests | Planned |

## Influence the roadmap

Open a [feature request](../../issues/new/choose) and describe the problem you want solved.
