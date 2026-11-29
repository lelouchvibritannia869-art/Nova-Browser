# Security Policy

## Supported versions

Nova is pre-alpha. Only the latest commit on `main` receives security fixes.

## Reporting a vulnerability

**Please do not open a public issue for security problems.**

Report privately through GitHub:

1. Go to the repository's **Security** tab.
2. Choose **Report a vulnerability**, or use [this direct link](https://github.com/lelouchvibritannia869-art/Nova-Browser/security/advisories/new).
3. Describe the issue and include:
   - affected platform, version or commit
   - steps to reproduce, ideally a minimal proof of concept
   - expected and actual impact
   - any suggested fix

Please give us reasonable time to investigate and fix the issue before any public disclosure.

## What to expect

This is a small project, so these are goals and not guarantees:

- acknowledgement within about 7 days
- a status update once the issue is triaged
- credit in the fix notes if you want it

## Scope

In scope:

- navigation policy and engine-handoff validation (`crates/nova-core`, `NavigationPolicy`)
- persistence boundaries, including leakage of private or guest tab state into normal-session storage
- the Android app, its JNI bridge and its manifest configuration
- build and CI configuration that could affect release integrity

Out of scope:

- vulnerabilities in upstream engines or libraries (GeckoView, Qt WebEngine, WebKit, Rust and Android toolchains). Report those to their maintainers. We will pick up fixed versions.
- issues that require a rooted or already-compromised device
- missing features that are documented as planned in the [roadmap](docs/ROADMAP.md)

## Safe harbor

Good-faith research that respects user privacy, avoids data destruction and stays within this policy is welcome. We will not pursue action against researchers who follow it.
