#!/usr/bin/env bash
# Run four Android memory experiments without requiring a local machine or emulator.
set -uo pipefail

workspace="${GITHUB_WORKSPACE:?GITHUB_WORKSPACE is required}"
diagnostics="$workspace/ci-diagnostics"
gradle_dir="$workspace/Android/src"
retry="$workspace/scripts/ci/gradle_retry.sh"
summary="$diagnostics/memory-experiments-summary.txt"
mkdir -p "$diagnostics"
overall_status=0

run_instrumentation() {
  local label="$1"
  local log_name="$2"
  local test_filter="${3:-}"
  local meminfo_name="${log_name%.log}-meminfo.txt"
  local -a command=(./gradlew :app:connectedShizukuDebugAndroidTest --stacktrace --info)

  if [[ -n "$test_filter" ]]; then
    command+=("-Pandroid.testInstrumentationRunnerArguments.class=$test_filter")
  fi

  {
    echo
    echo "============================================================"
    echo "$label"
    echo "Filter: ${test_filter:-FULL SUITE}"
    echo "Log: $log_name"
    echo "============================================================"
  } | tee -a "$summary"

  if (cd "$gradle_dir" && bash "$retry" "$diagnostics/$log_name" "${command[@]}"); then
    echo "RESULT: PASS — $label" | tee -a "$summary"
  else
    local result="$?"
    overall_status=1
    echo "RESULT: FAIL (exit $result) — $label" | tee -a "$summary"
  fi

  # Preserve the target app's process memory immediately after each isolated run.
  adb shell dumpsys meminfo com.google.aiedge.gallery.shizuku \
    > "$diagnostics/$meminfo_name" 2>&1 || true
}

: > "$summary"
run_instrumentation   "EXPERIMENT 1 — Single Registry initialization"   "memory-experiment-1-single-load.log"   "com.google.ai.edge.gallery.data.cloud.CloudRegistryMemoryDiagnosticsInstrumentedTest#experiment1MeasuresSingleRegistryInitializationPeakAndRetainedMemory"

run_instrumentation   "EXPERIMENT 2 — Three fresh Registry initializations in one process"   "memory-experiment-2-repeated-load.log"   "com.google.ai.edge.gallery.data.cloud.CloudRegistryMemoryDiagnosticsInstrumentedTest#experiment2MeasuresRepeatedFreshRegistryInitializationAndRetention"

resolver_class="com.google.ai.edge.gallery.data.cloud.CloudCatalogResolverInstrumentedTest"
resolver_tests=(
  fiveIdenticalOpenRouterFixtureRefreshesStoreOneSnapshotAndKeepFiveRuns
  identicalCatalogRefreshesReuseEvidenceAndBoundRedundantRuns
  metadataReversionReusesHistoricalVersionWithoutMergingProviders
  providerCheckpointsResumeWithoutRefetchingSuccessAndPreserveReviewedRegistry
  resumedPartialRunUsesFinalCompletionTimestamp
  partialRunFinalizationBoundsResumableAttemptsAndPreservesReferencedEvidence
  resumingAllCompletedProvidersFinalizesInterruptedOverallRunIdempotently
  firstLiveFetchMatchesSeededGeminiAndOpenRouterMetadataButDetectsRealChanges
  rejectedManifestWriteDoesNotReturnSuccessAndRetryIsIdempotent
  providerScopedRunDoesNotRetrieveOrCheckpointOtherProviders
  pickerRefreshCommitsOneSharedResultAndKeepsBothCachesOnIncompleteRetrieval
  incompleteProviderCatalogDoesNotRecordDisappearanceOrDiscardOtherProviderSuccess
)

for test_name in "${resolver_tests[@]}"; do
  run_instrumentation     "EXPERIMENT 3 — Isolated resolver test: $test_name"     "memory-experiment-3-$test_name.log"     "${resolver_class}#$test_name"
done

run_instrumentation   "EXPERIMENT 4 — Complete Android instrumentation suite"   "instrumentation-tests.log"

{
  echo
  echo "Overall diagnostic result: $([[ $overall_status -eq 0 ]] && echo PASS || echo FAIL)"
  echo "Resolver tests isolated: ${#resolver_tests[@]}"
  echo "Registry initialization repeats: 3"
  echo "Memory samples are in emulator logcat under tag CloudRegistryMemory."
} | tee -a "$summary"

exit "$overall_status"
