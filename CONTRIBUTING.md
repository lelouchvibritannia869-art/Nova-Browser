# Contributing to Nova Browser

Thanks for your interest in Nova. This guide keeps contributions fast to review and safe to merge.

By participating you agree to follow the [Code of Conduct](CODE_OF_CONDUCT.md). Report vulnerabilities privately, as described in [SECURITY.md](SECURITY.md).

## Ground rules

1. **Claims must match code.** Do not describe privacy, security or feature behavior that the code does not implement. If it is not built and tested, label it planned.
2. **Keep the core small.** `crates/nova-core` has no UI or platform APIs. Platform code belongs in the platform shell.
3. **Stay engine-neutral.** App logic talks to `BrowserEngine`, not to GeckoView, Qt WebEngine or WKWebView directly.
4. **Tests ship with code.** Bug fixes need a regression test. New behavior needs unit tests.
5. **Branding is Nova.** Use the Nova name only in code, docs and assets.
6. **Respect package boundaries.** UI presents state, feature coordinators orchestrate use cases, repositories own persistence, and engine adapters own engine-specific behavior.

## Architecture and source organization

Read [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for runtime boundaries and [docs/MAINTAINABILITY.md](docs/MAINTAINABILITY.md) for the package map and incremental refactoring sequence.

Do not move large groups of files or split classes mechanically. Extract one responsibility at a time, keep package names aligned with source folders, and preserve behavior with tests. The hotspot report is available with:

```bash
python tools/report_code_hotspots.py
```

## Development setup

See the [Quick start](README.md#quick-start-android) for toolchain requirements and build commands.

Before opening a pull request, run what applies to your change:

```bash
cargo test --workspace
npm --prefix web test
gradle :app:testDebugUnitTest
gradle :app:assembleDebug
python tools/validate_repo.py
```

## Workflow

1. Open or comment on an issue for anything non-trivial before you start.
2. Fork the repo and create a branch from `main`: `feature/<short-name>`, `fix/<short-name>` or `docs/<short-name>`.
3. Make focused commits. Keep unrelated changes in separate pull requests.
4. Open a pull request using the template. Mark it as draft until CI passes.
5. Address review feedback by pushing new commits. Maintainers squash on merge.

For refactors, prefer one coherent PR at a time. Separate mechanical moves from behavior changes where practical, explain the new responsibility boundary, and do not merge until the affected tests and required checks pass.

## Commit messages

Use [Conventional Commits](https://www.conventionalcommits.org/):

```text
feat(engine): add engine-neutral tab contract
fix(history): keep URL key stable across redirects
docs: clarify engine handoff rules
```

Common types: `feat`, `fix`, `docs`, `test`, `refactor`, `build`, `ci`, `chore`.

## Code style

| Language | Style |
| --- | --- |
| Kotlin | Official Kotlin style, 4-space indent |
| Rust | `cargo fmt` and `cargo clippy` clean |
| C++ | C++20, match the surrounding style |
| Swift | Swift API Design Guidelines |
| JavaScript | Plain ES modules, no new runtime dependencies without discussion |
| Python | Tooling only, never shipped in the app |

An [`.editorconfig`](.editorconfig) covers indentation, line endings and trailing whitespace.

## Pull request checklist

- [ ] The change is focused and described clearly
- [ ] Tests added or updated, and they pass locally
- [ ] Docs updated, and they describe only implemented behavior
- [ ] `CHANGELOG.md` updated under **Unreleased** for user-visible changes
- [ ] No secrets, keystores or personal data committed

## Dependencies

Add dependencies sparingly. Explain why in the pull request and note the license. Engine version bumps (for example GeckoView) need runtime testing, not just a green build.

## License

By contributing you agree that your contributions are licensed under the Mozilla Public License 2.0 (`LICENSE`).
