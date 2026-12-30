#!/usr/bin/env bash
set -euo pipefail

ROOT="$(git rev-parse --show-toplevel)"
cd "$ROOT"

main_src="app/src/main"
if [[ -d "$main_src" ]] && grep -R -n -E --include='*.kt' --include='*.java' 'BloodPolicyNative\.' "$main_src"; then
  echo "ERROR: experimental Blood JNI adapter is referenced by production Android code." >&2
  exit 1
fi

for abi in armeabi-v7a x86_64 x86; do
  candidate="app/src/main/jniLibs/$abi/libnova_policy.so"
  if [[ -e "$candidate" ]]; then
    echo "ERROR: Blood policy library is packaged for unsupported/unvalidated ABI: $abi" >&2
    exit 1
  fi
done

echo "Blood migration boundaries verified: no production JNI caller and no unvalidated ABI packaging."
