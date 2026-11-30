# Cefrium integration

Nova selects Cefrium for Normal tabs and GeckoView for Private and Guest tabs.

## Build requirements

Cefrium 0.22.0 requires JDK 25, Gradle 9.7.1, Android Gradle Plugin 9.4 and compileSdk 37. CI uses the same toolchain. The com.cefrium Gradle plugin generates engine resources; the SDK manifest contributes multiprocess services.

## Runtime behavior

- Normal tabs use Cefrium's default persistent profile.
- Private and Guest tabs stay on GeckoView isolated contexts.
- The Cefrium surface attaches to Nova's existing browser content container.
- Nova forwards Activity lifecycle, Activity results and runtime permission results.
- Navigation URLs and titles feed the common tab/history repositories.
- Cefrium is public beta/pre-1.0. Validate startup, media, downloads, permissions, file chooser, renderer recovery and memory on physical devices.

## Size and licensing

The full SDK is used for H.264/AAC codec support. The vendor reports roughly 91 MB per native architecture; ABI splits/App Bundles should deliver only the device ABI. Cefrium is LGPL-3.0-or-later; preserve upstream notices and source-offer obligations when distributing builds.
