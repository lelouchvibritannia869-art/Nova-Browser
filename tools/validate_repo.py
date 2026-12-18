#!/usr/bin/env python3
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
required = [
    "Cargo.toml",
    "crates/nova-core/src/lib.rs",
    "web/index.html",
    "app/src/main/AndroidManifest.xml",
    "app/src/androidTest/java/com/nova/browser/MainActivitySmokeTest.kt",
    "app/src/main/java/com/nova/browser/AutofillPageContext.kt",
    "app/src/test/java/com/nova/browser/AutofillPageContextPolicyTest.kt",
    "app/src/androidTest/java/com/nova/browser/AutofillPageContextInstrumentedTest.kt",
    "app/src/androidTest/java/com/nova/browser/data/BookmarkRepositoryInstrumentedTest.kt",
    "app/src/androidTest/java/com/nova/browser/data/ReadingListRepositoryInstrumentedTest.kt",
    "app/src/androidTest/java/com/nova/browser/data/DownloadRepositoryInstrumentedTest.kt",
    "app/src/androidTest/java/com/nova/browser/data/PasswordVaultRepositoryInstrumentedTest.kt",
    "app/src/androidTest/java/com/nova/browser/data/BrowserSyncDeletionJournalInstrumentedTest.kt",
    "supabase/migrations/20261218000000_nova_sync_state.sql",
    "platforms/ios/NovaApp.swift",
    "platforms/ios/AddressResolver.swift",
    "platforms/ios/project.yml",
    "platforms/ios/Tests/AddressResolverTests.swift",
    "platforms/desktop/CMakeLists.txt",
    "platforms/desktop/main.cpp",
    ".github/workflows/android-ci.yml",
    ".github/workflows/platform-ci.yml",
    ".github/workflows/android-release.yml",
    "docs/ARCHITECTURE.md",
    "docs/PHASE_6_12_ACCEPTANCE.md",
    "docs/BATCH_D_FINAL_VERIFICATION.md",
    ".github/workflows/batch-d-release-readiness.yml",
]
missing = [name for name in required if not (ROOT / name).is_file()]
if missing:
    raise SystemExit("Missing required project files: " + ", ".join(missing))
migration = (ROOT / "supabase/migrations/20261218000000_nova_sync_state.sql").read_text(encoding="utf-8").lower()
required_sql = [
    "enable row level security",
    "auth.uid()",
    "security invoker",
    "nova_upload_sync_bundle",
    "nova-encrypted-sync-bundle-v1",
    "for update",
    "nova_touch_updated_at",
    "greatest",
    "users read their own nova sync state",
    "nova_upload_sync_bundle",
    "p_expected_updated_at",
    "cloud_sync_conflict",
    "revoke all on table",
    "grant select, insert, update, delete on table",
    "grant execute on function",
]
missing_sql = [fragment for fragment in required_sql if fragment not in migration]
if missing_sql:
    raise SystemExit("Supabase sync migration is missing required safeguards: " + ", ".join(missing_sql))
print(f"Nova repository structure OK ({len(required)} required files and Supabase safeguards checked)")
