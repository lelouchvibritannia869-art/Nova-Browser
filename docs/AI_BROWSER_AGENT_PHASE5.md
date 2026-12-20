# Nova AI Browser Agent — Phase 5

## Implemented in this change

- The user-started agent plan and strict JSON parser allow up to 20 actions. Planning requests receive an 8,192-token output budget across OpenAI-compatible, Anthropic and Gemini protocols; normal assistant requests retain the existing 1,400-token default. The budget is validated and capped.
- The action allow-list is unchanged. The agent cannot execute arbitrary JavaScript, shell commands, native code, or unregistered browser operations.
- The coordinator dispatches at most one action per call and binds a task to the original tab, browsing mode and engine instance.
- Cancellation, one safe retry only when dispatch is confirmed not to have started, and fail-closed handling of unknown outcomes are retained.
- Every action in Private and Guest mode requires a fresh, single-use approval bound to the current document generation and exact tab/engine instance.
- Normal mode retains its balanced confirmation policy and optional confirm-every-action setting.
- Guest provider planning requires the verified Tor SOCKS route and never falls back to direct networking.
- Inactive assistant controls were removed from the UI rather than presenting nonfunctional tool switches, a reasoning-effort selector, or unsupported attachment choices. API-key management remains available.

## Existing research capability

Bounded multi-source research is already implemented in Phase 3: a user-requested task can visit up to four explicitly requested HTTP(S) sources, extract their page text, and synthesize a comparison from the captured sources. Page content is treated as untrusted data. This is not unrestricted web crawling, autonomous source discovery, or dynamic replanning.

## Capability boundary

The existing browser action surface covers HTTP(S) navigation and search, back/forward/reload, page-text extraction, visible-element click, text entry, scrolling, explicit form submission, supported downloads, and Normal-mode tab/bookmark/selected-setting controls.

“Do anything in the browser” means using only the browser operations Nova actually exposes to carry out the user's requested task. It does not mean arbitrary code execution or bypassing engine/profile boundaries. Private/Guest tab-management and persistent app settings remain unavailable because those sessions use a separate isolated activity and must not write Normal-profile data.

## Outstanding work — not represented as completed

- Dynamic replanning from fresh page observations after each action. The current plan is bounded and generated before execution; page results do not cause an automatic new plan.
- Durable, resumable Normal-mode task checkpoints. Agent task state and intermediate research text remain in memory; Private/Guest must remain ephemeral.
- Optional, user-controlled long-term AI memory with explicit retention, inspection and deletion controls. No such feature is currently exposed.
- Screenshot/image, PDF-document and voice input pipelines, including provider-specific capability checks and privacy-safe attachment handling.
- Provider model discovery and validation. Model IDs remain editable, but Nova does not currently fetch and reconcile live model catalogs for each provider.
- Broader engine-native actions where the active engine exposes safe, testable APIs.
- Live provider compatibility tests and physical-device acceptance across Normal, Private and Guest/Tor flows.

## Validation status

The parser and coordinator have unit coverage for the 20-action boundary, allow-listed actions, cancellation, target binding, one-use approvals, and retry behavior. Automated CI for the current PR must pass before merge. Automated CI does not replace live provider tests or physical-device validation. BrowserStack was not used for this change.
