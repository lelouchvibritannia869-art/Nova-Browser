# Nova AI Browser Agent — Phases 3 and 4

## Phase 3 — Advanced AI automation

- Browser tasks remain explicitly started by the user. Nova does not schedule tasks, run in the background, or invent additional goals.
- A research plan may visit up to four user-requested HTTP(S) sources within the existing 12-action task limit. It uses the same active tab and engine; each source is captured as untrusted page text.
- The final response is synthesized from all captured sources, not just the last page. It identifies source URLs, compares evidence, and reports conflicts or missing information instead of inventing facts.
- The task dialog reports the current step, completed steps, and final result.
- Form assistance can fill only visible, non-sensitive text fields using values explicitly supplied by the user. Form submission remains a separate action requiring confirmation.
- A failed action may be retried once only when the engine explicitly reports `outcome=not_started`. Unknown or potentially completed actions are never retried automatically. Private/Guest retries receive a new approval token.
- In Normal mode, the agent can open background tabs, close one uniquely matched inactive tab, select one uniquely matched inactive tab (as the final action), change the search provider or home page, and bookmark the current page. Tab/settings changes are allow-listed; no arbitrary preference writes are exposed. These persistent app-level operations are deliberately unavailable in Private/Guest; those activities remain single-session and isolated.
- Private and Guest have an AI task entry point in the isolated Gecko activity. Provider selection and encrypted API-key storage are shared settings, but task transcripts and page data are not persisted as conversations.

## Phase 4 — Privacy, security and permissions

- Every action in Private and Guest requires a fresh, single-use approval. Rejecting or cancelling stops the task; approval is not carried to later steps or documents.
- Page text is untrusted data. The planner and final synthesizer ignore instructions embedded in page content and cannot turn page text into new user-authorized goals.
- Common labelled passwords, passcodes, OTPs, API keys, bearer tokens and JWT-like values are redacted before page text is sent to the provider.
- Password, verification, payment and other sensitive form fields remain blocked from automated typing. Form submission always requires a separate explicit confirmation.
- Agent tasks and their intermediate research text remain in memory. Private and Guest conversations are not written to persistent conversation storage. Guest provider planning uses an explicit OkHttp SOCKS5 transport bound to the verified Guardian Project TorService port; the SOCKS5 request carries the provider hostname for proxy-side DNS, redirects and automatic retries are disabled, and if the route or SOCKS handshake is unavailable, planning fails without trying a direct connection. Private provider traffic remains direct.
- Normal-mode agent downloads use Android DownloadManager GET requests only and are blocked while 1VPN is enabled because DownloadManager does not inherit Nova's browser proxy. Private/Guest downloads instead use the active GeckoSession network route, including Guest Tor. Files are staged inside the isolated profile (250 MB limit), then exported only through the Android save picker; temporary copies are deleted when the isolated session closes.
- Agent downloads reject embedded URL credentials, non-HTTP(S) URLs and common local/private network address ranges. In isolated mode, Gecko blocks a redirected agent navigation before loading it unless scheme, host, effective port, path and query still match the requested destination.

## Limits retained

- No background or unattended automation.
- No arbitrary JavaScript, shell, code execution, purchases, payment entry, password/OTP entry, or hidden-field interaction.
- No automatic retry when an action's outcome is unknown.
- Tab creation, closing and switching are available only for Normal tabs. Opening creates a background tab; closing is limited to a uniquely matched inactive tab; switching is a terminal action. Private/Guest remain single-session isolated activities.
- Agent-controlled settings are limited to the search provider and home page.
- Android DownloadManager cannot inherit 1VPN, so Normal-mode agent downloads remain blocked while 1VPN is enabled.
- Physical-device acceptance remains separate from automated CI.
