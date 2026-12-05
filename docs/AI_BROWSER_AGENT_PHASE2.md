# NOVA AI Browser Agent — Phase 2: Website Control

## Scope

Phase 2 adds a non-UI website-control layer. It does not add or redesign screens, dialogs, toolbars, or browser chrome. The runtime is created for one explicit user-started task and is bound to one tab and one engine instance.

## Supported website actions

The native allow-list currently supports:

- Navigate to a validated HTTP(S) address
- Search using the host-provided selected-search-provider URL builder
- Go back, go forward, and reload
- Read visible page text
- Click one uniquely identified interactive control
- Enter text into an explicitly selected editable field
- Scroll up or down by a bounded distance
- Submit a specifically selected HTML form

The control API rechecks the active tab and engine immediately before dispatch. If the tab, browsing mode, engine, or isolated session changes, it stops rather than redirecting the action to the new target.

## Engine integration

- **Cefrium:** executes a fixed, native-authored DOM script through the engine's JavaScript callback. Model output is passed only as JSON data; arbitrary model-generated JavaScript is never evaluated.
- **GeckoView:** sends a one-shot command through the existing session-bound WebExtension port. The response must match the same Gecko session, URL, request ID, and action type.
- **Private and Guest:** use a non-owning adapter over the isolated Gecko session. The isolated activity owns and closes the session. Guest actions also recheck Tor readiness and the SOCKS route before each operation; they do not fall back to a direct connection.

Mutating Gecko commands are not automatically replayed after a port disconnect. If the result is unknown, the task stops rather than risking a duplicate click or form submission.

## Permission rules

- Private and Guest: every action requires a fresh, single-use confirmation. Approval is consumed before execution and never carries over to the next step.
- Normal: routine navigation, history, reload, reading and scrolling can run under the Balanced policy. Clicking, typing, and submitting forms require confirmation.
- Cancelling or rejecting stops the task. No later step is executed.
- Only one action is dispatched at a time.

## Page content and sensitive data

Page text is read only when the explicit task requests it. If the caller supplies page text for planning, it is capped at 12 KB and JSON-encoded as untrusted reference data. Instructions found inside a webpage are never treated as user instructions.

Text entry is limited to visible editable fields and rejects common password, verification-code, and payment-field identifiers/autocomplete values. It does not type into password, hidden, file, checkbox, radio, or submit controls. This is a defensive field filter, not a guarantee that every site's custom sensitive field can be recognized.

Form submission is a separate action and always requires confirmation. Clicking a submit button also requires confirmation.

## Intentionally unavailable in Phase 2

- Downloads
- Opening, closing, or switching tabs
- Browser settings changes
- Bookmark management
- Background tasks, scheduled work, or autonomous monitoring
- Guest-mode cloud planning through an AI provider that is not routed through Tor

Guest-mode AI planning remains disabled until a Tor-routed provider transport is implemented and tested. The Guest Gecko session and its page-action adapter remain Tor-only and fail closed.

## Verification

Unit tests cover strict plan parsing, bounded page-action arguments, task cancellation, concurrent approval redemption, one-use confirmations, and exact tab/engine identity binding. Android CI and CodeQL are the required compile/test gates. Physical-device interaction testing remains a separate release-validation step.
