# Nova Browser — verified phase status

Last audited: 2026-11-30. Source of truth for this rebuild: `rebuild/android-foundation`.

This document separates code present in the repository from CI verification and physical-device verification. A passing APK build does not prove runtime behavior.

| Phase | Current state | Remaining acceptance work |
|---|---|---|
| 1 — Build stability and architecture | Android/Kotlin shell, Rust core, JNI/CMake and three ABI build pipeline are present. Android unit tests, Rust/web tests and APK assembly passed on commit `2e60ead`. | Re-run all required checks on the newest commit; install and launch on Android 10+ and the 4 GB target device. |
| 2 — Core browsing | GeckoView browsing shell, start page, search providers, navigation, local suggestions, file prompts, downloads, share and failure feedback are present. | Physical-device navigation, download, upload, process-recovery and accessibility regression tests. Complete offline snapshots, accurate Data Saver and full cross-engine handoff are not part of this phase's verified build. |
| 3 — Tabs and sessions | Normal/Private/Guest descriptors, tab switching, groups/workspaces, persistence exclusions and low-memory session budget are implemented. | Verify storage isolation, cleanup retry, session restoration and memory behavior on-device. |
| 4 — Bookmarks, history and downloads | Local bookmark/history/download repositories and their UI are present. | Verify migration, large histories, interrupted downloads and Android storage behavior on-device. |
| 5 — Password vault and security | Keystore AES-GCM vault, device-credential unlock, manual save, password generation and HTTPS origin normalization are present. Autofill now supplies datasets and an Android SaveInfo callback that writes only while the vault is unlocked. | Latest autofill-save change still needs Android CI and real Android Autofill-framework testing. Validate behavior across real login forms and accessibility services. |
| 6 — Account and cloud sync | Supabase project has `nova_sync_state` and `nova_encrypted_vault` tables with user-scoped RLS policies and an optimistic-concurrency RPC. | Android email OTP UI/session handling, refresh/revocation, user-controlled cross-device encryption key/recovery, conflict UX, and full bookmark/history/settings/vault serialization are not implemented in the app. Do not upload plaintext browser data or a device-only Keystore key. |
| 7 — Nova Shield and privacy controls | GeckoView's native tracking-protection switch is now initialized from Nova's saved `trackingProtection` preference. | Verify actual block events on-device. A complete ad-block list, per-site controls, JavaScript toggle, cookie/site-data UI and protected DNS are not implemented. This is not a VPN or DNS privacy claim. |
| 8 — Multiple Android engines | Engine-neutral interface exists; GeckoView is the only integrated engine. | Cefrium must be selected, integrated, licensed/dependency-reviewed and runtime-tested. Implement safe GET-only handoff only after both engines exist. No second-engine support is claimed. |
| 9 — Offline pages and Data Saver | Snapshot metadata model exists. | Resource capture, integrity-checked offline open, cache/resource policy and measured transferred-byte accounting are not implemented. |
| 10 — Video and media | No complete cross-engine PiP implementation is present. | Real media playback/PiP lifecycle, background audio policy, process recovery and device tests remain. |

## Non-negotiable project constraints

- Continue this rebuild; do not start another repository or overwrite its history.
- Keep Nova branding and do not reintroduce browser extensions.
- Do not claim Cefrium, VPN, Tor, protected DNS, comprehensive ad blocking, offline resource snapshots or PiP until implemented and tested.
- Keep `main` protected. Merge the foundation PR only after required status checks pass and its remaining review/runtime caveats are addressed.
- Cross-device sync must use a user-recoverable encryption design. Android Keystore keys are device-bound and cannot by themselves decrypt data on a second phone.


## Repository protection

- Active repository rulesets block deletion and non-fast-forward updates on all branches and block tag deletion.
- Pull requests are required for branches other than the active `rebuild/android-foundation` maintenance branch; that branch remains protected against deletion/force-push and is exempted only so authorized maintenance commits can be pushed.
- `main` retains its required CI checks and conversation-resolution protection.
