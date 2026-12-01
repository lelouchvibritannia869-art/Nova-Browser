# Nova browser network routing

## Route boundaries

| Browser mode | Engine/profile | Route |
| --- | --- | --- |
| Regular tabs, VPN off | Cefrium default profile | Direct |
| Regular tabs, VPN on | Cefrium default profile | Official 1VPN HTTPS proxy |
| Private tabs | GeckoView private session | Direct; separate from the regular-tab VPN switch |
| Guest mode | Cefrium incognito profile | Orbot SOCKS5 at 127.0.0.1:9050 (Tor only) |

The 1VPN switch is a browser setting. It does not route Nova account sync, email authentication, or other Android app services. When enabled, regular tabs are pinned to Cefrium because GeckoView does not expose a supported profile proxy API.

Guest mode is deliberately pinned to Cefrium's in-memory incognito profile because its profile-level SOCKS5 proxy can be applied before the first navigation. Guest mode is blocked until Orbot's local SOCKS listener accepts a connection. If Orbot disconnects later, the fixed proxy fails closed; Nova does not fall back to a direct connection. Closing the last Guest browser releases the in-memory profile.

Both proxied profiles disable WebRTC UDP that would bypass the proxy. This reduces IP leaks from WebRTC, but it does not turn the 1VPN proxy into a device-wide VPN. Engine component updates and Android-level services are outside the browser profile route.

## 1VPN implementation

Nova uses the public free Singapore proxy nodes published by the official 1VPN browser extension and refreshes the host list from https://1vpn.org/api/get_proxy_servers/. Proxy authentication is answered only for a hostname in the official free-node allowlist. The initial official fallback node is installed before the first page navigation; the dynamic list refresh runs in the background. A proxy failure is surfaced to the user, and fixed-proxy mode has no direct fallback.

## Tor / Orbot setup

1. Install Orbot from the official Tor Project distribution.
2. Open Orbot and connect it.
3. Wait until Orbot reports Connected.
4. Return to Nova and create a Guest tab.

Nova verifies that the Orbot package is installed, completes a local SOCKS5 handshake at 127.0.0.1:9050, and requests the Tor Project check endpoint through that SOCKS route. Guest mode is created only when the TLS-validated response explicitly reports `IsTor: true`. If any check fails, Nova offers to open or install Orbot and does not create the Guest tab.

## Validation still required

Run an Android device test with Orbot connected/disconnected, check the public IP from regular tabs with 1VPN on/off, confirm Guest mode resolves DNS through Tor, verify no direct fallback when either proxy is stopped, and test WebRTC leak protection. These checks require a real device and are not claimed as completed by the source change alone.


## Ephemeral session memory

Private and Guest engines are not evicted by the background live-engine budget while their tabs remain open. Closing the final incognito browser can erase cookies, storage, and cache, so Nova evicts Normal background engines first. If only Private/Guest engines remain, the live-engine count may temporarily exceed the two-engine soft budget; Nova warns the user and the user can close an ephemeral tab to release its memory. The session is cleared when its last tab closes.
