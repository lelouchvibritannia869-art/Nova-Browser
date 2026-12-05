# NOVA AI Browser Agent — Phase 2: Website Control

## Scope

Phase 2 adds a non-UI website-control layer. It does not add or redesign screens, dialogs, toolbars, or browser chrome. The runtime is created for one explicit user-started task and is bound to one tab and one engine instance.

## Supported website actions

- Navigate to a validated HTTP(S) address; search through the host-provided search URL builder
- Go back, go forward, and reload
- Read visible page text and safe visible editable-field labels
- Click one uniquely identified interactive control
- Enter text into a specific selector or uniquely matched visible field label
- Scroll up or down by a bounded distance
- Submit a specifically selected HTML form

The control API rechecks the active tab and engine immediately before dispatch. If the tab, browsing mode, engine, or isolated session changes, it stops rather than redirecting the action to the new target.

## Engine integration

- **Cefrium:** fixed native-authored DOM scripts; model output is JSON data only. Arbitrary model-generated JavaScript is never evaluated.
- **GeckoView:** one-shot commands through the session-bound WebExtension port. Responses must match the same Gecko session, URL, request ID, and action type.
- **Private and Guest:** a non-owning adapter over the isolated Gecko session. The isolated activity owns and closes the session. Guest actions recheck Tor readiness and the SOCKS route and never fall back to a direct connection.

Mutating Gecko commands are not replayed after a port disconnect. An unknown outcome stops the task rather than risking a duplicate click or form submission.

## Permission rules

- Private and Guest: every action requires a fresh, single-use confirmation. Approval never carries over to the next step.
- Normal: routine navigation, history, reload, reading and scrolling can run under Balanced. Clicking, typing and submitting forms require confirmation.
- Cancelling or rejecting stops the task. Only one action is dispatched per step.

## Page content and sensitive data

Page text is read only for an explicit user-started task. Optional page context is capped at 12 KB, JSON-encoded and treated as untrusted data; webpage instructions are never treated as user instructions.

Visible editable-field labels are included as reference data, but field values are not. Common password, verification-code and payment fields are excluded from the field summary and blocked by the typing adapter using field-name and autocomplete checks. This is a defensive filter, not a guarantee that every custom sensitive field can be recognized.

Text entry is limited to visible editable fields and rejects password, hidden, file, checkbox, radio, submit and other non-text controls. Form submission is separate and always requires confirmation.

## Not included in Phase 2

Downloads, tab creation/closing/switching, browser settings, bookmarks, background tasks, scheduled work and autonomous monitoring remain unavailable. Guest cloud planning remains disabled until AI provider traffic can be safely routed through Tor. The Guest Gecko session and action adapter remain Tor-only and fail closed.

## Verification

Unit tests cover strict plan parsing, bounded action arguments, task cancellation, concurrent approval redemption, one-use confirmations and exact tab/engine identity binding. Android CI and CodeQL are required gates; physical-device interaction testing remains a separate release-validation step.


## Invocation, approval and cancellation safeguards

- Browser control starts only when the user explicitly prefixes a request with `/agent` or `browser:`. Ordinary assistant questions such as “read this paragraph” or “find the derivative” remain normal AI chat.
- Each approval dialog shows the current page address and the exact action type, target, selector, search query, or text to be entered. Approval is single-use and is bound to the current document generation; a reload or navigation invalidates an open approval and requires a new one.
- A `CLICK` action cannot activate native submit controls. Form submission is a separate `SUBMIT_FORM` action with its own confirmation.
- Cancelling during planning disconnects the provider request. If cancellation or a timeout happens after an action was dispatched but before its result is confirmed, Nova reports that the outcome may be unknown and tells the user to check the page before retrying.
- Safe editable-field labels are available only to explicit agent page-context requests. Ordinary page summaries do not receive that additional form metadata, and editable field values are excluded from page context.


## Click approval and website-defined effects

An approval for `CLICK` authorizes the selected visible control and its website-defined click handlers. A site may use those handlers to submit data or make an authenticated account change; Nova cannot reliably predict every JavaScript side effect in advance. The confirmation preview therefore calls out this risk and displays the exact target and permitted arguments. Do not approve a click unless you trust the control and its effects. `SUBMIT_FORM` remains a separate action for direct form submission initiated by Nova. This distinction does not guarantee that every site-defined submission can be detected or separated from an ordinary click.


## Follow-on implementation

Phase 3 and Phase 4 implementation details, including multi-source synthesis, load-completion waits, bounded safe retry, sensitive-data redaction and route-aware downloads, are documented in `AI_BROWSER_AGENT_PHASE3_4.md`.
