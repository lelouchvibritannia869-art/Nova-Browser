# Nova vs Tor Browser — Guest Mode Parity Audit

Comparison scope: Nova Browser Guest Mode only (Guest-only GeckoView runtime,
Guest Tor routing, Guest session lifecycle, Guest network requests, Guest
storage/privacy, Tor bootstrap/connection/recovery/failure handling).

Normal Mode and Private Mode are NOT in scope unless a shared component
creates a demonstrable Guest Mode security problem. Nova's dual-engine
architecture is preserved.

Verification level legend:
- IMPLEMENTED_AND_VERIFIED — source AND behavior confirmed by executed tests.
- IMPLEMENTED_NOT_DEVICE_VERIFIED — source implements it; confirmed by
  source-level/JVM tests only; NOT confirmed on a physical Android device.
- PARTIALLY_IMPLEMENTED — some protection present but incomplete or gapped.
- MISSING — no implementation.
- UNSUPPORTED_BY_CURRENT_ENGINE — GeckoView/current integration cannot
  provide the protection.
- NOT_APPLICABLE — not relevant to Nova Guest Mode.
- NEEDS_INVESTIGATION — insufficient evidence to classify.

Important: A configuration value or preference is NOT treated as evidence of
an implemented-and-verified protection. Source-level checks confirm intended
design only; they do not substitute for physical-device testing.

## Baseline assumptions

Modern Tor Browser (Tor Project) properties referenced here are drawn from
public Tor Project design documentation and upstream Gecko/Tor Browser
behavior. They are stated as general architectural facts, not claims about
Nova. Where Nova cannot be verified, it is marked NOT_DEVICE_VERIFIED or
NEEDS_INVESTIGATION.

## Gap analysis table

