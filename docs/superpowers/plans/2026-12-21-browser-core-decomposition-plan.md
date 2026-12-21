# Browser Core Decomposition Implementation Plan

> For agentic workers: use the executing-plans workflow to implement this plan task-by-task. Steps use checkbox syntax for tracking.

**Goal:** Split the settings UI, isolated Gecko download transport, and Cefrium offline-capture policies into focused source files without changing browser behavior.

**Architecture:** Keep the existing Android app module. Use Activity extension functions for the settings screens, a route-aware isolated-download client for transport, and pure Cefrium policy/state classes.

**Tech Stack:** Kotlin, Android Activity, GeckoView, Cefrium, OkHttp, JUnit 4, existing Gradle CI.

**Spec:** docs/superpowers/specs/2026-12-21-browser-core-decomposition-design.md

## Global Constraints
- Do not commit to main; extend the existing PR #149 branch only.
- Preserve engine isolation: Normal prefers Cefrium; Private and Guest use isolated Gecko profiles.
- Guest traffic and downloads remain Tor-only and fail closed.
- Preserve the existing 250 MB isolated download cap, redirect limit, URL validation, and cancellation behavior.
- Add no dependencies and do not redesign UI.

## Review Focus
- Guest Tor becomes unavailable between readiness check and request: reject without direct fallback.
- A download is cancelled while streaming or following a redirect: cancel the call and discard temporary output.
- A download redirect attempts HTTPS-to-HTTP downgrade: reject.
- MainActivity settings actions are invoked from existing menu and settings entry points: extension imports must resolve.
- Offline capture resource URLs include query strings/fragments or unsupported extensions: retain correct MIME fallback and URL handling.

---

### Task 1: MainActivity settings UI extraction

**Files:**
- Modify: app/src/main/java/com/nova/browser/MainActivity.kt
- Create: app/src/main/java/com/nova/browser/ui/settings/MainActivitySettingsUi.kt

**Interfaces:**
- Produces ten internal MainActivity extension functions: firewall, site privacy, settings hub, compact tab selector, appearance, default-browser settings, about, protection settings, live-session privacy restart, and search-provider selection.
- Activity-owned state remains in MainActivity; extension access is limited to explicitly internal members.

- [ ] Move the existing settings-related method block without changing method bodies.
- [ ] Import the extension functions from MainActivity and expose only the required host members.
- [ ] Check that all moved methods are absent from MainActivity and all call sites still resolve.

### Task 2: Isolated Gecko agent download extraction

**Files:**
- Modify: app/src/main/java/com/nova/browser/IsolatedGeckoActivity.kt
- Create: app/src/main/java/com/nova/browser/ai/IsolatedAgentDownloadClient.kt

**Interfaces:**
- IsolatedAgentDownloadClient.validateUrl(value: String): String?
- IsolatedAgentDownloadClient.fetch(waiter: PendingAgentDownload): AgentDownloadPayload
- Activity supplies live Guest/Tor/profile state through constructor lambdas.

- [ ] Move PendingAgentDownload and AgentDownloadPayload to the client file.
- [ ] Move the HTTP transport and validation implementation without changing proxy, DNS, redirect, size, or cancellation rules.
- [ ] Keep Gecko session checks, active download ownership, export UI, and result completion in the Activity.
- [ ] Check there is no direct fallback for Guest and no duplicate transport implementation remains.

### Task 3: Cefrium engine policy and capture-state extraction

**Files:**
- Modify: app/src/main/java/com/nova/browser/engine/CefriumBrowserEngine.kt
- Create: app/src/main/java/com/nova/browser/engine/CefriumOfflineCaptureState.kt
- Create: app/src/main/java/com/nova/browser/engine/CefriumBrowserEnginePolicies.kt
- Create: app/src/test/java/com/nova/browser/engine/CefriumBrowserEnginePoliciesTest.kt

**Interfaces:**
- CefriumBrowserEnginePolicies.mimeTypeForUrl(url: String, isMainFrame: Boolean): String
- CefriumBrowserEnginePolicies.isHttpUrl(value: String): Boolean
- CefriumBrowserEnginePolicies.toDnsTemplate(endpoint: String): String
- CefriumOfflineCaptureState retains the existing capture fields.

- [ ] Add tests for main-frame MIME, common and unknown resource types, HTTP URL acceptance/rejection, and DoH template construction.
- [ ] Move the pure helpers and capture state out of CefriumBrowserEngine.
- [ ] Verify all call sites use the extracted policies and state type.

### Final verification

- [ ] Run the new policy tests and full app unit-test suite.
- [ ] Run ktlint, Detekt, debug and optimized release builds, APK-size gate, and existing API 34 instrumentation CI.
- [ ] Review diff and confirm all three extraction boundaries preserve behavior.
- [ ] Commit changes on the existing PR #149 branch and update its description with verified results.
