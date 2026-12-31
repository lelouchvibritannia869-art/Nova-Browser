# Unified Browser Engine Contract

Nova keeps Cefrium and GeckoView as separate native engines. This contract unifies the observable browser state without sharing cookies, profiles, storage, or native sessions.

## Shared state

`BrowserEngine.stateSnapshot` is an immutable snapshot containing the active URL/title, loading state, back/forward availability, document generation, structured last error, and closed state. `observe()` delivers an initial snapshot and subsequent state changes; closing its `AutoCloseable` removes only that observer. Observer failures do not break native navigation.

The state reducer separates same-document URL changes from document starts, collapses duplicate native start notifications for the same in-flight URL, advances the document generation on a new document/reload, and rejects callbacks after close. Finish/error callbacks for a URL that no longer matches the active in-flight URL are ignored. Native engines continue to expose their legacy callbacks for compatibility; MainActivity consumes the shared state observer for tab loading/title/URL state.

## Capabilities and routing

`BrowserEngine.capabilities` is the explicit feature declaration. Unsupported defaults are false; the concrete adapters opt in only where implemented. State observation and structured errors are reported by both adapters. Stop-loading is reported only where a native stop API exists. Desktop mode, find-in-page, page text and allow-listed page actions are backed by engine methods. Download support is reported for both current adapters. Site-permission UI is deliberately reported unsupported until both native permission request paths are connected; callers must not infer it from engine type.

`networkRoute` exposes the configured route. Cefrium reports its selected route; Gecko's normal-tab adapter reports direct. Private/Guest sessions remain owned by the isolated Gecko activity and do not enter the normal-tab factory.

## Cancellation and lifecycle

`extractPageTextCancellable`, `extractAgentPageContextCancellable` and `findInPageCancellable` suppress callbacks after cancellation, so stale results cannot be delivered to a caller. `performPageActionCancellable` forwards cancellation to the native page-action cancellation closure. These wrappers do not claim to abort an underlying page-reader operation where the engine API does not expose cancellation.

Native `close()` remains the disposal boundary. State is marked closed only after native teardown succeeds (or Gecko's final close attempt), and the hub rejects late callbacks. MainActivity owns one engine per tab ID in its existing `engines` map and subscribes only after ownership is registered; subscriptions are released on engine close.

## Known implementation boundary

A fully unified permission/download request delegate and native popup/session-creation contract are not exposed yet. Existing Cefrium download coordination and Gecko external-response handling remain engine-specific. Site permissions remain explicitly unsupported in the capability snapshot. These are not represented as completed common APIs.
