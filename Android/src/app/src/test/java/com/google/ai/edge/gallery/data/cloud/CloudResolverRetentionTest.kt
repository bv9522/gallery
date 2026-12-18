/*
 * Copyright 2026 Google LLC
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.proto.CloudModelRegistryData
import com.google.ai.edge.gallery.proto.CloudResolverCatalogSnapshot
import com.google.ai.edge.gallery.proto.CloudResolverProviderRun
import com.google.ai.edge.gallery.proto.CloudResolverRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudResolverRetentionTest {
  @Test
  fun completedOperationalRunsAndSnapshotsAreBoundedPerProvider() {
    val state = CloudModelRegistryData.newBuilder().also { data ->
      repeat(40) { index ->
        val snapshotId = "snapshot-$index"
        data.addResolverRuns(CloudResolverRun.newBuilder()
          .setRunId("run-$index")
          .setStatus(CloudResolverStatus.COMPLETED.name)
          .setLastUpdatedAtEpochMillis(index.toLong())
          .addProviders(CloudResolverProviderRun.newBuilder()
            .setProvider(CloudProvider.GEMINI_DEVELOPER.name)
            .setStatus(CloudResolverStatus.COMPLETED.name)
            .setSnapshotId(snapshotId)
            .setLastSuccessfulCheckpointEpochMillis(index.toLong() + 1)))
        data.addResolverSnapshots(CloudResolverCatalogSnapshot.newBuilder()
          .setSnapshotId(snapshotId).setRunId("run-$index")
          .setProvider(CloudProvider.GEMINI_DEVELOPER.name))
      }
    }.build()

    val retained = retainResolverHistory(state, "run-39")

    assertEquals(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER, retained.resolverRunsCount)
    assertEquals(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER, retained.resolverSnapshotsCount)
    assertEquals((8..39).map { "run-$it" }.toSet(), retained.resolverRunsList.map { it.runId }.toSet())
    assertTrue(retained.resolverSnapshotsList.all { it.snapshotId.substringAfter('-').toInt() >= 8 })
  }

  @Test
  fun partialResumeAttemptsAreBoundedWithoutDroppingRecentCheckpointEvidence() {
    val state = CloudModelRegistryData.newBuilder().also { data ->
      repeat(40) { index ->
        val snapshotId = "gemini-snapshot-$index"
        data.addResolverRuns(CloudResolverRun.newBuilder()
          .setRunId("partial-$index")
          .setStatus(CloudResolverStatus.PARTIALLY_COMPLETED.name)
          .setLastUpdatedAtEpochMillis(index.toLong())
          .addProviders(CloudResolverProviderRun.newBuilder()
            .setProvider(CloudProvider.GEMINI_DEVELOPER.name)
            .setStatus(CloudResolverStatus.COMPLETED.name)
            .setSnapshotId(snapshotId)
            .setLastSuccessfulCheckpointEpochMillis(index.toLong() + 1))
          .addProviders(CloudResolverProviderRun.newBuilder()
            .setProvider(CloudProvider.OPENROUTER.name)
            .setStatus(CloudResolverStatus.FAILED.name)))
        data.addResolverSnapshots(CloudResolverCatalogSnapshot.newBuilder()
          .setSnapshotId(snapshotId).setRunId("partial-$index")
          .setProvider(CloudProvider.GEMINI_DEVELOPER.name))
      }
    }.build()

    val retained = retainResolverHistory(state, "partial-39")

    assertEquals(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER, retained.resolverRunsCount)
    assertEquals(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER, retained.resolverSnapshotsCount)
    assertEquals((8..39).map { "partial-$it" }.toSet(), retained.resolverRunsList.map { it.runId }.toSet())
  }

  @Test
  fun interruptedResumeAttemptsAreBoundedWithoutDroppingRecentCheckpointEvidence() {
    val state = CloudModelRegistryData.newBuilder().also { data ->
      repeat(40) { index ->
        val snapshotId = "interrupted-snapshot-$index"
        data.addResolverRuns(CloudResolverRun.newBuilder()
          .setRunId("interrupted-$index")
          .setStatus(CloudResolverStatus.INTERRUPTED.name)
          .setLastUpdatedAtEpochMillis(index.toLong())
          .addProviders(CloudResolverProviderRun.newBuilder()
            .setProvider(CloudProvider.GEMINI_DEVELOPER.name)
            .setStatus(CloudResolverStatus.COMPLETED.name)
            .setSnapshotId(snapshotId)
            .setLastSuccessfulCheckpointEpochMillis(index.toLong() + 1))
          .addProviders(CloudResolverProviderRun.newBuilder()
            .setProvider(CloudProvider.OPENROUTER.name)
            .setStatus(CloudResolverStatus.INTERRUPTED.name)))
        data.addResolverSnapshots(CloudResolverCatalogSnapshot.newBuilder()
          .setSnapshotId(snapshotId).setRunId("interrupted-$index")
          .setProvider(CloudProvider.GEMINI_DEVELOPER.name))
      }
    }.build()

    val retained = retainResolverHistory(state, "interrupted-39")

    assertEquals(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER, retained.resolverRunsCount)
    assertEquals(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER, retained.resolverSnapshotsCount)
    assertEquals((8..39).map { "interrupted-$it" }.toSet(), retained.resolverRunsList.map { it.runId }.toSet())
  }
}
