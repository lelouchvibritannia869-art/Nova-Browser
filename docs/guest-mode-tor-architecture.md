# Nova Guest mode: embedded Tor + GeckoView

Regular tabs use Cefrium in MainActivity. Private mode opens GeckoView in a separate :gecko_browser process with direct networking and does not start Tor. Guest mode opens GeckoView in that process and binds Guardian Project's TorService. MainActivity closes its active native engine before launch and recreates the regular tab after return.

Guest waits for TorService.STATUS_ON (first established circuit), obtains its SOCKS port, then verifies the Tor Project check API through that exact SOCKS listener and requires IsTor=true before creating GeckoRuntime. Guest Gecko preferences set SOCKS5, remote DNS through SOCKS, no proxy bypass, no direct failover, disable TRR, DNS prefetch, speculative connections, HTTP/3 and WebRTC, and enable fingerprinting resistance and first-party isolation.

Private explicitly disables GeckoView's external config file and never binds TorService. The isolated process is terminated on exit so a later Private session cannot inherit the Guest proxy runtime. Downloads are disabled in isolated browsing.

This is the broad embedded-Tor-plus-GeckoView architecture used by Tor Browser for Android, not a claim that Nova includes every Tor Browser patch or has passed an anonymity audit. Device tests must still verify Tor exits in Guest, direct exits in Private and Cefrium, DNS/WebRTC behavior, fail-closed behavior after Tor disconnects, and memory use on low-RAM devices.
