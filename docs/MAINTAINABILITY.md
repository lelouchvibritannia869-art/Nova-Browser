# Nova codebase maintainability

This document describes the current repository boundaries and the safe path toward smaller, easier-to-change components. It is a working architecture guide: update it whenever a package or module boundary changes.

## Current repository map

| Area | Responsibility | Rules |
| --- | --- | --- |
| `app/` | Android application, manifest, resources, native JNI and Android tests | Android lifecycle and framework integration live here. |
| `app/src/main/java/com/nova/browser/ai/` | AI providers, conversations, browser-agent planning and execution | Keep provider/network code separate from Activity and view code. |
| `app/src/main/java/com/nova/browser/data/` | Repositories, persistence, sync codecs and data policies | Keep storage and serialization out of Activities and engine adapters. |
| `app/src/main/java/com/nova/browser/engine/` | Engine contract, Cefrium/Gecko adapters, routing, lifecycle and engine policies | Feature code depends on `BrowserEngine`, not a concrete engine unless an adapter boundary requires it. |
| `app/src/main/java/com/nova/browser/security/` | Navigation and Android security integrations | Security decisions must be explicit, testable policies. |
| `crates/nova-core/` | Rust shared core | No Android UI or platform framework dependencies. |
| `native/` | Shared native build integration | Keep JNI/native interfaces narrow and documented. |
| `web/` | Web companion assets and frontend | Avoid adding runtime dependencies without a clear need. |
| `platforms/desktop/`, `platforms/ios/` | Desktop and iOS shells | Platform code must respect the shared engine-neutral contracts. |
| `supabase/` | Database migrations and backend setup | Never commit credentials or environment secrets. |
| `docs/`, `tools/`, `.github/` | Architecture, operational docs, repository tooling and CI | Keep instructions reproducible and aligned with actual workflows. |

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
│   ├── ai/              # AI assistant and browser-agent feature orchestration
│   ├── vault/           # Password vault and autofill feature orchestration
│   ├── sync/            # Account and synchronization orchestration
│   ├── offline/         # Offline pages and Data Saver feature orchestration
│   └── news/            # Discover/RSS feature orchestration
├── data/                # Repositories, persistence, codecs and data policies
├── engine/              # BrowserEngine contract and engine adapters/policies
└── security/            # Navigation, origin and security policies
```

The existing `ai/`, `data/`, `engine/` and `security/` packages are valid starting boundaries. The target layout is not permission to move everything in one change. Keep package names and imports consistent when a file is moved.

## Refactoring sequence

### 1. Stabilize the application shell

The current `MainActivity.kt` and `IsolatedGeckoActivity.kt` contain too many unrelated responsibilities. Reduce them gradually:

- Keep Activity classes responsible for Android lifecycle, permissions, Activity Result APIs, and wiring.
- Move screen construction and user interaction into focused UI controllers/components.
- Move feature workflows into feature coordinators with explicit dependencies.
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

- UI calls feature/domain interfaces; it should not perform persistence or networking directly.
- Repositories own persistence and serialization. Policies remain pure where possible.
- The browser shell uses `BrowserEngine`. Engine-specific behavior stays behind the Cefrium or Gecko adapter.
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
3. Run the narrow test first, then `gradle :app:testDebugUnitTest`.
4. Run `gradle :app:assembleDebug` and the relevant instrumentation workflow for lifecycle, engine, storage or network changes.
5. Run `python tools/validate_repo.py` and inspect `git diff --check`.
6. Keep a refactor behavior-preserving. Feature changes belong in a separate, clearly described change.

## File-size and responsibility guidelines

These are review signals, not hard compiler limits:

- Aim for one primary responsibility per Kotlin file.
- Prefer classes below roughly 400 lines; split earlier when a class owns unrelated workflows.
- Keep Activity entry points thin. The long-term target is a few hundred lines, not a multi-thousand-line controller.
- Avoid generic `Utils`, `Manager` or `Helper` dumping grounds; name code after the domain responsibility.
- Avoid creating abstractions used only once unless they isolate a platform boundary or make important behavior testable.
- Use `python tools/report_code_hotspots.py` to identify large files and package/path mismatches. The report is informational by default; do not hide or suppress a hotspot just to make the report green.

## Pull request discipline

- Keep `main` protected. All changes go through a PR and required checks.
- Prefer one coherent refactor PR at a time; do not stack overlapping large moves.
- Keep mechanical moves separate from behavior changes where practical.
- Explain the before/after responsibility boundary in the PR description.
- Do not merge a refactor until Android compilation, relevant tests and required repository checks pass.
