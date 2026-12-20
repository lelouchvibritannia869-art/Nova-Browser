# Nova AI Browser Agent — Phase 5

## Implemented in this change

- The user-started agent plan and strict JSON parser now allow up to 20 actions instead of 12.
- The action allow-list is unchanged. The agent still cannot execute arbitrary JavaScript, shell commands, native code, or unregistered browser operations.
- Existing coordinator behavior is unchanged: at most one action is dispatched per coordinator call; the task remains bound to the original tab and engine; cancellation and uncertain-outcome handling remain fail-closed.
- Every action in Private and Guest mode continues to require a fresh, single-use approval. The approval is bound to the current document generation and exact tab/engine instance.
- Normal mode retains its existing balanced confirmation policy and optional confirm-every-action setting.
- Guest provider planning still requires the verified Tor SOCKS route and never falls back to direct networking.

## Capability boundary

The existing browser action surface covers HTTP(S) navigation and search, back/forward/reload, page-text extraction, visible-element click, text entry, scrolling, explicit form submission, supported downloads, and Normal-mode tab/bookmark/selected-setting controls.

"Do anything in the browser" means using the browser operations Nova actually exposes to carry out the user's requested task. It does not mean arbitrary code execution or bypassing engine/profile boundaries. Private/Guest tab-management and persistent app settings remain unavailable because those sessions use a separate isolated activity and must not write Normal-profile data.

## Still not complete

Dynamic re-planning after every observation, durable resumable checkpoints, long-term user memory, multimodal screenshot/PDF/voice understanding, automatic model discovery, generalized multi-source search, and additional engine-native controls remain unimplemented. Physical-device acceptance and live provider compatibility are also still required. This PR does not claim full human-equivalent browser control.

Temporary line used to verify automatic Copilot code review on push.
