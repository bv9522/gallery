/*
 * Copyright 2026 Google LLC
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.proto.CloudModelRegistryData

internal const val RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER = 32

/** Called during terminal run finalization, in the same DataStore transaction. */
internal fun retainResolverHistory(state: CloudModelRegistryData, finalizedRunId: String): CloudModelRegistryData {
  val runs = state.resolverRunsList.associateBy { it.runId }
  val snapshots = state.resolverSnapshotsList.associateBy { it.snapshotId }
  val keepRuns = mutableSetOf<String>()
  val keepSnapshots = mutableSetOf<String>()
  val pendingRuns = ArrayDeque<String>()
  val pendingSnapshots = ArrayDeque<String>()
  fun retainRun(id: String) {
    if (id.isNotBlank() && keepRuns.add(id)) pendingRuns.addLast(id)
  }
  fun retainSnapshot(id: String) {
    if (id.isNotBlank() && keepSnapshots.add(id)) pendingSnapshots.addLast(id)
  }

  retainRun(finalizedRunId)
  // Keep active work safe and retain a bounded set of resumable partial/interrupted attempts
  // for every provider still requiring retrieval.
  state.resolverRunsList.filter { it.status == CloudResolverStatus.RUNNING.name ||
    it.status !in setOf(
      CloudResolverStatus.COMPLETED.name, CloudResolverStatus.PARTIALLY_COMPLETED.name,
      CloudResolverStatus.INTERRUPTED.name, CloudResolverStatus.FAILED.name,
      CloudResolverStatus.PROVIDER_UNAVAILABLE.name,
    )
  }.forEach { retainRun(it.runId) }
  state.resolverRunsList.filter {
    it.status in setOf(CloudResolverStatus.PARTIALLY_COMPLETED.name, CloudResolverStatus.INTERRUPTED.name)
  }.flatMap { run ->
    run.providersList.filter { it.status != CloudResolverStatus.COMPLETED.name }
      .map { providerRun -> providerRun.provider to run }
  }.groupBy({ it.first }, { it.second }).values.forEach { attempts ->
    attempts.sortedBy { it.lastUpdatedAtEpochMillis }
      .takeLast(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER).forEach { retainRun(it.runId) }
  }
  // Terminal attempts without a successful checkpoint are retry diagnostics, not evidence.
  state.resolverRunsList.filter { run ->
    run.status in setOf(CloudResolverStatus.FAILED.name, CloudResolverStatus.PROVIDER_UNAVAILABLE.name) &&
      run.providersList.none { it.lastSuccessfulCheckpointEpochMillis > 0 }
  }.groupBy { run -> run.providersList.joinToString(",") { it.provider } }
    .values.forEach { attempts -> attempts.takeLast(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER).forEach { retainRun(it.runId) } }
  CloudProvider.entries.forEach { provider ->
    state.resolverRunsList.withIndex().mapNotNull { (index, run) ->
      val checkpoint = run.providersList.firstOrNull {
        it.provider == provider.name && it.lastSuccessfulCheckpointEpochMillis > 0 && it.snapshotId.isNotBlank()
      } ?: return@mapNotNull null
      Triple(checkpoint.lastSuccessfulCheckpointEpochMillis, index, run.runId)
    }.sortedWith(compareByDescending<Triple<Long, Int, String>> { it.first }.thenByDescending { it.second })
      .take(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER).forEach { retainRun(it.third) }
  }
  state.resolverModelPresenceList.forEach {
    retainRun(it.lastRunId)
    retainSnapshot(it.lastSnapshotId)
    retainSnapshot(it.lastSuccessfulSnapshotId)
  }
  state.resolverObservationVersionsList.forEach { retainSnapshot(it.sourceSnapshotId) }
  state.resolverDiscoveriesList.forEach { retainRun(it.runId); retainSnapshot(it.snapshotId) }
  state.resolverChangesList.forEach { retainRun(it.runId); retainSnapshot(it.snapshotId) }
  state.resolverResearchTasksList.forEach { retainRun(it.runId); retainSnapshot(it.snapshotId) }
  state.resolverChangeManifestsList.forEach { manifest ->
    retainRun(manifest.runId)
    manifest.modelChangesList.forEach { retainSnapshot(it.snapshotId) }
  }
  // Close over both directions: a retained run pins its provider snapshots; a retained snapshot
  // pins its original run. Unreferenced run/snapshot cycles do not pin themselves.
  while (pendingRuns.isNotEmpty() || pendingSnapshots.isNotEmpty()) {
    while (pendingRuns.isNotEmpty()) {
      runs[pendingRuns.removeFirst()]?.providersList?.forEach { retainSnapshot(it.snapshotId) }
    }
    while (pendingSnapshots.isNotEmpty()) {
      snapshots[pendingSnapshots.removeFirst()]?.let { retainRun(it.runId) }
    }
  }
  return state.toBuilder()
    .clearResolverRuns().addAllResolverRuns(state.resolverRunsList.filter { it.runId in keepRuns })
    .clearResolverSnapshots().addAllResolverSnapshots(state.resolverSnapshotsList.filter { it.snapshotId in keepSnapshots })
    .build()
}
