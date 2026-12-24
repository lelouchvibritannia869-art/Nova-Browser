# Nova review and quality automation

This document describes which automated checks are actually wired into the repository and what is required before an optional service can become a merge gate.

## Pull request review

- **PR Agent** uses the pinned `the-pr-agent/pr-agent` action and Gemini 3.5 Flash-Lite.
- Automatic review runs on `opened`, `reopened`, `ready_for_review`, `review_requested`, and `synchronize`. The workflow event list and PR Agent `pr_actions` configuration are kept in sync so new commits receive a fresh review.
- Slash commands are accepted only from repository owners, members, and collaborators. Same-repository PRs only receive the Gemini secret; fork PRs do not.
- Concurrency cancels stale reviews for the same PR so an old head does not compete with the latest one.

## Static analysis and Android verification

- Android CI runs KtLint, Detekt, JVM tests, ABI debug/release builds, APK budget enforcement, and API 34 emulator instrumentation. CodeQL runs separately.
- KtLint and Detekt are still in report-only adoption mode (`ignoreFailures` / `FailOnSeverity.Never`). A green build therefore does **not** prove that the existing style-analysis baseline is clean. Move to blocking checks only after the baseline findings have been reviewed and resolved.
- SonarQube Cloud analysis runs in the Android CI job after compilation when all three repository settings exist:
  - Secret: `SONAR_TOKEN`
  - Repository variable: `SONAR_PROJECT_KEY`
  - Repository variable: `SONAR_ORGANIZATION`
  - Optional repository variable: `SONAR_HOST_URL` for a non-cloud SonarQube endpoint.
- The SonarQube scanner action is pinned to an immutable v8 commit. If the required token or project variables are absent, CI emits a notice and skips the scan rather than failing the Android build or pretending that a quality gate passed.
- PR decoration and the SonarQube quality gate must be enabled in the SonarQube project before its result is made a required branch-protection check.

## Qodo and Context7

- Qodo is not currently represented as a verified required check in this repository's CI. A Qodo review must be confirmed by an actual Qodo review result at the current PR head; the absence of a Qodo run is not a clean review. The Qodo GitHub App/managed review connection must be installed and authorized before it can be made a gate. Qodo's documented on-demand PR command is `/agentic_review`.
- Context7 is a development-time documentation lookup tool, not a CI reviewer. Use it to verify current upstream API and workflow documentation before changing integrations.
- Superpowers is the engineering process used for planning, test-first changes, review handling, and verification; it is not a CI status check.

## Architecture workstreams

1. **Tor isolation:** Guest-only GeckoView, per-site authenticated relay isolation, Tor control coordination, verified-exit recovery, and fail-closed behavior. No direct or 1VPN fallback; source-level tests do not prove physical-device anonymity.
2. **GeckoView:** Private and Guest runtime/profile ownership stays separate from Normal Cefrium tabs. Activity lifecycle coordination is being separated into focused agent, session, and Tor lifecycle components; PR #209 overlaps `IsolatedGeckoActivity.kt` with the consolidated Tor PR #215 and must be reconciled before both are merged.
3. **Cefrium:** Normal tabs prefer Cefrium; the Cefrium adapter owns its browser instance and the route controller owns browser-scoped 1VPN configuration and failure state. No Android-wide `VpnService` and no cross-engine storage migration.
4. **Core browser infrastructure:** Engine selection, network routing, tab ownership, eviction, memory, Split View, PiP, and safe handoff remain explicit policy/controller boundaries with JVM tests.
5. **Quality automation:** PR Agent, CodeQL, KtLint, Detekt, and optional SonarQube provide layered checks. Qodo remains an external integration until its GitHub App or managed review connection is verified.

## Merge discipline

- Review the exact current head SHA; stale review results do not count.
- Do not merge while required checks are queued, running, failed, or blocked.
- Reconcile PR #209 and PR #215 before merging either because both modify `IsolatedGeckoActivity.kt`.
- Keep physical-device acceptance separate: real DNS/IPv6/UDP/QUIC/WebRTC/background traffic, process-death cleanup, and real Tor exit verification remain device-level evidence.

### Review-run concurrency

PR Agent concurrency is scoped by pull request, sender class, and event class. A new human `synchronize` or explicit `/review` request replaces an older human review for that PR. Bot-generated `review_requested` events and ordinary non-command comments use separate groups, so they cannot cancel an active human review. This avoids the self-cancellation race where a bot event queued behind the review cancelled the review that created it.
