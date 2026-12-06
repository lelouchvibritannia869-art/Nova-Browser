# Nova browser network routing

## Route boundaries

| Browser mode | Engine/profile | Route |
| --- | --- | --- |
| Normal tabs, 1VPN off | Cefrium by default; GeckoView may be selected | Direct |
| Normal tabs, 1VPN on | Cefrium default profile | Official 1VPN HTTPS proxy |
| Private mode | Isolated GeckoView profile | Direct; separate from the 1VPN switch |
| Guest mode | Isolated GeckoView profile | Embedded Tor SOCKS proxy; no direct fallback |

The 1VPN switch is a browser setting. It does not route Nova account sync, email authentication, or other Android app services. When enabled, regular tabs are pinned to Cefrium because GeckoView does not expose a supported profile proxy API.

Private and Guest launch in a dedicated GeckoView process after the normal engines are closed. Each mode has a separate temporary profile and storage context. Guest mode waits for the embedded Guardian Project Tor service, verifies a Tor exit through that service's SOCKS port, and only then starts GeckoView with remote DNS through SOCKS. If Tor is unavailable or lost, Nova does not switch Guest traffic to a direct route. Private mode is direct and does not start Tor.

Both proxied profiles disable WebRTC UDP that would bypass the proxy. This reduces IP leaks from WebRTC, but it does not turn the 1VPN proxy into a device-wide VPN. Engine component updates and Android-level services are outside the browser profile route.

## 1VPN implementation

Nova uses the public free Singapore proxy nodes published by the official 1VPN browser extension and refreshes the host list from https://1vpn.org/api/get_proxy_servers/. Proxy authentication is answered only for a hostname in the official free-node allowlist. The initial official fallback node is installed before the first page navigation; the dynamic list refresh runs in the background. A proxy failure is surfaced to the user, and fixed-proxy mode has no direct fallback.

## Guest Tor setup

The app bundles Guardian Project's Tor service library. Nova waits for its service status and SOCKS port, then checks a Tor exit through that exact SOCKS listener before opening Guest GeckoView. Guest mode remains unavailable if startup or verification fails; there is no direct fallback.

## Validation still required

Run an Android device test with Guest Tor starting, stopping and reconnecting; check the public IP from Normal tabs with 1VPN on/off; confirm Guest DNS resolves through Tor; and verify no direct fallback after Tor is stopped. Test WebRTC behavior on the pinned GeckoView version. These checks require a real device and are not claimed as completed by source inspection alone. Nova does not claim Tor Browser equivalence, system-wide VPN protection, or complete DNS/WebRTC anonymity.


## Ephemeral session memory

Private and Guest engines are not evicted by the background live-engine budget while their tabs remain open. Closing the final incognito browser can erase cookies, storage, and cache, so Nova evicts Normal background engines first. If only Private/Guest engines remain, the live-engine count may temporarily exceed the two-engine soft budget; Nova warns the user and the user can close an ephemeral tab to release its memory. The session is cleared when its last tab closes.
