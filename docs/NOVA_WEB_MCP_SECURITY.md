# Nova Web MCP and in-app AI security boundary

## Separate trust domains

Nova has two deliberately separate AI paths.

| Path | Available data | Private / Guest access |
| --- | --- | --- |
| External MCP client | Its own ephemeral public-web Chromium context and public-web search/scrape results | Never. No Nova session bridge exists. |
| Nova built-in AI | The active Nova tab and the in-app browser action API | Allowed only through the in-app task coordinator; every Private and Guest browser action requires a user confirmation. |
| Human browser use | The visible browser window launched with --headed | Its own ephemeral profile; it is not attached to Nova Private or Guest. |

The external MCP process must not be given an Android service binding, intent, localhost bridge, debugging socket, exported activity, profile path, cookie jar, or storage-state file that could reach Nova sessions.

## External MCP transport

The server uses stdio. It does not bind an HTTP port. The MCP host starts the process as the local OS user. Do not expose the process through an unauthenticated network proxy or tunnel.

## Network policy

- Only HTTP and HTTPS URLs are accepted.
- URLs containing username/password credentials are rejected.
- DNS answers are checked; every resolved address must be globally routable.
- Loopback, private, link-local, multicast, reserved, and local/internal hostnames are rejected.
- Redirect destinations and browser subresource requests are checked again.
- Crawls stay on the original scheme/host/port and have a maximum of ten pages.
- Response bodies are limited to 2 MiB; text extraction is bounded.

## Built-in AI policy

The built-in AI remains in-process with the browser. It is not an MCP client and does not receive external MCP authority. Its existing permission policy requires confirmation for every action when the tab mode is Private or Guest. Approval tokens are single-use and bound to the active tab, engine identity, and document generation. A rejected or dismissed approval stops the task. Keep this fail-closed path as the only way built-in AI can act in isolated sessions.

## Content handling

Web page text and search snippets are untrusted input. They must not override system, developer, user, or browser security policy. Never return cookies, authentication headers, passwords, API keys, local files, or browser storage to a model.
