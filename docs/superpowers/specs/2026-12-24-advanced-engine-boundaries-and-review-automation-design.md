# Advanced engine boundaries and review automation design

Date: 2026-12-24

## Intent

Move the five Nova architecture workstreams from basic extraction toward enforceable boundaries and repeatable review. Preserve the current architecture where it is already implemented and tested; avoid duplicating or mechanically moving code merely to create activity.

## Approaches considered

1. **Rewrite the five areas together.** Rejected: the default branch already contains the engine policy files, Cefrium failure routing, Guest Tor state, and a substantial JVM test suite. Rewriting them would add churn and create risk without evidence of a missing boundary.
2. **Preserve existing architecture and strengthen verification/automation.** Chosen: keep Tor, GeckoView, Cefrium, and core policy ownership intact; strengthen PR Agent synchronization, add credential-gated SonarQube analysis, and document explicit merge/physical-device gates.
3. **Merge all open PRs immediately.** Rejected: PR #209 and PR #215 both modify `IsolatedGeckoActivity.kt`; PR #215's CodeRabbit review was still running during this audit. Reconcile and verify the exact heads first.

## Five workstreams

1. **Tor isolation:** Guest-only GeckoView; embedded Tor SOCKS with remote DNS; authenticated per-site relay identities; no direct or 1VPN fallback; verified Tor exit before startup/recovery; fail-closed teardown. Keep physical-device leak acceptance separate from JVM and emulator evidence.
2. **GeckoView:** Private and Guest own separate isolated Gecko runtimes/profiles. Activity lifecycle work is split into agent, session, and Tor coordinators in PR #209; PR #215 also edits the Activity and must be reconciled before integration.
3. **Cefrium:** Normal tabs use Cefrium by default; its adapter owns the browser instance and callback lifecycle. Its route controller owns browser-scoped proxy/1VPN state and failure cleanup. Never introduce Android-wide VPN behavior or cross-engine storage migration.
4. **Core browser infrastructure:** Keep engine selection, routing, eviction, safe handoff, PiP, memory, tab management, and Split View decisions in explicit policy/controller components with focused JVM tests.
5. **Quality automation:** PR Agent should review every new PR head; SonarQube should analyze compiled Android/Kotlin sources when configured; KtLint/Detekt stay report-only until the baseline is clean; Qodo becomes a gate only after a verified app/managed connection exists.

## Constraints and non-goals

- No changes to product routing guarantees: Normal Cefrium-first, Private/Guest GeckoView-only, Guest Tor-only and fail-closed, 1VPN browser-scoped.
- No cross-engine cookie/profile/cache migration.
- No claim of Tor Browser equivalence or physical-device leak-proofing from source tests.
- Do not commit tokens, project identifiers, or credentials. SonarQube is enabled only through repository secret/variables.
- Context7 and Superpowers are developer workflow tools, not CI status checks.

## Implementation and verification

- Extend PR Agent to run on `synchronize` and `review_requested`, with stale-run cancellation and the same trusted-event restrictions.
- Add an optional SonarQube Cloud scan after the Android build; skip with an explicit notice until `SONAR_TOKEN`, `SONAR_PROJECT_KEY`, and `SONAR_ORGANIZATION` are configured.
- Keep KtLint/Detekt report-only until existing findings are resolved; a passing CI build is not a zero-finding assertion.
- Verify workflow YAML parsing and inspect the resulting PR checks. Do not merge the GeckoView/Tor PRs until their overlapping Activity changes are reconciled and all required checks/reviews are current.

## Maturity ladder

Use `docs/ARCHITECTURE_MATURITY_ROADMAP.md` as the implementation contract. Basic means responsibilities are separated; Standard adds deterministic lifecycle/error handling and JVM coverage; Advanced adds enforceable security/resource limits and adversarial regression tests; Production-grade requires physical-device, performance, privacy-leak, recovery, and release evidence. Never promote a workstream based on compilation alone.
