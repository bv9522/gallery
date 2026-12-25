/*
 * Copyright 2026 Google LLC
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.proto.CloudModelRegistryData
import com.google.ai.edge.gallery.proto.CloudRegistryHistoryEvent
import com.google.ai.edge.gallery.proto.CloudRegistryModelRecord
import com.google.ai.edge.gallery.proto.CloudRegistryProviderCatalog
import com.google.ai.edge.gallery.proto.CloudRegistryProposedChange
import com.google.ai.edge.gallery.proto.CloudRegistryReviewCase
import com.google.ai.edge.gallery.proto.CloudResolverCatalogSnapshot
import com.google.ai.edge.gallery.proto.CloudResolverChange
import com.google.ai.edge.gallery.proto.CloudResolverChangeManifest
import com.google.ai.edge.gallery.proto.CloudResolverDiscovery
import com.google.ai.edge.gallery.proto.CloudResolverModelPresence
import com.google.ai.edge.gallery.proto.CloudResolverObservationVersion
import com.google.ai.edge.gallery.proto.CloudResolverResearchTask
import com.google.ai.edge.gallery.proto.CloudResolverRun
import com.google.protobuf.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudRegistryRebuildTest {
  @Test
  fun rebuildRestoresCanonicalBaselineAndPreservesAllHistoricalResolverEvidence() {
    val current = CloudModelRegistryData.newBuilder()
      .setSchemaVersion(2)
      .setMigrationComplete(true)
      .addProviderCatalogs(CloudRegistryProviderCatalog.newBuilder().setProvider("CURRENT"))
      .addRecords(CloudRegistryModelRecord.newBuilder().setExactModelId("locally-edited"))
      .addReviewCases(CloudRegistryReviewCase.newBuilder().setReviewReason("current review"))
      .addHistory(CloudRegistryHistoryEvent.newBuilder().setEventId("history-preserved"))
      .addProposedChanges(CloudRegistryProposedChange.newBuilder().setExactModelId("current proposal"))
      .addResolverRuns(CloudResolverRun.newBuilder().setRunId("run-preserved"))
      .addResolverSnapshots(CloudResolverCatalogSnapshot.newBuilder()
        .setSnapshotId("snapshot-preserved")
        .setRawSnapshotGzip(ByteString.copyFromUtf8("compressed-evidence")))
      .addResolverDiscoveries(CloudResolverDiscovery.newBuilder().setDiscoveryId("discovery-preserved"))
      .addResolverChanges(CloudResolverChange.newBuilder().setEventId("change-preserved"))
      .addResolverModelPresence(CloudResolverModelPresence.newBuilder().setExactModelId("presence-preserved"))
      .addResolverResearchTasks(CloudResolverResearchTask.newBuilder().setTaskId("research-preserved"))
      .addResolverObservationVersions(CloudResolverObservationVersion.newBuilder()
        .setObservationFingerprint("observation-preserved"))
      .addResolverChangeManifests(CloudResolverChangeManifest.newBuilder().setManifestId("manifest-preserved"))
      .build()

    val seed = CloudModelRegistryData.newBuilder()
      .setSchemaVersion(2)
      .setMigrationId("bundled-baseline")
      .setBaselineCommit("reviewed-seed-commit")
      .setMigrationComplete(true)
      .addProviderCatalogs(CloudRegistryProviderCatalog.newBuilder().setProvider("SEED"))
      .addRecords(CloudRegistryModelRecord.newBuilder().setExactModelId("seed-record"))
      .addReviewCases(CloudRegistryReviewCase.newBuilder().setReviewReason("seed review"))
      .addProposedChanges(CloudRegistryProposedChange.newBuilder().setExactModelId("seed proposal"))
      .setSourceArtifactsArchiveGzip(ByteString.copyFromUtf8("seed-archive"))
      .setSourceArtifactsManifestJson("{\"seed\":true}")
      .build()

    val rebuilt = rebuildCloudRegistryState(current, seed, installedAtEpochMillis = 1234L)

    assertEquals(listOf("seed-record"), rebuilt.recordsList.map { it.exactModelId })
    assertEquals(listOf("SEED"), rebuilt.providerCatalogsList.map { it.provider })
    assertEquals(listOf("seed review"), rebuilt.reviewCasesList.map { it.reviewReason })
    assertEquals(listOf("seed proposal"), rebuilt.proposedChangesList.map { it.exactModelId })
    assertEquals("reviewed-seed-commit", rebuilt.baselineCommit)
    assertEquals(1234L, rebuilt.installedAtEpochMillis)
    assertEquals(seed.sourceArtifactsArchiveGzip, rebuilt.sourceArtifactsArchiveGzip)
    assertEquals(seed.sourceArtifactsManifestJson, rebuilt.sourceArtifactsManifestJson)

    assertEquals("history-preserved", rebuilt.getHistory(0).eventId)
    assertEquals("run-preserved", rebuilt.getResolverRuns(0).runId)
    assertEquals("snapshot-preserved", rebuilt.getResolverSnapshots(0).snapshotId)
    assertEquals("compressed-evidence", rebuilt.getResolverSnapshots(0).rawSnapshotGzip.toStringUtf8())
    assertEquals("discovery-preserved", rebuilt.getResolverDiscoveries(0).discoveryId)
    assertEquals("change-preserved", rebuilt.getResolverChanges(0).eventId)
    assertEquals("presence-preserved", rebuilt.getResolverModelPresence(0).exactModelId)
    assertEquals("research-preserved", rebuilt.getResolverResearchTasks(0).taskId)
    assertEquals("observation-preserved", rebuilt.getResolverObservationVersions(0).observationFingerprint)
    assertEquals("manifest-preserved", rebuilt.getResolverChangeManifests(0).manifestId)
    assertTrue(rebuilt.migrationComplete)
  }
}
