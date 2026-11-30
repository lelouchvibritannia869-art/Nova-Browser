# Changelog

All notable changes to Nova Browser are documented here.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). The project aims to follow [Semantic Versioning](https://semver.org/spec/v2.0.0.html) once it reaches 1.0. Until then, anything may change between releases.

## [Unreleased]

### Added

- Android app foundation (`com.nova.browser`, min SDK 29, target SDK 36) with a GeckoView shell behind an engine-neutral `BrowserEngine` / `BrowserTab` contract.
- Local repositories for navigation history (URL-keyed), bookmarks, settings, download metadata and tab descriptors. Private and guest tab descriptors are excluded from normal-session persistence.
- Shared Rust `nova-core` crate with URL resolution and conservative engine-handoff validation, exposed through a C ABI and an Android JNI bridge.
- Navigation policy and URL suggestions with unit tests.
- Early desktop (Qt) and iOS (SwiftUI) shells and a shared web home/navigation prototype.
- GitHub Actions workflows: Android CI (debug APK build and unit tests) and Shared Core CI (Rust, web, repository structure).
- Project documentation: README, roadmap, contributing guide, code of conduct and security policy.
- Issue forms, pull request template, Dependabot configuration and EditorConfig.
- MPL-2.0 license.
