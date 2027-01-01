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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.json.JSONArray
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
    assertEquals(CloudModelRegistryRepository.CURRENT_SCHEMA_VERSION, first.schemaVersion)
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

  @Test
  fun seedMigrationRetainsFreeTierEvidenceAlongsidePublishedGeminiRates() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val fixture = newRegistry(context)
    fixture.repository.initialize()

    val geminiRecords = fixture.repository.overview().records.filter {
      it.provider == CloudProvider.GEMINI_DEVELOPER
    }
    val freeTierRecords = geminiRecords.filter { record ->
      runCatching {
        JSONObject(record.pricingJson).optString("free_tier") == "FREE_TIER_AVAILABLE"
      }.getOrDefault(false)
    }
    assertTrue("Seed should retain explicit Gemini free-tier evidence", freeTierRecords.isNotEmpty())
    val projectedRecord = freeTierRecords.firstOrNull { record ->
      val pricing = JSONObject(record.pricingJson)
      val hasPublishedRate = listOf(
        pricing.optDouble("input_usd_per_1m_tokens", 0.0),
        pricing.optDouble("output_usd_per_1m_tokens", 0.0),
      ).any { it > 0.0 } || pricing.optJSONObject("other_rates")?.length()?.let { it > 0 } == true
      val evidence = JSONArray(record.fieldEvidenceJson)
      val hasHighConfidenceEvidence = (0 until evidence.length()).any { index ->
        val field = evidence.optJSONObject(index) ?: return@any false
        val status = field.optString("status")
        field.optString("field") == "pricing" &&
          field.optString("confidence").equals("HIGH", ignoreCase = true) &&
          status.isNotBlank() &&
          listOf("UNRESOLVED", "UNKNOWN", "NOT_REPORTED", "NOT_FOUND", "NOT_TESTED", "STALE", "SUPERSEDED", "CONFLICT")
            .none { status.contains(it, ignoreCase = true) }
      }
      hasPublishedRate && hasHighConfidenceEvidence
    }
    assertTrue("At least one exact Gemini model should have high-confidence paid-rate and free-tier evidence", projectedRecord != null)
    val selectedRecord = checkNotNull(projectedRecord)

    val storedState = fixture.dataStore.data.first()
    val registryInput = cloudRegistryProjectionInputs(storedState).single {
      it.provider == CloudProvider.GEMINI_DEVELOPER &&
        it.exactModelId == selectedRecord.exactModelId
    }
    val pricingObservedAt = registryInput.metadata.fieldEvidence.getValue("pricing").observedAtEpochMillis
      ?: registryInput.observedAtEpochMillis
    val projected = CloudRegistryPickerProjection.project(
      CloudCatalogSnapshot(
        provider = CloudProvider.GEMINI_DEVELOPER,
        models = listOf(CloudModel(
          provider = CloudProvider.GEMINI_DEVELOPER,
          id = selectedRecord.exactModelId,
          displayName = selectedRecord.displayName,
        )),
        fetchedAtEpochMillis = pricingObservedAt,
      ),
      listOf(registryInput),
      nowEpochMillis = pricingObservedAt,
    ).models.single()
    assertEquals(PricingClass.PAID, projected.pricing.classification)
    assertEquals(CloudFreeTierAvailability.AVAILABLE, projected.pricing.freeTierEvidence.availability)
    assertEquals(pricingObservedAt, projected.pricing.freeTierEvidence.observedAtEpochMillis)
    fixture.dataStoreFile.delete()
  }

  @Test
  fun schemaOneRegistryUpgradesAtomicallyWithoutDroppingResolverFields() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val fixture = newRegistry(context)
    fixture.repository.initialize()
    val oldState = fixture.dataStore.data.first().toBuilder()
      .setSchemaVersion(1)
      .addResolverRuns(com.google.ai.edge.gallery.proto.CloudResolverRun.newBuilder()
        .setRunId("schema-migration-preservation-sentinel")
        .setStatus(CloudResolverStatus.INTERRUPTED.name))
      .build()
    fixture.dataStore.updateData { oldState }

    val result = fixture.repository.initialize()
    val upgraded = fixture.dataStore.data.first()
    assertFalse(result.migratedNow)
    assertEquals(CloudModelRegistryRepository.CURRENT_SCHEMA_VERSION, result.schemaVersion)
    assertEquals(oldState.toBuilder().setSchemaVersion(CloudModelRegistryRepository.CURRENT_SCHEMA_VERSION).build(), upgraded)
    assertEquals(503, result.records)
    fixture.dataStoreFile.delete()
  }

  @Test
  fun providerSnapshotFingerprintsMatchAdoptedCanonicalIdentityConvention() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val root = JSONObject(
      GZIPInputStream(context.assets.open("cloud_model_registry_seed.bin")).use {
        it.readBytes().toString(Charsets.UTF_8)
      }
    )
    val expectedFingerprints = mapOf(
      CloudProvider.GEMINI_DEVELOPER.name to "d2729f15233400f68c10d9bc237f5ec858a2ece5a95997056070acad5918fbc2",
      CloudProvider.OPENROUTER.name to "1ca9988d5a9dce93d72585a9d2efc85f134745238c583865ca584ad5b228cb7c",
    )

    expectedFingerprints.forEach { (provider, expectedFingerprint) ->
      val source = root.getJSONObject("providers").getJSONObject(provider)
      val snapshot = JSONObject(source.getString("raw_snapshot_json"))
      val models = snapshot.getJSONArray("models")
      val identities = (0 until models.length()).map { provider to models.getJSONObject(it).getString("id") }.toSet()

      assertEquals(expectedFingerprint, CloudModelRegistrySnapshotFingerprint.sha256(identities))
      assertEquals(expectedFingerprint, source.getString("snapshot_identity_sha256"))
    }
  }

  @Test
  fun invalidSeedDoesNotCommitAndRepositoryCanRecoverOnRetry() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val tamperedSeed = tamperedSeedWithArtifactDigestMismatch(context)
    var seedBytes = tamperedSeed
    val fixture = newRegistry(context, CloudModelRegistrySeedSource { seedBytes.inputStream() })

    val firstFailure = runCatching { fixture.repository.initialize() }.exceptionOrNull()
    assertNotNull(firstFailure)
    assertEquals(CloudModelRegistryData.getDefaultInstance(), fixture.dataStore.data.first())

    seedBytes = context.assets.open("cloud_model_registry_seed.bin").use { it.readBytes() }
    val recovered = fixture.repository.initialize()
    assertTrue(recovered.migratedNow)
    assertEquals(503, recovered.records)
    assertTrue(fixture.dataStore.data.first().migrationComplete)
    fixture.dataStoreFile.delete()
  }

  @Test
  fun corruptedStoredRecordFingerprintIsRejectedWithoutMutation() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val fixture = newRegistry(context)
    fixture.repository.initialize()
    val original = fixture.dataStore.data.first()
    val corrupted = original.toBuilder()
      .setRecords(0, original.recordsList[0].toBuilder().setCatalogFingerprintSha256("0".repeat(64)).build())
      .build()
    fixture.dataStore.updateData { corrupted }

    assertNotNull(runCatching { fixture.repository.initialize() }.exceptionOrNull())
    assertEquals(corrupted, fixture.dataStore.data.first())
    fixture.dataStoreFile.delete()
  }

  @Test
  fun providerSnapshotFingerprintMismatchDoesNotCommitRegistryData() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val fixture = newRegistry(context, CloudModelRegistrySeedSource {
      tamperedSeedWithSnapshotFingerprintMismatch(context).inputStream()
    })

    assertNotNull(runCatching { fixture.repository.initialize() }.exceptionOrNull())
    assertEquals(CloudModelRegistryData.getDefaultInstance(), fixture.dataStore.data.first())
    fixture.dataStoreFile.delete()
  }

  @Test
  fun corruptedStoredProviderSnapshotFingerprintIsRejectedWithoutMutation() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val fixture = newRegistry(context)
    fixture.repository.initialize()
    val original = fixture.dataStore.data.first()
    val corrupted = original.toBuilder()
      .setProviderCatalogs(0, original.providerCatalogsList[0].toBuilder().setSnapshotIdentity("0".repeat(64)).build())
      .build()
    fixture.dataStore.updateData { corrupted }

    assertNotNull(runCatching { fixture.repository.initialize() }.exceptionOrNull())
    assertEquals(corrupted, fixture.dataStore.data.first())
    fixture.dataStoreFile.delete()
  }

  @Test
  fun malformedSeedJsonLeavesRegistryUninitialized() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val malformed = ByteArrayOutputStream().use { output ->
      GZIPOutputStream(output).use { it.write("{".toByteArray(Charsets.UTF_8)) }
      output.toByteArray()
    }
    val fixture = newRegistry(context, CloudModelRegistrySeedSource { malformed.inputStream() })

    assertNotNull(runCatching { fixture.repository.initialize() }.exceptionOrNull())
    assertEquals(CloudModelRegistryData.getDefaultInstance(), fixture.dataStore.data.first())
    fixture.dataStoreFile.delete()
  }

  @Test
  fun truncatedSeedInputLeavesRegistryUninitialized() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val fixture = newRegistry(context, CloudModelRegistrySeedSource {
      ByteArrayInputStream(byteArrayOf(0x1f.toByte(), 0x8b.toByte(), 0x08.toByte()))
    })

    assertNotNull(runCatching { fixture.repository.initialize() }.exceptionOrNull())
    assertEquals(CloudModelRegistryData.getDefaultInstance(), fixture.dataStore.data.first())
    fixture.dataStoreFile.delete()
  }

  @Test
  fun readsRequireSuccessfulAsynchronousInitializationBarrier() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val fixture = newRegistry(context)

    assertNotNull(runCatching { fixture.repository.overview() }.exceptionOrNull())
    assertNotNull(runCatching {
      fixture.repository.find(CloudProvider.GEMINI_DEVELOPER, "gemini-flash-latest")
    }.exceptionOrNull())
    assertEquals(503, fixture.repository.initialize().records)
    assertNotNull(fixture.repository.find(CloudProvider.GEMINI_DEVELOPER, "gemini-flash-latest"))
    fixture.dataStoreFile.delete()
  }

  @Test
  fun concurrentInitializationMigratesExactlyOnce() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val fixture = newRegistry(context)

    val results = coroutineScope {
      val start = kotlinx.coroutines.CompletableDeferred<Unit>()
      val calls = List(2) {
        async {
          start.await()
          fixture.repository.initialize()
        }
      }
      start.complete(Unit)
      calls.awaitAll()
    }

    assertEquals(1, results.count { it.migratedNow })
    assertEquals(1, results.count { !it.migratedNow })
    assertEquals(503, fixture.dataStore.data.first().recordsCount)
    assertEquals(0, fixture.dataStore.data.first().historyCount)
    fixture.dataStoreFile.delete()
  }

  @Test
  fun concurrentInitializationAcrossRepositoryInstancesMigratesExactlyOnce() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val dataStoreFile = File(context.cacheDir, "registry-test-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      serializer = CloudModelRegistrySerializer,
      produceFile = { dataStoreFile },
    )
    val seedBytes = context.assets.open("cloud_model_registry_seed.bin").use { it.readBytes() }
    val bothLoading = CountDownLatch(2)
    val seedSource = CloudModelRegistrySeedSource {
      bothLoading.countDown()
      check(bothLoading.await(10, TimeUnit.SECONDS)) { "Both repository instances must load concurrently." }
      seedBytes.inputStream()
    }
    val repositories = List(2) { CloudModelRegistryRepository(dataStore, seedSource) }

    val results = coroutineScope {
      repositories.map { repository ->
        async(Dispatchers.IO) { repository.initialize() }
      }.awaitAll()
    }

    assertEquals(1, results.count { it.migratedNow })
    assertEquals(1, results.count { !it.migratedNow })
    assertEquals(503, dataStore.data.first().recordsCount)
    dataStoreFile.delete()
  }

  @Test
  fun initializationDoesNotOverwriteStateWrittenDuringSeedValidation() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val seedBytes = context.assets.open("cloud_model_registry_seed.bin").use { it.readBytes() }
    val seedValidationStarted = CountDownLatch(1)
    val continueSeedValidation = CountDownLatch(1)
    val fixture = newRegistry(context, CloudModelRegistrySeedSource {
      seedValidationStarted.countDown()
      check(continueSeedValidation.await(10, TimeUnit.SECONDS)) { "Seed validation was not released." }
      seedBytes.inputStream()
    })

    supervisorScope {
      val initialization = async(Dispatchers.IO) {
        fixture.repository.initialize()
      }

      assertTrue(withContext(Dispatchers.IO) { seedValidationStarted.await(10, TimeUnit.SECONDS) })
      val newerState = CloudModelRegistryData.newBuilder()
        .setSchemaVersion(CloudModelRegistryRepository.CURRENT_SCHEMA_VERSION + 1)
        .setMigrationComplete(true)
        .setBaselineCommit("concurrent-future-schema-sentinel")
        .build()
      fixture.dataStore.updateData { newerState }
      continueSeedValidation.countDown()

      val failure = runCatching { initialization.await() }.exceptionOrNull()
      assertNotNull(failure)
      assertTrue(failure is CloudRegistryIntegrityException)
      assertEquals(newerState, fixture.dataStore.data.first())
    }
    fixture.dataStoreFile.delete()
  }

  @Test
  fun numericTokenFieldsAcceptPositiveIntegersAndNullWithHistory() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val fixture = newRegistry(context)
    fixture.repository.initialize()

    fixture.repository.recordFieldChange(
      CloudProvider.GEMINI_DEVELOPER, "gemini-flash-latest", "context_window_tokens", "2097152",
      "[]", "Update token limit from reviewed source.",
    )
    assertEquals(2_097_152L, fixture.repository.find(CloudProvider.GEMINI_DEVELOPER, "gemini-flash-latest")?.contextWindowTokens)
    assertEquals("1048576", fixture.dataStore.data.first().historyList.single().previousValueJson)
    assertEquals("2097152", fixture.dataStore.data.first().historyList.single().currentValueJson)

    fixture.repository.recordFieldChange(
      CloudProvider.GEMINI_DEVELOPER, "gemini-flash-latest", "maximum_output_tokens", "null",
      "[]", "Clear an unverified output limit.",
    )
    assertEquals(null, fixture.repository.find(CloudProvider.GEMINI_DEVELOPER, "gemini-flash-latest")?.maximumOutputTokens)
    assertEquals("null", fixture.dataStore.data.first().historyList.last().currentValueJson)
    fixture.dataStoreFile.delete()
  }

  @Test
  fun numericTokenFieldsRejectNonIntegersWithoutChangingDataOrHistory() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val fixture = newRegistry(context)
    fixture.repository.initialize()
    val original = fixture.repository.find(CloudProvider.GEMINI_DEVELOPER, "gemini-flash-latest")

    listOf("0", "-1", "1.5", "\"1024\"").forEach { invalid ->
      assertNotNull(runCatching {
        fixture.repository.recordFieldChange(
          CloudProvider.GEMINI_DEVELOPER, "gemini-flash-latest", "context_window_tokens", invalid,
          "[]", "Reject invalid numeric token count.",
        )
      }.exceptionOrNull())
    }
    assertEquals(original, fixture.repository.find(CloudProvider.GEMINI_DEVELOPER, "gemini-flash-latest"))
    assertEquals(0, fixture.dataStore.data.first().historyCount)
    fixture.dataStoreFile.delete()
  }

  @Test
  fun newerSchemaStateIsPreservedWhenInitializationIsRejected() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val fixture = newRegistry(context)
    val futureState = CloudModelRegistryData.newBuilder()
      .setSchemaVersion(CloudModelRegistryRepository.CURRENT_SCHEMA_VERSION + 1)
      .setMigrationComplete(true)
      .setBaselineCommit("future-schema-sentinel")
      .build()
    fixture.dataStore.updateData { futureState }

    assertNotNull(runCatching { fixture.repository.initialize() }.exceptionOrNull())
    assertEquals(futureState, fixture.dataStore.data.first())
    fixture.dataStoreFile.delete()
  }

  @Test
  fun nonEmptyUnversionedStateIsPreservedWhenInitializationIsRejected() = runBlocking<Unit> {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val fixture = newRegistry(context)
    val existingState = CloudModelRegistryData.newBuilder().setBaselineCommit("existing-data-sentinel").build()
    fixture.dataStore.updateData { existingState }

    assertNotNull(runCatching { fixture.repository.initialize() }.exceptionOrNull())
    assertEquals(existingState, fixture.dataStore.data.first())
    fixture.dataStoreFile.delete()
  }

  private data class RegistryFixture(
    val repository: CloudModelRegistryRepository,
    val dataStore: DataStore<CloudModelRegistryData>,
    val dataStoreFile: File,
  )

  private fun newRegistry(
    context: android.content.Context,
    seedSource: CloudModelRegistrySeedSource = CloudModelRegistrySeedSource {
      context.assets.open("cloud_model_registry_seed.bin")
    },
  ): RegistryFixture {
    val dataStoreFile = File(context.cacheDir, "registry-test-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      serializer = CloudModelRegistrySerializer,
      produceFile = { dataStoreFile },
    )
    return RegistryFixture(CloudModelRegistryRepository(dataStore, seedSource), dataStore, dataStoreFile)
  }

  private fun tamperedSeedWithSnapshotFingerprintMismatch(context: android.content.Context): ByteArray =
    rewriteSeed(context) { root ->
      root.getJSONObject("providers").getJSONObject(CloudProvider.GEMINI_DEVELOPER.name)
        .put("snapshot_identity_sha256", "0".repeat(64))
    }

  private fun tamperedSeedWithArtifactDigestMismatch(context: android.content.Context): ByteArray =
    rewriteSeed(context) { root ->
      root.getJSONObject("source_artifact_sha256_normalized_lf")
        .put("docs/CLOUD_MODEL_MASTER_INVENTORY.md", "0".repeat(64))
    }

  private fun rewriteSeed(context: android.content.Context, mutate: (JSONObject) -> Unit): ByteArray {
    val root = JSONObject(
      GZIPInputStream(context.assets.open("cloud_model_registry_seed.bin")).use {
        it.readBytes().toString(Charsets.UTF_8)
      }
    )
    mutate(root)
    return ByteArrayOutputStream().use { output ->
      GZIPOutputStream(output).use { it.write(root.toString().toByteArray(Charsets.UTF_8)) }
      output.toByteArray()
    }
  }
}
