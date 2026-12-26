# Nova codebase maintainability

This is the working guide to Nova's source boundaries and the safe path toward smaller, easier-to-change components. Update it whenever a package or module boundary changes.

## Current repository map

| Area | Responsibility | Rules |
| --- | --- | --- |
| `app/` | Android application, manifest, resources, JNI and Android tests | Android lifecycle and framework integration live here. |
| `core/browser-policy/` | Platform-free navigation, Find in Page and isolated-download policies | Keep this module free of Android framework dependencies; policies expose small deterministic APIs. |
| `app/src/main/java/com/nova/browser/ai/` | AI providers, conversations, browser-agent planning and execution | Keep provider/network code separate from Activity and view code. |
| `app/src/main/java/com/nova/browser/data/` | Repositories, persistence, sync codecs and data policies | Keep storage and serialization out of Activities and engine adapters. |
| `app/src/main/java/com/nova/browser/engine/` | Engine contract, Cefrium/Gecko adapters, routing, lifecycle and policies | Feature code depends on `BrowserEngine`, not a concrete engine unless an adapter boundary requires it. |
| `app/src/main/java/com/nova/browser/security/` | Navigation and Android security integrations | Security decisions must be explicit, testable policies. |
| `crates/nova-core/` | Rust shared core | No Android UI or platform framework dependencies. |
| `native/` | Shared native build integration | Keep JNI/native interfaces narrow and documented. |
| `web/` | Web companion assets and frontend | Avoid new runtime dependencies without a clear need. |
| `platforms/desktop/`, `platforms/ios/` | Desktop and iOS shells | Platform code respects shared engine-neutral contracts. |
| `supabase/` | Database migrations and backend setup | Never commit credentials or environment secrets. |
| `docs/`, `tools/`, `.github/` | Architecture, operational docs, repository tooling and CI | Keep instructions reproducible and aligned with actual workflows. |

### Isolated Gecko UI ownership

- `IsolatedGeckoActivity` owns the isolated runtime/session lifecycle, Tor fail-closed transitions, and navigation authorization.
- `IsolatedGeckoFindInPageUi` owns the Find in Page dialog, query debounce, and stale-result rejection. It receives the active session and generation/session predicates from the Activity; it must not own or retain Gecko runtime/session lifecycle.
- `IsolatedGeckoToolbarUi` builds the Private/Guest toolbar and GeckoView host. It receives navigation, Find, and AI callbacks and returns its view references; it does not decide routes or own the session.
- Keep future isolated-mode UI extractions callback-driven. Android service binding, Tor verification, and Gecko resource cleanup must remain in their lifecycle owners.

## Gradle module boundary

The first extracted Gradle module is `:core:browser-policy`. It contains only deterministic, platform-free policies that were previously compiled as part of the app:

- `BrowserNavigationInputPolicy`
- `FindInPageQueryPolicy`
- `IsolatedGeckoDownloadPolicy`

Their unit tests move with the policies. The module uses the same Android Gradle Plugin toolchain as the app, but its production Kotlin sources must not import Android framework classes or depend on engine/UI implementations. New modules should be added only when a similarly stable boundary exists; do not split the whole app mechanically.

## Target Android package layout

Move files in small, compiling steps. Do not create empty packages or move a file solely to make the tree look different.

```text
com.nova.browser
├── app/                 # Application bootstrap and Activity entry points
├── ui/
│   ├── home/            # Start page and offline home experience
│   ├── navigation/      # Address bar, suggestions and find-in-page UI
│   ├── tabs/            # Tab strip, tab switcher, groups and Split View UI
│   ├── settings/        # Settings screens and preference presentation
│   ├── privacy/         # Firewall and per-site privacy UI
│   └── library/         # Bookmarks, history, downloads and Reading List screens
├── feature/
│   ├── ai/              # AI assistant and browser-agent orchestration
│   ├── vault/           # Password vault and autofill orchestration
│   ├── sync/            # Account and synchronization orchestration
│   ├── offline/         # Offline pages and Data Saver orchestration
│   └── news/            # Discover/RSS orchestration
├── data/                # Repositories, persistence, codecs and data policies
├── engine/              # BrowserEngine contract, adapters and engine policies
└── security/            # Navigation, origin and security policies
```

The existing `ai/`, `data/`, `engine/` and `security/` packages are valid starting boundaries. The target layout is not permission to move everything in one change. Keep package names and imports consistent when a file is moved.

## Extracted Android UI boundaries

The browser Activity now delegates these cohesive responsibilities to focused components:

- `ui/tabs/BrowserTabSwitcherUi.kt` owns tab-switcher presentation and receives tab actions through callbacks.
  The component reads a live tab-manager provider for every render, so an already-open switcher refreshes against the replacement manager after browser sync.
`CurrentTabSwitcherState` is the shared production reader used by both the dialog and its manager-replacement regression test.
- `ui/navigation/BrowserFindInPageUi.kt` owns the find-in-page dialog and stale-search invalidation; engine and tab identity checks are supplied by the Activity.
  `FindInPageSessionGuard` and `FindInPageInvalidationRegistry` isolate page/engine/tab freshness and callback ownership for unit testing.
- `ui/settings/BrowserQuickSettingsUi.kt` owns the compact quick-settings popup; privacy-session restart and navigation actions remain injected from the Activity.
  Desktop-mode changes are routed back through an Activity action that resolves the current engine at click time.
