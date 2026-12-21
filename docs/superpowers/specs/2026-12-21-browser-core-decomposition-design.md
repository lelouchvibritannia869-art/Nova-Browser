# Browser Core Decomposition Design

**Date:** 2026-12-21

## Intent
Reduce the size and mixed responsibilities of the three largest browser implementation files while preserving runtime behavior and existing security boundaries. This is a source-organization change, not a feature redesign.

## Goals
- Move MainActivity's firewall, privacy, protection, appearance, and search-provider screens into the UI settings package as extension functions.
- Move isolated Gecko agent-download request state and HTTP transport into a focused AI-layer client, while keeping Activity lifecycle, user confirmation, and export UI in the Activity.
- Move Cefrium offline-capture state and pure URL/content-type policies out of the engine class.
- Add unit tests for extracted pure Cefrium policies.
- Keep all changes on the existing PR branch; do not modify main or merge the PR.

## Non-goals
- No UI redesign or behavior changes.
- No change to Normal/Cefrium vs Private/Guest/Gecko engine selection.
- No change to Guest Tor fail-closed behavior, proxy scope, download size limits, redirect policy, or public-address filtering.
- No new dependencies or Gradle module split.

## Approaches
1. Extract cohesive responsibilities inside the existing app module (chosen). Keep Activity ownership and callbacks in place; move UI extensions, isolated network transport, and pure engine policy/state into focused files. This has the lowest integration risk.
2. Create new Gradle modules for app, AI, and engine. Rejected for this pass because module boundaries and dependency graph are not yet stable; it would add build and dependency churn to a behavior-preserving refactor.
3. Rewrite Activities around new broad controller abstractions. Rejected because it would move lifecycle and UI state across new interfaces and make this pass harder to verify.

## Constraints
- Preserve all existing method behavior and call ordering.
- Private/Guest remain GeckoView-only and profile-isolated.
- Guest downloads continue to require a ready, bound Tor SOCKS route and never fall back to direct networking.
- Preserve redirect validation, HTTPS downgrade blocking, non-public DNS rejection for Private mode, transfer cancellation, and the 250 MB cap.
- Preserve Cefrium's existing offline capture and navigation decisions.

## Design
- MainActivitySettingsUi.kt contains ten MainActivity extension functions. Only Activity state and helper methods used by those extensions become internal; state remains owned by MainActivity.
- IsolatedAgentDownloadClient.kt owns PendingAgentDownload, AgentDownloadPayload, URL validation, proxy/DNS setup, redirect handling, bounded streaming, and cancellation cleanup. The Activity still owns the active download slot, Gecko session checks, export prompt, and completion callbacks.
- CefriumOfflineCaptureState.kt owns the mutable capture snapshot. CefriumBrowserEnginePolicies.kt owns pure MIME type, HTTP URL, and DoH-template decisions. CefriumBrowserEngine continues to orchestrate native callbacks and snapshot persistence.
- Tests cover pure policy edge cases. Existing Android unit and instrumentation suites remain the integration gate.

## Verification
- Run the Cefrium policy unit tests and full Android unit-test suite.
- Run ktlint, Detekt, debug/release builds, and existing API 34 instrumentation tests through GitHub Actions.
- Inspect the final diff for unchanged engine isolation and Guest Tor fail-closed semantics.
