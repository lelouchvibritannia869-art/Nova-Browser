# Nova browser network routing

## Route boundaries

| Browser mode | Engine/profile | Route |
| --- | --- | --- |
| Regular tabs, 1VPN off | Cefrium default profile or selected engine | Direct |
| Regular tabs, 1VPN on | Cefrium default profile | Official 1VPN HTTPS proxy |
| Private tabs | GeckoView private session | Direct; separate from the regular-tab 1VPN switch |
| Guest mode | Cefrium incognito profile | Orbot SOCKS5 at 127.0.0.1:9050 (Tor only) |

The 1VPN switch is a browser setting. It does not route Nova account sync, email authentication, or other Android app services. When enabled, regular tabs are pinned to Cefrium because GeckoView does not expose a supported profile proxy API. Gecko handoff is disabled while 1VPN is enabled. Android DownloadManager downloads are disabled while 1VPN is on because that service would bypass the browser profile; downloads initiated by Cefrium remain inside the proxy-routed browser profile.

Private tabs remain on GeckoView and are not covered by the 1VPN switch. Guest mode is deliberately pinned to Cefrium's in-memory incognito profile because its profile-level SOCKS5 proxy can be applied before the first navigation. Guest downloads are cancelled so they cannot write persistent files. At least one Guest engine is retained while any Guest tabs remain; when switching away from or closing a Guest tab, Nova keeps a successor Guest engine alive before releasing the old one. Closing the last Guest tab releases the in-memory profile.

## 1VPN implementation

Nova uses the public free Singapore proxy nodes published by the official 1VPN browser extension and refreshes the host list from https://1vpn.org/api/get_proxy_servers/. Only official free-node domains are accepted. Candidate nodes are checked with certificate-validated TLS and an authenticated HTTP CONNECT probe on port 443, and a main-frame proxy failure triggers a throttled node refresh. The current proxy host remains trusted until the shared Cefrium profile has accepted a replacement; profile refresh is applied even if the browser surface that initiated discovery has already closed. If no refreshed node can be applied, Nova installs a local fail-closed proxy sink and revokes credentials for the removed host. It never clears the proxy to fall back to a direct connection.

Proxy authentication is answered only for a hostname in the active trusted-node set. Proxied profiles disable WebRTC UDP that would bypass the browser proxy. These protections do not turn 1VPN into a device-wide VPN.

## Tor / Orbot setup

1. Install the official Orbot app from the Tor Project distribution.
2. Open Orbot and connect it using the default SOCKS port 9050.
3. Return to Nova and create a Guest tab.

Guest creation checks run on a worker thread, not the Android UI thread. Nova requires the Orbot package to be installed, completes a SOCKS5 handshake, and then makes a TLS-validated request to `https://check.torproject.org/api/ip` through the SOCKS proxy. Guest mode opens only when the response reports `IsTor: true`; a local SOCKS service that is not exiting through Tor is rejected. If the check fails, Nova offers to open or install Orbot and does not create the Guest tab. If Orbot is disconnected after Guest mode opens, the fixed proxy fails closed; Nova does not fall back to a direct connection.

The Tor check verifies the network exit, but Android does not expose a supported cross-app API for Nova to cryptographically identify the local process owning port 9050. Use the official Orbot app and do not use Guest mode if you suspect another app is tampering with local network services.

## Validation still required

Run Android device tests for: 1VPN IP changes and node rotation; proxy disconnection with no direct fallback; Guest Tor exit and DNS; Guest profile persistence across tab switches and closure of the last Guest tab; Guest download cancellation; 1VPN DownloadManager/handoff blocking; and WebRTC leak protection. These checks require a real device and are not claimed as completed by source changes alone.
