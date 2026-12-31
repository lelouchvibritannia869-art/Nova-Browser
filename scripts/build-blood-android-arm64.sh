#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TEMP_DIR="${RUNNER_TEMP:-${TMPDIR:-/tmp}}"
OUTPUT="$ROOT/app/src/main/jniLibs/arm64-v8a/libnova_policy.so"

command -v blood >/dev/null 2>&1 || { echo "Blood 0.0.27 compiler is not on PATH." >&2; exit 1; }
: "${ANDROID_NDK_HOME:?ANDROID_NDK_HOME must point to the pinned Android NDK}"

cd "$ROOT/blood"
blood check
blood test
blood build nova-policy --release --target android-arm64 --emit cdylib --emit-header "$TEMP_DIR/nova_policy.h" -o "$TEMP_DIR/libnova_policy.so"

mkdir -p "$(dirname "$OUTPUT")"
install -m 0644 "$TEMP_DIR/libnova_policy.so" "$OUTPUT"
test -s "$OUTPUT"
test -s "$TEMP_DIR/nova_policy.h"
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf" -h "$OUTPUT" | grep -q "AArch64"

nm="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm"
"$nm" -D --defined-only "$OUTPUT" > "$TEMP_DIR/blood-exports.txt"
for symbol in \
  nova_guest_tor_may_navigate \
  nova_guest_tor_request_may_proceed \
  nova_memory_budget_max_live_engines \
  nova_engine_can_evict \
  nova_pip_can_enter \
  nova_handoff_next_is_safe \
  nova_split_view_can_enter \
  nova_offline_snapshot_is_successful_resource_status \
  nova_offline_snapshot_should_return_response_body \
  nova_engine_selection_preferred_engine \
  nova_ai_agent_permission_decision \
  nova_ai_agent_can_start_task \
  nova_data_saver_should_block \
  nova_find_in_page_should_start_new_search \
  nova_cefrium_load_start_action; do
  grep -q "$symbol" "$TEMP_DIR/blood-exports.txt"
done

echo "Blood ARM64 library built, staged and all required exports verified."