- `ui/library/BrowserLibraryUi.kt` owns bookmarks, Reading List, history, and downloads presentation; repositories, navigation, URL state, and prompt helpers are injected.
  It reads the live tab-manager provider when a save action runs, keeping the active tab URL and title from the same manager after browser sync.
`CurrentLibraryPageProvider` is shared by the save action and its regression test, so URL/title pairing is tested at the production state boundary.
- `HomeConnectivityMonitor` and `BrowserSyncReceiver` own Android callback/receiver registration and cleanup.
- `ai/AiConversationGenerationRegistry` and `ai/BrowserAgentConfirmationFormatter` keep request-generation state and confirmation formatting outside the Activity.

These are presentation/lifecycle boundaries, not new product features. The Activity still owns Android lifecycle, navigation, tab/engine state, and security-sensitive policy decisions. Continue extracting one feature boundary at a time; do not make Activity internals public merely to move code.

## Refactoring sequence

### 1. Stabilize the application shell

The current `MainActivity.kt` and `IsolatedGeckoActivity.kt` contain too many unrelated responsibilities. Reduce them gradually:

- Keep Activity classes responsible for Android lifecycle, permissions, Activity Result APIs and wiring.
- Move screen construction and user interaction into focused UI controllers/components.
- Move feature workflows into coordinators with explicit dependencies.
- Keep state transitions and decisions in small policy classes that can be unit tested.
- Do not expose Activity internals just to make extraction easier; pass narrow interfaces or callbacks instead.

Suggested extraction order:

1. Start page, connectivity presentation and address suggestions.
2. Tab selection, tab strip and Split View presentation.
3. Settings and site-privacy screens.
4. Bookmarks, history, downloads and Reading List screens.
5. AI assistant presentation, keeping AI runtime/provider logic in the AI package.
6. Isolated Guest/Tor lifecycle and download orchestration, preserving fail-closed behavior.

### 2. Keep domain and platform boundaries clear

- UI calls feature/domain interfaces; it does not perform persistence or networking directly.
- Repositories own persistence and serialization. Policies remain pure where possible.
- The browser shell uses `BrowserEngine`. Engine-specific behavior stays behind Cefrium or Gecko adapters.
- Rust shared-core code stays platform-neutral.
- Do not introduce Gradle modules until package dependencies are clear and a module boundary removes real coupling. A single Android app module is preferable to premature module sprawl.

### 3. Preserve product and security invariants

Refactors must not change these behaviors:

- Normal tabs prefer Cefrium when eligible; GeckoView is the fallback.
- Private and Guest sessions use isolated GeckoView profiles/storage.
- Guest Tor is Guest-only and fails closed when Tor is unavailable.
- 1VPN is a browser proxy, not an Android-wide VPN service.
- Do not share or migrate cookies, storage or profiles across engines.
- Do not claim privacy or permission parity that an engine does not provide.

### 4. Tests and validation

For each extraction:

1. Move or add unit tests beside the corresponding package under `app/src/test`.
2. Keep Android framework/lifecycle tests under `app/src/androidTest`.
3. Run the narrow test first, then `gradle :app:testDebugUnitTest :core:browser-policy:testDebugUnitTest`.
4. Run `gradle :app:assembleDebug` and relevant instrumentation for lifecycle, engine, storage or network changes.
5. Run `python tools/validate_repo.py` and inspect `git diff --check`.
6. Keep a refactor behavior-preserving. Feature changes belong in a separate, clearly described change.

## File-size and responsibility guidelines

These are review signals, not hard compiler limits:

- Aim for one primary responsibility per Kotlin file.
- Prefer classes below roughly 400 lines; split earlier when a class owns unrelated workflows.
- Keep Activity entry points thin. The long-term target is a few hundred lines, not a multi-thousand-line controller.
- Avoid generic `Utils`, `Manager` or `Helper` dumping grounds; name code after its domain responsibility.
- Avoid abstractions used only once unless they isolate a platform boundary or make important behavior testable.
- Use `python tools/report_code_hotspots.py` to identify large files and package/path mismatches. The report is informational by default; do not suppress a hotspot just to make the report green.

## Pull request discipline

- Keep `main` protected. All changes go through a PR and required checks.
- Prefer one coherent refactor PR at a time; do not stack overlapping large moves.
- Keep mechanical moves separate from behavior changes where practical.
- Explain the before/after responsibility boundary in the PR description.
- Do not merge until Android compilation, relevant tests and required repository checks pass.


## AI Assistant and engine ownership

- The AI conversation UI, task controls, task state, provider selection, and conversation rendering are separate components. The activity host remains responsible for lifecycle and browser integration.
- Cefrium page-resource accounting and load-start generation tracking are isolated from the engine adapter and covered by focused unit tests.
- GeckoView's isolated toolbar and find-in-page UI are extracted from the isolated activity. Tor startup, profile ownership, and fail-closed routing remain in the isolated runtime path.
- See SECURITY_AUDIT.md for the source-level Vault, Autofill, Guest Tor, and browser-policy review.

## Advanced review and quality automation

See [`REVIEW_AUTOMATION.md`](REVIEW_AUTOMATION.md) for the current PR Agent event model, SonarQube Cloud configuration requirements, KtLint/Detekt adoption gate, Qodo integration status, and the five architecture workstreams. Keep this guide aligned whenever CI checks or ownership boundaries change.