| # | Property | Tor Browser behavior (baseline) | Nova Guest Mode current state | Classification | Required work | Test approach | Severity |
|---|----------|--------------------------------|------------------------------|----------------|---------------|---------------|----------|
| R1 | Every Guest web request via Tor proxy | All traffic forced through Tor SOCKS; no direct connections | GeckoRuntime created only after Tor bootstrap + IsTor verification; GeckoTorRuntimeConfig sets socks 127.0.0.1, remote DNS, failover_direct=false | IMPLEMENTED_NOT_DEVICE_VERIFIED | Confirm all GeckoView load paths use the isolated runtime | JVM test of route selection; device network-leak test | Critical |
| R2 | DNS resolution through Tor | Remote DNS via SOCKS; no local resolution | network.proxy.socks_remote_dns: true; TRR mode 5 (off); DNS prefetch disabled | IMPLEMENTED_NOT_DEVICE_VERIFIED | None (config present) | Device DNS-leak test against controlled resolver | Critical |
| R3 | Prevent accidental direct connections | Fail closed; no direct fallback | network.proxy.failover_direct: false; no_proxies_on: ""; handleTorLoss() suspends on loss | IMPLEMENTED_NOT_DEVICE_VERIFIED | Audit every GeckoView callback for direct loads | Device test: kill Tor mid-load, confirm no direct load | Critical |
| R4 | Prevent proxy bypass | No bypass of Tor SOCKS | SOCKS route applied at GeckoRuntime level; downloads use torService socks; agent proxy uses torService | IMPLEMENTED_NOT_DEVICE_VERIFIED | Audit downloads/AI/redirects/background paths | Device test with Tor removed | Critical |
| R5 | Redirects stay inside Tor boundary | Redirects proxied through Tor | Downloads follow redirects via same OkHttp SOCKS proxy; GeckoView navigation via runtime | IMPLEMENTED_NOT_DEVICE_VERIFIED | Confirm GeckoView redirects use runtime proxy | Device redirect test | High |
| R6 | Downloads use Tor | Downloads proxied through Tor | fetchAgentDownload uses torService SOCKS; validation on each redirect; HTTPS->HTTP downgrade blocked | IMPLEMENTED_NOT_DEVICE_VERIFIED | Confirm browser-initiated (non-agent) downloads also route through runtime | Device download test | High |
| R7 | WebSockets use Tor proxy | WebSocket connections proxied | GeckoView runtime proxy config applies to WebSocket (GeckoView-managed) | NEEDS_INVESTIGATION | Verify GeckoView WebSocket proxy behavior | Device WebSocket test | High |
| R8 | Background Guest requests protected | Background requests via Tor | Service worker / background request paths not separately audited for Guest | NEEDS_INVESTIGATION | Audit service workers and background requests | Device background-request test | High |
| R9 | IPv6 does not escape Tor | IPv6 routed via Tor or blocked | No explicit IPv6 handling found in Guest config | NEEDS_INVESTIGATION | Determine IPv6 behavior; block or route via Tor | Device IPv6 leak test | High |
| R10 | UDP/QUIC restricted | QUIC/HTTP3 disabled; UDP blocked | network.http.http3.enable: false; WebRTC disabled (media.peerconnection.enabled: false) | PARTIALLY_IMPLEMENTED | QUIC disabled confirmed; UDP not explicitly addressed | Device UDP/QUIC test | High |
| R11 | WebRTC IP leak prevented | WebRTC disabled or proxied | media.peerconnection.enabled: false in Guest config | IMPLEMENTED_NOT_DEVICE_VERIFIED | None (preference present) | Device WebRTC leak test | Critical |
| R12 | Stream/circuit isolation | Per-site/per-tab circuit isolation | Not implemented; single Guest runtime per session | MISSING | Investigate GeckoView stream isolation support | Device/engine test | Medium |
| R13 | First-party isolation | First-party isolation enabled | privacy.firstparty.isolate: true in Guest config | IMPLEMENTED_NOT_DEVICE_VERIFIED | None (preference present) | Device test | Medium |
| R14 | Cookie/site-storage isolation | Ephemeral, per-session storage | Isolated Gecko profile per Guest session; contextId "nova-guest-ephemeral"; usePrivateMode(true) | IMPLEMENTED_NOT_DEVICE_VERIFIED | Verify profile not shared; cleanup on abnormal termination | Device storage-isolation test | High |
| R15 | Fingerprinting resistance | Canvas/WebGL/font/audio/UA defenses | privacy.resistFingerprinting: true; fingerprinting protection; private browsing | PARTIALLY_IMPLEMENTED | Not equivalent to Tor Browser; GeckoView may not expose all defenses | Device fingerprinting test | High |
| R16 | User-agent consistency | Uniform UA to reduce fingerprinting | Not customized beyond GeckoView default/desktop mode | NEEDS_INVESTIGATION | Determine UA exposure; document limitation | Device UA test | Medium |
| R17 | Referrer protection | Referrer stripped/modified | Referrer policies hardened (per BROWSER_PRIVACY_HARDENING.md) | PARTIALLY_IMPLEMENTED | Confirm actual referrer behavior in Guest | Device referrer test | Medium |
| R18 | TLS/certificate behavior | Strict cert validation; no custom CA acceptance | HTTPS enforcement via GeckoView; no custom certificate acceptance (per docs) | IMPLEMENTED_NOT_DEVICE_VERIFIED | None | Device cert test | High |
| R19 | Speculative connections / DNS prefetch disabled | Disabled | network.dns.disablePrefetch: true; speculative-parallel-limit: 0; prefetch-next: false | IMPLEMENTED_NOT_DEVICE_VERIFIED | None | Device test | Medium |
| R20 | New Identity / session cleanup | New Identity resets circuits/storage | No New Identity UI; ephemeral profile deleted on onDestroy/handleTorLoss | PARTIALLY_IMPLEMENTED | No user-triggered New Identity; cleanup on close present | Device/abnormal-termination test | Medium |
| R21 | Crash recovery / daemon termination | Fail closed on Tor failure | handleTorLoss() on onServiceDisconnected / STATUS_OFF; closes Guest runtime | IMPLEMENTED_NOT_DEVICE_VERIFIED | None | Device test: kill TorService mid-session | Critical |
| R22 | Network changes / captive portals | Revalidate readiness on change | Readiness revalidated after network changes (per design doc); no explicit network-change receiver found | NEEDS_INVESTIGATION | Add connectivity-change revalidation | Device network-switch test | High |
| R23 | Device sleep/wake | Session handling across sleep | Not specifically handled | NEEDS_INVESTIGATION | Verify behavior across sleep/wake | Device sleep/wake test | Medium |
| R24 | Activity destruction/recreation | Profile/session recreated safely | Unique profile per session; cleanupStaleIsolatedArtifacts; onDestroy cleanup | IMPLEMENTED_NOT_DEVICE_VERIFIED | None | Device rotation/recreate test | Medium |
| R25 | Application process death | Ephemeral data not persisted | Guest descriptors not persisted; profile in cacheDir | IMPLEMENTED_NOT_DEVICE_VERIFIED | None | Device process-death test | Medium |
| R26 | Tor recovery | New bootstrap after loss | Recovery = activity restart → startTor() → bootstrap + IsTor verify; torLost prevents resume without restart | IMPLEMENTED_NOT_DEVICE_VERIFIED | None | Device test: restore Tor, restart activity | Critical |
| R27 | Guest session termination | Cleanup on close | onDestroy closes session/runtime, deletes profile, stops Tor | IMPLEMENTED_NOT_DEVICE_VERIFIED | None | Device termination test | High |
| R28 | UI indicators reflect security state | Clear Tor status | status text + Toast on Tor loss; "Guest · Tor" when ready | IMPLEMENTED_NOT_DEVICE_VERIFIED | None | Device UI-state test | Medium |
| R29 | Direct fallback never reported as active | Never claim Tor without verification | IsTor=true gate before runtime creation; torReady false after loss | IMPLEMENTED_NOT_DEVICE_VERIFIED | None | Device test | Critical |
| R30 | Storage cleanup incl. abnormal termination | Ephemeral data wiped | Profile deleted in onDestroy and handleTorLoss; abnormal termination (process death) leaves cacheDir profile until cleanupStaleIsolatedArtifacts on next start | PARTIALLY_IMPLEMENTED | cleanupStaleIsolatedArtifacts runs on next Guest start | Device abnormal-termination test | Medium |
| R31 | No Tor Browser equivalence claims | — | Docs explicitly state not Tor Browser equivalent, no anonymity audit | IMPLEMENTED_AND_VERIFIED | None | Documentation review | Informational |
| R32 | No system-wide VPN / 1VPN confusion | — | Guest is Tor-only; 1VPN is Cefrium Normal browser proxy only | IMPLEMENTED_AND_VERIFIED | None | Code review | Informational |

