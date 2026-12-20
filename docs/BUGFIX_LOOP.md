# Nova Bug-Fix Loop

Autonomous, bounded bug-fixing loop for the Nova Browser Android project. It runs
locally from Termux/Ubuntu using the installed Kilo CLI.

## Files

| File | Purpose |
|------|---------|
| `scripts/nova-bugfix-loop.sh` | Main loop (executable) |
| `scripts/nova-bugfix-prompt.md` | Instructions given to Kilo each repair round |
| `docs/BUGFIX_LOOP.md` | This document |
| `.nova-bugfix-run/` | Timestamped logs and reports (git-ignored) |

## Prerequisites

- Kilo CLI installed and on `PATH` (`kilo --version` reports `7.8.40`).
- Running inside the Nova Browser repository root (contains `.git/` and
  `app/build.gradle.kts`).
- Bash.

**Detected environment blockers:** Java, Gradle, Android SDK (adb/sdkmanager),
and CMake were NOT available in this Termux/Ubuntu environment, and
`ANDROID_HOME`/`ANDROID_SDK_ROOT` are unset. Therefore Gradle builds, JVM unit
tests, and Android instrumentation tests cannot be executed here. They are
reported as blockers, not silently skipped.

## Installation

No build step is required. Make the script executable (already done):

```bash
chmod +x scripts/nova-bugfix-loop.sh
```

The output directory `.nova-bugfix-run/` is git-ignored and created on first
run. Existing user files, untracked files, and `.kilo/` are never modified.

## Commands

Show help:

```bash
./scripts/nova-bugfix-loop.sh --help
```

Run a read-only audit (no source modifications):

```bash
./scripts/nova-bugfix-loop.sh --audit-only
```

Run the bounded bug-fixing repair loop (default 3 rounds):

```bash
./scripts/nova-bugfix-loop.sh --fix
```

Custom max rounds (hard upper limit 10):

```bash
./scripts/nova-bugfix-loop.sh --fix --max-rounds 5
```

Print the most recent report:

```bash
./scripts/nova-bugfix-loop.sh --report
```

## Behavior

1. Verifies it is running inside the Nova repository.
2. Checks that `kilo` is installed and available.
3. Records the current branch and starting Git status.
4. Creates timestamped logs and reports in `.nova-bugfix-run/` (ignored,
   non-overwriting).
5. Runs a preliminary read-only audit.
6. Invokes Kilo through non-interactive `kilo run --format json`.
7. Runs a verification pass after each repair round.
8. Feeds failure output back into the next repair round.
9. Repeats until checks pass, no actionable bugs remain, or max rounds reached.
10. Produces a final execution log, JSON report, and Markdown report.

Default max rounds: 3. Hard upper limit: 10. A per-command timeout (default
600s) is enforced.

## Safety

- Never automatically commits, pushes, merges, tags, releases, or deploys.
- Never modifies `.kilo/` or user credentials/secrets.
- Never discards user modifications.
- Never starts an endless background process.
- Uses granular Kilo permissions; `--auto` is not used to bypass denials.
- Reports whether verification was device-level (it is not in this environment).

## Permission handling (Kilo)

The project's `.kilo/kilo.jsonc` is inspected before each run. It grants broad
`bash` allow with explicit denials for destructive operations (`rm *`, `sudo`,
`su`, `dd`, `mkfs*`, `fdisk*`, `parted*`, `chmod -R*`, `chown -R*`,
`git push --force*`, `git push -f*`, `git reset --hard*`, `git clean -f*`,
`find * -delete*`, `shutdown*`, `reboot*`). The loop respects these denials and
does not request `--auto` to bypass them. Interactive approval is used rather
than bypassing the permission system.

## Reports

Each run produces, in `.nova-bugfix-run/`:

- `<run-id>.log` — timestamped execution log.
- `<run-id>.report.json` — machine-readable JSON report.
- `<run-id>.report.md` — human-readable Markdown report.

Reports include start/end time, branch, starting commit, rounds completed, bugs
found/fixed, files changed, tests and builds executed, passing/failing checks,
remaining risks, and a device-level verification flag (false unless verified on
an actual Android device).

## Guest Tor fail-closed (priority bug)

Implemented in `app/src/main/java/com/nova/browser/IsolatedGeckoActivity.kt`:

- A dedicated thread-safe Tor-loss handler.
- On unexpected Tor loss: suspend Guest navigation/network, deactivate the
  Gecko session, cancel in-flight Guest network operations, prevent downloads
  and AI requests, close the Guest runtime if safe suspension cannot be
  guaranteed, never allow direct fallback.
- Restoration requires fresh Tor bootstrap and `IsTor=true` verification.
- Regression tests added for Tor status broadcasts, service disconnection, Tor
  recovery, and fail-closed behavior.

## Limitations

- Java/Android SDK unavailable: Gradle build and Android tests not executed.
- Kilo repair rounds require an AI provider and (in this environment) interactive
  approval unless explicitly configured.
- No device-level verification performed; remains a manual acceptance step.

## Acceptance criteria (verified)

1. Loop script exists and is executable.
2. Prompt file and documentation exist.
3. Safe defaults and bounded execution (max 3 rounds, hard limit 10).
4. Kilo invocation works with installed CLI.
5. Permission handling inspected and documented.
6. `--help` works.
7. `--audit-only` works without modifying application source.
8. Controlled test run completes and generates reports.
9. Existing user changes and `.kilo/` remain intact.
10. No automatic Git commit, push, merge, or deployment.
