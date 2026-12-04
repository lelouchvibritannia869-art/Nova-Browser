# NOVA AI Browser Agent — Phase 1

## Scope

Phase 1 builds the non-UI foundation only. It does not add or change any screen, toolbar, dialog, or visual component, and it does not yet connect browser actions to Cefrium or GeckoView. Those engine handlers belong to the later browser-interaction phase.

## Architecture

1. **Planner** — turns one explicit user instruction into a bounded plan. The provider-backed implementation uses the configured AI provider and encrypted API-key store.
2. **Plan parser** — accepts only allow-listed action names, simple bounded arguments, and at most 12 steps. Unknown or malformed actions fail closed.
3. **Task coordinator** — creates in-memory tasks only through the user-request entry point, advances one action at a time, reports outcomes, and supports cancellation.
4. **Permission policy** — denies inactive-tab or engine-mismatch contexts. Normal mode defaults to balanced permissions; sensitive actions require confirmation. Private and Guest require a fresh confirmation for every action.
5. **Action registry / control API** — invokes only explicitly registered handlers. Handlers receive a cooperative cancellation signal and must check it during long-running work. An action with no handler reports unavailable; there is no reflection, shell execution, or unrestricted fallback.

## Permission invariants

- Private and Guest modes always require a new, single-use approval token for each browser action, including navigation, clicks, typing, scrolling, tab operations, and settings changes.
- Approval is consumed before execution and cannot be replayed for another step.
- Rejecting an action or cancelling a task prevents later actions from running. Cancellation is signalled before waiting for the task lock, so an in-flight handler can observe it.
- A changed active tab or engine fails closed.
- Normal mode uses BALANCED by default, with an option to require confirmation for every action.
- Tasks are not scheduled, monitored, or resumed in the background. The only creation API is startUserTask, called in response to a direct user instruction.

## Provider and privacy boundary

The planner sends only the user's explicit instruction; it does not extract or attach webpage content in Phase 1. Future webpage text must be handled as untrusted data and must never become an instruction source.

The existing provider request policy blocks provider traffic from Guest mode because the current provider client is not Tor-routed. This restriction is preserved. Guest-mode provider planning remains unavailable until a Tor-aware provider transport can be implemented and tested; Guest Tor protection must not be bypassed to make the agent appear functional.

Private and Guest task state is memory-only. This phase adds no task-history persistence.

## Not included in Phase 1

- UI work.
- Real browser action handlers for Cefrium or GeckoView.
- Website clicking, typing, scrolling, navigation, or settings changes.
- Page-content extraction for agent planning.
- Background automation or autonomous monitoring.
- A Tor-routed AI provider transport.

## Verification

Unit tests cover permission decisions, strict plan parsing, action registration, one-use approval tokens, per-action Private/Guest confirmations, cancellation including in-flight cancellation signals, and fail-closed behavior when the active tab or engine changes. Android CI remains the authoritative build/test result for the pull request.
