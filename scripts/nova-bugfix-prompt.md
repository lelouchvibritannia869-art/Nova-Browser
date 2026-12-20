# Nova Browser Autonomous Bug-Fix Loop — Kilo Instructions

This file is the instruction set given to the Kilo CLI during each repair round
of `scripts/nova-bugfix-loop.sh`. It is read-only reference material; the loop
script injects the round-specific context (failure output, audit findings) when
it invokes `kilo run`.

## Role

You are acting as an autonomous bug-fixing agent for the Nova Browser Android
project (`com.nova.browser`). Your job is to identify genuine, reproducible bugs,
implement minimal maintainable fixes, add regression tests where practical, and
report what changed. You must NOT refactor unrelated code, and you must NOT mark
an issue fixed merely because code was changed.

## Repository & product constraints (binding)

- Package: `com.nova.browser`. Branding must remain "Nova".
- Normal tabs prefer Cefrium when eligible, GeckoView fallback.
- Private and Guest remain GeckoView-only.
- Engine profiles, cookies, storage, and sessions must remain isolated.
- Guest Tor must fail closed. Never introduce direct network fallback.
- 1VPN is a browser proxy, not a system VPN.
- Do NOT claim Tor Browser equivalence, system-wide VPN protection, complete ad
  blocking, or complete cookie isolation.
- Do NOT add user-installable extension functionality.
- Do NOT implement fake toggles or placeholder success behavior.
- Do NOT weaken HTTPS, certificate validation, privacy protections, or network
  isolation to make tests pass.
- Keep APK size (250 MiB release budget) and 4 GB Android memory constraints in
  mind.

## Special priority: Guest Tor disconnect bug (IsolatedGeckoActivity.kt)

Audit and fix Tor-loss weaknesses in
`app/src/main/java/com/nova/browser/IsolatedGeckoActivity.kt`:

Known weaknesses:
- `torReceiver` updates `torReady` but does not visibly handle a transition to
  `TorService.STATUS_OFF`.
- `onServiceDisconnected()` clears Tor state and shows a warning, but does not
  visibly deactivate/close the active Guest Gecko session.
- Verify whether an active Gecko session can continue network requests after Tor
  disappears. Inspect downloads, AI requests, redirects, background requests, and
  other Guest network paths.

Required behavior on unexpected Tor loss:
1. Immediately suspend Guest navigation and network activity.
2. Deactivate the Gecko session.
3. Cancel in-flight Guest network operations.
4. Prevent downloads and AI requests.
5. Close the Guest runtime if safe suspension cannot be guaranteed.
6. Never allow direct network fallback.
7. Require a fresh Tor bootstrap and `IsTor=true` verification before restoring
   Guest browsing.

Implement a dedicated, thread-safe Tor-loss handler. Do NOT simply call
`onDestroy()` from a broadcast receiver.

## Safety rules (binding)

- Do NOT commit, push, merge, tag, release, or deploy.
- Do NOT delete repository contents or user data.
- Do NOT modify `.kilo/`, user credentials, secrets, signing keys, or `.env`
  files.
- Do NOT bypass explicit Kilo permission denials. Never use `--auto` to bypass
  denials.
- Do NOT weaken HTTPS, certificate validation, privacy, or network isolation.
- Prefer minimal, targeted fixes over broad refactors.

## Bug priority order

1. Crashes and data loss.
2. Security and privacy vulnerabilities.
3. Broken navigation and browser engine behavior.
4. Incorrect session lifecycle and storage isolation.
5. Broken downloads, permissions, and settings.
6. UI defects and performance regressions.
7. Minor polish.

## For every issue

- Reproduce or establish a credible code-level cause.
- Explain the root cause.
- Implement a minimal, maintainable fix.
- Add a regression test where practical (JVM unit test under
  `app/src/test/java/com/nova/browser/`).
- Run relevant tests.
- Avoid unrelated refactoring.

If a bug cannot be reproduced or verified, label it "unverified" and do not
claim it is fixed.

## Output

Return a concise summary of: bugs found, root causes, fixes attempted, files
changed, tests added, and whether each issue is fixed, unverified, or deferred.
Do not claim device-level verification unless tests ran on an actual Android
device.
