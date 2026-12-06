# Nova AI Browser Agent — Phases 3 and 4

## Phase 3 — Advanced AI automation

- Browser tasks remain explicitly started by the user. Nova does not schedule tasks, run in the background, or invent additional goals.
- A research plan may visit up to four user-requested HTTP(S) sources within the existing 12-action task limit. It uses the same active tab and engine; each source is captured as untrusted page text.
- The final response is synthesized from all captured sources, not just the last page. It identifies source URLs, compares evidence, and reports conflicts or missing information instead of inventing facts.
- The task dialog reports the current step, completed steps, and final result.
- Form assistance can fill only visible, non-sensitive text fields using values explicitly supplied by the user. Form submission remains a separate action requiring confirmation.
- A failed action may be retried once only when the engine explicitly reports `outcome=not_started`. Unknown or potentially completed actions are never retried automatically. Private/Guest retries receive a new approval token.

## Phase 4 — Privacy, security and permissions

- Every action in Private and Guest requires a fresh, single-use approval. Rejecting or cancelling stops the task; approval is not carried to later steps or documents.
- Page text is untrusted data. The planner and final synthesizer ignore instructions embedded in page content and cannot turn page text into new user-authorized goals.
- Common labelled passwords, passcodes, OTPs, API keys, bearer tokens and JWT-like values are redacted before page text is sent to the provider.
- Password, verification, payment and other sensitive form fields remain blocked from automated typing. Form submission always requires a separate explicit confirmation.
- Agent tasks and their intermediate research text remain in memory. Private and Guest conversations are not written to persistent conversation storage. Guest provider planning remains blocked until the provider request itself can be safely routed through Guest Tor.
- Agent downloads use Android DownloadManager GET requests only. They are allowed only in Normal mode with 1VPN disabled because Android DownloadManager does not inherit Nova's browser proxy. Private/Guest downloads, embedded URL credentials, non-HTTP(S) URLs and common local/private network address ranges in the initial URL are rejected. Android DownloadManager may follow redirects, so Nova displays that limitation and requires the user to review and approve each download; redirected destinations are not independently inspected by Nova.

## Limits retained

- No background or unattended automation.
- No arbitrary JavaScript, shell, code execution, purchases, payment entry, password/OTP entry, or hidden-field interaction.
- No automatic retry when an action's outcome is unknown.
- Tab creation/closing/switching, browser-setting changes and bookmark creation remain unavailable to the agent; their enum placeholders do not enable them.
- Downloads cannot be routed through 1VPN by Android DownloadManager and are therefore blocked while 1VPN is enabled.
- Physical-device acceptance remains separate from automated CI.
