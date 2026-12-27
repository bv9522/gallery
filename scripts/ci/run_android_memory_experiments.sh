#!/usr/bin/env bash
# Run the complete Android instrumentation suite exactly once.
# Registry memory diagnostics remain part of the full suite; no isolated duplicate runs.
set -euo pipefail

workspace="${GITHUB_WORKSPACE:?GITHUB_WORKSPACE is required}"
diagnostics="$workspace/ci-diagnostics"
gradle_dir="$workspace/Android/src"
retry="$workspace/scripts/ci/gradle_retry.sh"
summary="$diagnostics/memory-experiments-summary.txt"
mkdir -p "$diagnostics"

{
  echo "Android instrumentation validation"
  echo "The complete instrumentation suite runs once."
  echo "Registry memory diagnostics are exercised within the complete suite."
} > "$summary"

cd "$gradle_dir"
bash "$retry" "$diagnostics/instrumentation-tests.log" ./gradlew :app:connectedShizukuDebugAndroidTest --build-cache --stacktrace
echo "RESULT: PASS — complete Android instrumentation suite" | tee -a "$summary"
