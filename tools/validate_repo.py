#!/usr/bin/env python3
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
required = [
    "Cargo.toml", "crates/nova-core/src/lib.rs", "web/index.html",
    "app/src/main/AndroidManifest.xml", "platforms/ios/NovaApp.swift",
    "platforms/desktop/main.cpp", "docs/ARCHITECTURE.md",
]
missing = [name for name in required if not (ROOT / name).is_file()]
if missing:
    raise SystemExit("Missing required project files: " + ", ".join(missing))
print(f"Nova repository structure OK ({len(required)} required files checked)")
