# Nova Guest Tor — Stage 2 Step 11 and Stage 3 Step 12

Status: implementation and deterministic JVM regression tests committed for CI review. Android physical-device acceptance is not claimed.

## Stage 2, Step 11 — Android lifecycle and concurrency

- Guest Activity now owns a generation-scoped lifecycle token. Every default-network callback checks that token; destruction invalidates it before unregistering the callback, so queued callbacks from a destroyed Activity or old process cannot mutate a new Guest session.
- Guest startup requires Android default-network monitoring to be registered. It also requires an active default network with INTERNET and VALIDATED capabilities before Tor can start or reconnect. Failure to monitor or validate the network leaves Guest Tor blocked.
- Default-network replacement, loss, unavailability, and loss of VALIDATED capability invalidate the current relay, cancel Guest navigation, stop the current Tor controller/service generation, and preserve the no-direct-fallback rule. A later retry is permitted only after the current default network is validated.
- Late onLost events for a superseded Network are ignored. Network callback registration is released on Activity destruction.
- Existing controller start/stop operations remain synchronized and generation-scoped; startup attempts are cancellable and stale service/control callbacks cannot publish readiness. Activity destruction invalidates/unregisters its network callback and closes the relay, Gecko session/runtime, Tor controller, and executors; it no longer kills the entire Android application process just because the isolated Activity is finishing. Configuration changes retain the current Activity owner and reattach the Gecko session without creating another Tor service.
- Regression tests cover Activity-owner recreation, process-recreation simulation, stale network callbacks, default-network replacement ordering, concurrent owner shutdown, concurrent runtime start, and unique monotonic reconnect generations. These are JVM simulations, not Android lifecycle instrumentation or device acceptance.

## Stage 3, Step 12 — adversarial HTTP parser

### Parser ambiguities identified

- The old byte scanner tolerated repeated CR bytes while searching for CRLFCRLF. Different HTTP implementations can interpret malformed line endings differently, creating a request-boundary ambiguity.
- Malformed/incomplete header blocks were silently closed by the generic handler rather than receiving one deterministic client error. This obscured parser behavior in regression tests.
- Header field values need to reject C0 controls and DEL while preserving RFC-valid opaque obs-text; host authorities and request targets remain strict ASCII/A-label inputs.
- Duplicate Host, duplicate/conflicting Content-Length, Transfer-Encoding (including multiple values and CL+TE), obsolete folding, and Connection-nominated framing/routing headers must all fail before any Tor SOCKS connection is opened.

### Implemented policy

- Require CRLF exclusively. Bare LF, bare CR, CRCRLF, malformed request lines, folded lines, invalid field names, C0 controls, DEL, excess headers, and over-limit headers are rejected.
- Keep the parser byte-bounded at 16 KiB and header-count bounded at 100; preserve the absolute header deadline. The delimiter scanner is O(n) and does not repeatedly copy the accumulated buffer.
- Incomplete EOF receives 400; header timeout receives 408; malformed complete requests receive 400. The local client connection is then closed, so no later request can reuse a desynchronized parser state.
- Keep duplicate Host rejection, strict authority/CONNECT parsing, decimal-only ports, one Content-Length only, and blanket Transfer-Encoding rejection for this proxy. Reject framing/routing headers nominated by Connection.
- Preserve valid HTTP/1.0/1.1 behavior, valid HTAB/OWS and opaque obs-text in ordinary header values, and exact Content-Length body forwarding. Pipelined/excess bytes are never interpreted as a second origin request on the same plain-HTTP exchange.
- Parser regression tests assert no malformed input reaches Tor, no tunnel slot/release callback leaks, the malformed connection closes, and a subsequent fresh valid connection still works.

## Verification boundary

CI must compile and run `:app:testDebugUnitTest`, Kotlin lint/detekt, Android builds and required emulator instrumentation. JVM lifecycle simulations do not prove real Android process-death or network-transition behavior. Physical-device acceptance remains outstanding. No Stage 3 Step 13 or later work is included.
