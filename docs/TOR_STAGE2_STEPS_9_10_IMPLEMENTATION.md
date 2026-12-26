# Nova Guest Tor — Stage 2 Steps 9–10 implementation record

Status: source implementation and JVM regression coverage committed for review. Physical-device acceptance remains outstanding and is intentionally excluded.

## Stage 2, Step 9 — relay invalidation and recovery

- The relay now runs a bounded 250 ms Tor-readiness watchdog. Loss of verified Tor readiness permanently invalidates that relay instance, closes its loopback listener and tracked sockets, clears proxy credentials, advances its generation, and stops its workers. It cannot be restarted; recovery must construct and RSA-authenticate a fresh relay.
- New proxy handshakes are rejected when Tor is not ready. Existing tunnel pumps also re-check relay generation and Tor readiness before reads/writes, and invalidation closes sockets to unblock stalled I/O.
- Activity relay preparation captures the controller's binding generation. A prepared relay is accepted only if the same service generation, bound service, verified readiness, and SOCKS port are still current. A Tor restart/rebind therefore cannot publish a relay prepared against an obsolete service generation, even if the new daemon reuses the same port.
- Tor loss, control-channel failure, service disconnect, and explicit stop invalidate the old relay. Recovery remains explicit and requires a fresh bootstrap, SOCKS authentication capability probe, and verified Tor exit before a new relay is created. No direct-network fallback is introduced.
- Regression coverage includes daemon/readiness loss, active tunnel invalidation, stale generation rejection, restart state, and concurrent request handling. Existing controller lifecycle tests continue to cover service disconnect/reconnect and stale startup results.

## Stage 2, Step 10 — navigation/document-bound site identity

- The pinned dependency is `org.mozilla.geckoview:geckoview:149.0.20260330092855`. The implementation uses its existing `NavigationDelegate.onLoadRequest(LoadRequest)` callback and `LoadRequest.isRedirect`, plus `ProgressDelegate.onPageStart/onPageStop`, `NavigationDelegate.onLocationChange/onLoadError`, and `ContentDelegate.onExternalResponse`. No synthetic navigation-ID API is assumed.
- Relay navigation transactions now distinguish Gecko-confirmed redirects from independent navigations. A redirect extends the current transaction only when its `triggerUri` matches the current URI chain; an unrelated/stale redirect is treated as an independent navigation. A new user/history navigation supersedes it with a fresh token, including a second navigation to the same destination site. Late commits/cancellations for superseded tokens are no-ops.
- `onLocationChange` is informational only; it does not commit identity. A transaction commits only after its associated document has started and its page-stop callback reports success. Failed loads, cancellation/error callbacks, and downloads cancel only the exact normalized URI chain that they belong to.
- A synchronized FIFO pairs Gecko's URI-bearing page-start events with its URI-less page-stop events. URI-bearing failure/download callbacks use exact normalized URI matching, not eTLD+1 matching. Stale callbacks cannot commit or roll back a newer transaction, even when both navigations share a registrable domain.
- The relay derives each Tor isolation username from the actual proxy destination host and the current Guest-session nonce. Thus old-document resources continue to use their own destination-site key while a cross-site navigation is pending; the old document is never reassigned the new document's top-level site key.
- Regression coverage includes rapid navigation, redirects, failed navigation, cancellation, downloads, stale same-site callbacks, and concurrent navigation events.

## Verification boundary

The automated source/JVM tests and CI checks must pass before merge. API 34 instrumentation and API 29 RSA compatibility instrumentation are CI/device-emulator checks; physical Android-device testing is not claimed here. No Stage 2 Step 11 or later work is included.
