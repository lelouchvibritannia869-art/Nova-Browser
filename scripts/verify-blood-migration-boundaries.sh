#!/usr/bin/env bash
set -euo pipefail

ROOT="$(git rev-parse --show-toplevel)"
cd "$ROOT"

main_src="app/src/main"
# Production JNI use is permitted only inside these policy adapters. Each
# adapter must route through BloodPolicyRuntime.intOrNull so missing, invalid,
# or failed Blood calls preserve the existing Kotlin implementation.
allowed_callers=(
  "app/src/main/java/com/nova/browser/IsolatedGeckoFindInPageUi.kt"
  "app/src/main/java/com/nova/browser/ai/BrowserAgentPermissionPolicy.kt"
  "app/src/main/java/com/nova/browser/ai/BrowserAgentTaskStartPolicy.kt"
  "app/src/main/java/com/nova/browser/data/OfflineSnapshotPolicy.kt"
  "app/src/main/java/com/nova/browser/engine/BrowserEngineEvictionPolicy.kt"
  "app/src/main/java/com/nova/browser/engine/CefriumLoadStartGenerationPolicy.kt"
  "app/src/main/java/com/nova/browser/engine/DataSaverPolicy.kt"
  "app/src/main/java/com/nova/browser/engine/EngineSelectionPolicy.kt"
  "app/src/main/java/com/nova/browser/engine/GuestTorRequestGate.kt"
  "app/src/main/java/com/nova/browser/engine/MemoryBudgetPolicy.kt"
  "app/src/main/java/com/nova/browser/engine/PictureInPicturePolicy.kt"
  "app/src/main/java/com/nova/browser/engine/SafeEngineHandoffPolicy.kt"
  "app/src/main/java/com/nova/browser/engine/SplitViewPolicy.kt"
)

if [[ -d "$main_src" ]]; then
  while IFS= read -r file; do
    [[ -z "$file" ]] && continue
    approved=false
    for allowed in "${allowed_callers[@]}"; do
      if [[ "$file" == "$allowed" ]]; then approved=true; break; fi
    done
    if [[ "$approved" != true ]]; then
      echo "ERROR: unapproved production Blood JNI caller: $file" >&2
      exit 1
    fi
    if ! grep -q 'BloodPolicyRuntime.intOrNull' "$file"; then
      echo "ERROR: approved Blood JNI caller lacks Kotlin fallback dispatch: $file" >&2
      exit 1
    fi
  done < <(grep -R -l -E --include='*.kt' --include='*.java' 'BloodPolicyNative\.' "$main_src" || true)
fi

# Blood must remain a runtime-optional dependency, never a link-time
# dependency of nova_jni. A missing ARM64 library must not break other ABIs.
if grep -n -E 'target_link_libraries\(nova_jni[^)]*nova_blood_policy|NOVA_HAS_BLOOD_POLICY' app/src/main/cpp/CMakeLists.txt; then
  echo "ERROR: Blood must not be a link-time dependency of nova_jni." >&2
  exit 1
fi
if ! grep -Fq 'dladdr(' app/src/main/cpp/nova_jni.cpp || \
   ! grep -Fq 'path.replace(separator + 1' app/src/main/cpp/nova_jni.cpp || \
   ! grep -Fq 'dlopen(path.c_str()' app/src/main/cpp/nova_jni.cpp || \
   ! grep -Fq 'libnova_policy.so' app/src/main/cpp/nova_jni.cpp; then
  echo "ERROR: Blood runtime loader must resolve the packaged sibling library by absolute path." >&2
  exit 1
fi
if ! grep -Fq -- '-keep class com.nova.browser.engine.BloodPolicyNative { *; }' app/proguard-rules.pro; then
  echo "ERROR: R8 must preserve BloodPolicyNative JNI class and method names." >&2
  exit 1
fi

for abi in armeabi-v7a x86_64 x86; do
  candidate="app/src/main/jniLibs/$abi/libnova_policy.so"
  if [[ -e "$candidate" ]]; then
    echo "ERROR: Blood policy library is packaged for unsupported/unvalidated ABI: $abi" >&2
    exit 1
  fi
done

echo "Blood migration boundaries verified: approved fallback-wrapped policy callers only; runtime-optional Blood; no unvalidated ABI packaging."
