#!/usr/bin/env python3
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
required = [
    "Cargo.toml",
    "crates/nova-core/src/lib.rs",
    "web/index.html",
    "app/src/main/AndroidManifest.xml",
    "app/src/androidTest/java/com/nova/browser/MainActivitySmokeTest.kt",
    "platforms/ios/NovaApp.swift",
    "platforms/ios/AddressResolver.swift",
    "platforms/ios/project.yml",
    "platforms/ios/Tests/AddressResolverTests.swift",
    "platforms/desktop/CMakeLists.txt",
    "platforms/desktop/main.cpp",
    ".github/workflows/android-ci.yml",
    ".github/workflows/platform-ci.yml",
    ".github/workflows/android-release.yml",
    "tests/browserstack/test_launch.py",
    "docs/ARCHITECTURE.md",
    "docs/PHASE_6_12_ACCEPTANCE.md",
    "docs/BATCH_D_FINAL_VERIFICATION.md",
    ".github/workflows/batch-d-release-readiness.yml",
]
missing = [name for name in required if not (ROOT / name).is_file()]
if missing:
    raise SystemExit("Missing required project files: " + ", ".join(missing))
print(f"Nova repository structure OK ({len(required)} required files checked)")
