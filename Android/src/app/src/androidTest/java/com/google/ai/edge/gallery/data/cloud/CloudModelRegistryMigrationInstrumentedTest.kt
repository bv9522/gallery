/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.data.cloud

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.ai.edge.gallery.CloudModelRegistrySerializer
import com.google.ai.edge.gallery.proto.CloudModelRegistryData
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudModelRegistryMigrationInstrumentedTest {
  @Test
  fun seedMigrationPreservesCanonicalRecordsReviewsProposalsAndRawEvidence() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val dataStoreFile = File(context.cacheDir, "registry-test-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      serializer = CloudModelRegistrySerializer,
      produceFile = { dataStoreFile },
    )
    val repository = CloudModelRegistryRepository(
      dataStore = dataStore,
      seedSource = CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )

    val first = repository.initialize()
    assertTrue(first.migratedNow)
    assertEquals(1, first.schemaVersion)
    assertEquals(503, first.records)
    assertEquals(68, first.geminiRecords)
    assertEquals(435, first.openRouterRecords)
    assertEquals(2_515, first.inheritedExperienceDecisions)
    assertEquals(130, first.originalReviewCases)
    assertEquals(184, first.enrichmentReviewCases)
    assertEquals(5, first.proposals)

    val storedState = dataStore.data.first()
    assertEquals(2, storedState.providerCatalogsCount)
    assertEquals(68, org.json.JSONObject(storedState.providerCatalogsList.single {
      it.provider == CloudProvider.GEMINI_DEVELOPER.name
    }.rawSnapshotJson).getJSONArray("models").length())
    assertEquals(435, org.json.JSONObject(storedState.providerCatalogsList.single {
      it.provider == CloudProvider.OPENROUTER.name
    }.rawSnapshotJson).getJSONArray("models").length())

    val overview = repository.overview()
    assertEquals(503, overview.records.size)
    assertEquals(8, overview.sourceArtifactCount)
    assertEquals(314, overview.reviewCases.size)
    assertEquals(2_515, overview.records.sumOf { it.experienceDecisions.size })
    assertEquals(CloudModelRegistryRepository.BASELINE_COMMIT, overview.baselineCommit)

    val gemini = repository.find(CloudProvider.GEMINI_DEVELOPER, "gemini-flash-latest")
    val router = repository.find(CloudProvider.OPENROUTER, "openai/gpt-oss-safeguard-20b")
    assertNotNull(gemini)
    assertNotNull(router)
    assertEquals(CloudProvider.GEMINI_DEVELOPER, gemini?.provider)
    assertEquals("gemini-flash-latest", gemini?.exactModelId)
    assertEquals("gemini-flash-latest", org.json.JSONObject(gemini?.originalProviderObjectJson).getString("id"))
    assertTrue(gemini?.inventoryFieldsJson?.contains("ai_chat_eligibility_evidence") == true)
    assertTrue(gemini?.enrichmentFieldsJson?.contains("eligibility_decisions") == true)
    assertEquals(5, gemini?.experienceDecisions?.size)

    val inheritedAiChat = router?.experienceDecisions?.single { it.experience == "AI Chat" }?.decision
    assertEquals("YES", inheritedAiChat)
    val proposed = overview.proposals.single {
      it.provider == CloudProvider.OPENROUTER && it.exactModelId == "openai/gpt-oss-safeguard-20b" && it.experience == "AI Chat"
    }
    val proposedAgent = overview.proposals.single {
      it.provider == CloudProvider.OPENROUTER && it.exactModelId == "openai/gpt-oss-safeguard-20b" && it.experience == "Agent Chat"
    }
    assertEquals("YES", proposed.inheritedDecision)
    assertEquals("NO", proposed.proposedDecision)
    assertEquals("PROPOSED_NOT_APPLIED", proposed.status)
    assertEquals("YES", proposedAgent.inheritedDecision)
    assertEquals("NO", proposedAgent.proposedDecision)
    assertEquals("PROPOSED_NOT_APPLIED", proposedAgent.status)
    assertNotEquals(proposed.proposedDecision, inheritedAiChat)

    assertEquals(130, overview.reviewCases.count { it.queue == "ORIGINAL_HUMAN_REVIEW" })
    assertEquals(184, overview.reviewCases.count { it.queue == "ENRICHMENT_UNRESOLVED_FIELDS" })
    assertTrue(overview.reviewCases.all { it.originalRowJson.isNotBlank() && it.reviewReason.isNotBlank() })

    repository.recordFieldChange(
      provider = CloudProvider.GEMINI_DEVELOPER,
      exactModelId = "gemini-flash-latest",
      fieldPath = "display_name",
      newValueJson = "\"Reviewed display label\"",
      sourceReferencesJson = "[\"https://example.invalid/review\"]",
      reason = "Instrumented test of append-only field history.",
      changedAtEpochMillis = 1_800_000_000_000,
    )
    assertEquals("Reviewed display label", repository.find(CloudProvider.GEMINI_DEVELOPER, "gemini-flash-latest")?.displayName)
    assertEquals(1, repository.overview().historyEvents)

    val second = repository.initialize()
    assertFalse(second.migratedNow)
    assertEquals(first.records, second.records)
    assertEquals(314, repository.overview().reviewCases.size)
    assertEquals(1, repository.overview().historyEvents)
    dataStoreFile.delete()
  }
}
