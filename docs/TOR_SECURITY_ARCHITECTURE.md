# Nova Guest Mode Tor Security Architecture

Status: source-level design. Device-level verification pending.

## Verification level distinction

All checks in this document are **source-level** (static analysis and JVM unit
tests) unless explicitly marked as device-level. No claim is made about
device-level anonymity, Tor Browser equivalence, or system-wide protection until
verified on a physical Android device running the signed APK.

## State machine

Guest networking uses a fail-closed state machine: STOPPED → STARTING → BOOTSTRAPPING → READY → STOPPING / FAILED.

- Guest GeckoView runtime is created only after Tor bootstrap completes and the Tor Project check API returns IsTor=true through the same SOCKS listener.
- On failure, Guest mode is unavailable; no direct fallback is attempted.
- Tor readiness is revalidated after network changes and after process recreation.
- On unexpected Tor loss (STATUS_OFF or service disconnection), the dedicated thread-safe Tor-loss handler in `IsolatedGeckoActivity.kt` immediately suspends Guest navigation and network activity, deactivates the Gecko session, cancels in-flight Guest network operations (AI planning token + runtime task, pending downloads/exports), closes the Guest runtime when safe suspension cannot be guaranteed, and never allows direct network fallback. Restoration requires a fresh Tor bootstrap and IsTor=true verification.
- Recovery lifecycle: `handleTorLoss()` sets `torLost`, `torLossHandled`, `guestNavigationSuspended` and disables navigation. Recovery is triggered via the fail() retry (`stopTor(); startTor()`), which re-boots Tor, verifies the SOCKS exit and IsTor=true, and only then resets `torLost`/`torLossHandled`/`guestNavigationSuspended` and re-enables navigation/controls. Flags are NOT reset at the start of `startTor()` — only after a genuinely verified recovery. A previous failure is cleared on genuine recovery so a later failure is still handled. Executors are not permanently shut down during loss; they are recreated if needed.

## Components

- Guardian Project TorService (bundled) provides SOCKS5.
- GeckoView preferences: SOCKS5, remote DNS through SOCKS, no proxy bypass, no direct failover, TRR disabled, DNS prefetch/speculative connections disabled, HTTP/3 and WebRTC disabled, fingerprinting resistance and first-party isolation enabled.
- Isolated Gecko profile per Guest session; no profile sharing with Normal/Private.
- `network.proxy.failover_direct: false` and `network.proxy.no_proxies_on: ""` guarantee traffic cannot escape the Tor SOCKS route.

## Destination policy

`BrowserNetworkRoutingPolicy.blocksNonPublicDestination()` blocks loopback,
unspecified (`0.0.0.0`, `::`), private (RFC 1918 / RFC 4193 / RFC 6598),
link-local, site-local, multicast, and IPv4-mapped IPv6 destinations for
non-direct (TOR / ONE_VPN) routes. IP literals are classified via
`InetAddress` (not string matching); hostnames are not DNS-resolved here to
avoid leaks. Navigation and the agent navigation gate use this policy.

## Limitations

- Protection applies to Guest GeckoView traffic only. App-level services, OS traffic, and engine updates are out of scope.
- Device-level DNS/WebRTC/anonymity verification not yet completed.
- Source-level checks confirm the intended fail-closed design; they do not substitute for physical-device testing.