## Severity-prioritized security gaps

1. Critical — Direct fallback / proxy bypass: R1, R3, R4, R11, R21, R29. Must remain fail-closed and verified on device.
2. High — DNS leak: R2. IPv6: R9. UDP/QUIC: R10. WebSockets: R7. Background requests: R8. Downloads: R6. Storage isolation: R14. Fingerprinting: R15.
3. Medium — Stream isolation: R12. Referrer: R17. UA consistency: R16. New Identity: R20. Network changes: R22. Sleep/wake: R23. Storage cleanup abnormal termination: R30.
4. Informational — R31, R32.

## Evidence notes

- Source evidence: `IsolatedGeckoActivity.kt` (Tor binding, handleTorLoss, isAgentSessionAvailable, navigate guard), `GeckoTorRuntimeConfig.kt` (failover_direct: false, no_proxies_on: "", socks_remote_dns, http3 disabled, peerconnection disabled, firstparty.isolate, resistFingerprinting), `TorProxyAvailability.kt` (IsTor=true gate, SOCKS handshake, verifiesTorExit), `BrowserNetworkRoute.kt` (GUEST → GECKO+TOR always; blocksLoopbackDestination for TOR), `BrowserTabManager.kt` (Guest ephemeral tab limits).
- No Java/Gradle/Android SDK available → no compilation, JVM execution, or APK build in this environment.
- No physical Android device → no device-level, network-leak, DNS/WebRTC/IPv6/UDP/WebSocket/background-request verification possible.
- All classifications marked IMPLEMENTED_NOT_DEVICE_VERIFIED are source-level only and require physical-device acceptance.

## Unsupported security claims (to be removed or qualified)

None currently found that overstate Guest security; docs explicitly disclaim Tor Browser equivalence, complete ad blocking, complete DNS/WebRTC protection, and system-wide VPN. `docs/BROWSER_PRIVACY_HARDENING.md` and `docs/TOR_SECURITY_ARCHITECTURE.md` distinguish source-level from device-level.

## Outstanding physical-device acceptance tests (network leakage)

A controlled endpoint that reports observed source IP and DNS resolver is required. Ordinary page load is NOT proof of Tor routing. Tests to run on device:
1. Kill TorService mid-session → confirm no direct load and UI shows Tor lost.
2. DNS leak test → confirm resolver is via Tor, not local ISP.
3. IPv6 leak test → confirm no IPv6 outside Tor.
4. WebRTC leak test → confirm no local IP exposure.
5. WebSocket test → confirm proxied.
6. Download test → confirm via Tor.
7. Redirect test → confirm stays in Tor boundary.
8. Background request / service worker test → confirm via Tor.
9. Storage isolation test → confirm Guest data not visible to Normal/Private.
10. Process death / abnormal termination → confirm ephemeral data cleaned.
11. Network switch → confirm readiness revalidated.
12. Sleep/wake → confirm session state.
13. Recovery → restart activity, confirm fresh bootstrap + IsTor.

## Related files

- `app/src/main/java/com/nova/browser/IsolatedGeckoActivity.kt` — Guest activity, Tor binding, handleTorLoss
- `app/src/main/java/com/nova/browser/engine/TorProxyAvailability.kt` — SOCKS handshake, IsTor verification
- `app/src/main/java/com/nova/browser/engine/GeckoTorRuntimeConfig.kt` — Guest Gecko proxy preferences
- `app/src/main/java/com/nova/browser/engine/BrowserNetworkRoute.kt` — route selection, loopback blocking
- `app/src/main/java/com/nova/browser/engine/BrowserTabManager.kt` — Guest ephemeral tab limits
- `app/src/main/java/com/nova/browser/engine/GeckoBrowserEngine.kt` — shared Gecko engine (Private/Normal; not Guest isolated runtime)
- `app/src/test/java/com/nova/browser/engine/TorFailClosedTest.kt` — new regression tests
- `app/src/test/java/com/nova/browser/engine/TorProxyAvailabilityTest.kt` — existing
- `app/src/test/java/com/nova/browser/engine/GeckoTorRuntimeConfigTest.kt` — existing
- `app/src/test/java/com/nova/browser/engine/BrowserNetworkRoutingPolicyTest.kt` — existing
