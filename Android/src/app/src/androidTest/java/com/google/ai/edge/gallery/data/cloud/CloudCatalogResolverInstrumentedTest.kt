/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package com.google.ai.edge.gallery.data.cloud

import android.os.Debug
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.ai.edge.gallery.CloudModelRegistrySerializer
import com.google.ai.edge.gallery.proto.CloudModelRegistryData
import com.google.ai.edge.gallery.proto.CloudRegistryModelRecord
import java.io.File
import java.util.ArrayDeque
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudCatalogResolverInstrumentedTest {
  private val testDataStoreScopes = mutableListOf<CoroutineScope>()

  private fun logResolverMemory(label: String) {
    val runtime = Runtime.getRuntime()
    val used = runtime.totalMemory() - runtime.freeMemory()
    println(
      "RESOLVER_MEMORY label=$label usedHeapMB=${used / (1024L * 1024L)} " +
        "maxHeapMB=${runtime.maxMemory() / (1024L * 1024L)} " +
        "nativeHeapMB=${Debug.getNativeHeapAllocatedSize() / (1024L * 1024L)} " +
        "pssMB=${Debug.getPss() / 1024}"
    )
  }

  private fun newTestDataStoreScope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    .also(testDataStoreScopes::add)

  /** Keep resolver behavior tests focused and avoid repeatedly parsing the full 28 MB seed. */
  private suspend fun compactResolverFixture(
    dataStore: DataStore<CloudModelRegistryData>,
    keepRecord: (CloudRegistryModelRecord) -> Boolean = { false },
  ) {
    val retainedRecords = dataStore.data.first().recordsList.filter(keepRecord)
    System.gc()
    dataStore.updateData { state ->
      state.toBuilder()
        .clearProviderCatalogs()
        .clearRecords()
        .addAllRecords(retainedRecords)
        .clearReviewCases()
        .clearHistory()
        .clearProposedChanges()
        .clearSourceArtifactsArchiveGzip()
        .setSourceArtifactsManifestJson("{}")
        .build()
    }
    System.gc()
  }

  @After
  fun cancelTestDataStoreScopes(): Unit = runBlocking {
    // Wait for DataStore actors to finish before releasing test-local state.
    testDataStoreScopes.forEach { scope ->
      scope.coroutineContext[Job]?.cancelAndJoin()
    }
    testDataStoreScopes.clear()
    // This class repeatedly parses the full registry seed. The Android 15
    // emulator's instrumentation process has a 192 MiB heap; release completed
    // test state before the next test allocates another protobuf registry.
    System.gc()
  }

  private val noCredentials = object : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? = null
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }

  @Test
  fun fiveIdenticalOpenRouterFixtureRefreshesStoreOneSnapshotAndKeepFiveRuns(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-live-storage-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      scope = newTestDataStoreScope(),
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    val registry = CloudModelRegistryRepository(
      dataStore,
      CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )
    registry.initialize()
    // The storage-retention assertion is about resolver history, not the 28 MB
    // bundled seed. Keep the migrated registry compact before repeated DataStore
    // rewrites so this test does not retain the full seed alongside each snapshot.
    compactResolverFixture(dataStore)
    // Keep storage-retention coverage deterministic and offline. Live provider
    // retrieval is covered separately; this test verifies repeated identical snapshots.
    val openRouterResult = openRouterCatalog("Storage baseline OpenRouter")
    val geminiResult = geminiCatalog("storage-baseline-gemini", "Storage baseline Gemini")
    val resolver = CloudCatalogResolverRepository(
      dataStore, registry, RepeatSource(geminiResult), RepeatSource(openRouterResult),
    )
    var firstRefreshStorage: String? = null
    val results = List(5) { index ->
      resolver.runAll().also {
        if (index == 0) firstRefreshStorage = storageBreakdown(dataStore.data.first())
      }
    }
    val state = dataStore.data.first()
    assertEquals(5, state.resolverRunsCount)
    assertEquals(2, state.resolverSnapshotsCount)
    assertEquals(openRouterResult.observations.size + 1, state.resolverObservationVersionsCount)
    assertEquals(5, results.map { it.runId }.toSet().size)
    assertTrue(state.resolverSnapshotsList.all { it.observationsJson.isEmpty() })
    println("RESOLVER_STORAGE_FIXTURE models=${openRouterResult.observations.size},rawBytes=${openRouterResult.rawResponsePages.sumOf { it.toByteArray(Charsets.UTF_8).size }},after1=$firstRefreshStorage,after5=${storageBreakdown(state)}")
    file.delete()
  }

  @Test
  fun identicalCatalogRefreshesReuseEvidenceAndBoundRedundantRuns(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-storage-dedup-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      scope = newTestDataStoreScope(),
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    val registry = CloudModelRegistryRepository(
      dataStore,
      CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )
    registry.initialize()
    compactResolverFixture(dataStore)
    logResolverMemory("identical-catalog-after-registry-init")
    println("REGISTRY_STORAGE_BASELINE " + storageBreakdown(dataStore.data.first()))
    val geminiResult = geminiCatalog("storage-gemini", "Storage Gemini")
    val routerResult = openRouterCatalog("Storage Router")
    val gemini = RepeatSource(geminiResult)
    val router = RepeatSource(routerResult)
    val resolver = CloudCatalogResolverRepository(dataStore, registry, gemini, router)
    val reports = buildList {
      repeat(5) { index ->
        logResolverMemory("identical-catalog-initial-run-${index + 1}-before")
        add(resolver.runAll())
        logResolverMemory("identical-catalog-initial-run-${index + 1}-after")
      }
    }
    val state = dataStore.data.first()

    assertEquals(5, state.resolverRunsCount)
    assertEquals(2, state.resolverSnapshotsCount)
    assertEquals(2, state.resolverObservationVersionsCount)
    assertEquals(5, reports.map { it.runId }.toSet().size)
    assertEquals(5, state.resolverRunsList.count { run ->
      run.providersList.all { it.status == CloudResolverStatus.COMPLETED.name }
    })
    assertTrue(state.resolverSnapshotsList.all { it.observationsJson.isEmpty() })
    assertTrue(state.resolverSnapshotsList.all { it.contentFingerprint.isNotBlank() })
    repeat(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER) { index ->
      logResolverMemory("identical-catalog-checkpoint-run-${index + 1}-before")
      resolver.runAll()
      logResolverMemory("identical-catalog-checkpoint-run-${index + 1}-after")
    }
    val before = dataStore.data.first()
    repeat(5) { index ->
      logResolverMemory("identical-catalog-retention-run-${index + 1}-before")
      resolver.runAll()
      logResolverMemory("identical-catalog-retention-run-${index + 1}-after")
    }
    val after = dataStore.data.first()
    assertEquals(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER + 1, after.resolverRunsCount)
    assertEquals(before.resolverRunsCount, after.resolverRunsCount)
    assertTrue(after.serializedSize <= before.serializedSize + 128)
    assertEquals(state.resolverSnapshotsList, after.resolverSnapshotsList)
    assertEquals(state.resolverObservationVersionsList, after.resolverObservationVersionsList)
    assertEquals(state.resolverChangesList, after.resolverChangesList)
    assertEquals(state.resolverResearchTasksList, after.resolverResearchTasksList)
    assertEquals(state.resolverChangeManifestsList, after.resolverChangeManifestsList)
    assertEquals(state.resolverDiscoveriesList, after.resolverDiscoveriesList)
    assertTrue(after.resolverRunsList.any { it.runId == reports.first().runId })
    assertTrue(after.resolverRunsList.none { it.runId == reports[1].runId })
    println("RESOLVER_STORAGE_PLATEAU " + storageBreakdown(after))
    file.delete()
  }
  @Test
  fun metadataReversionReusesHistoricalVersionWithoutMergingProviders(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-version-revert-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      scope = newTestDataStoreScope(),
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    val registry = CloudModelRegistryRepository(
      dataStore,
      CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )
    registry.initialize()
    val id = "same-exact-id"
    val geminiA = geminiCatalog(id, "Gemini A")
    val geminiB = geminiCatalog(id, "Gemini B")
    val routerA = openRouterCatalog("Router A").copy(observations = listOf(
      CloudCatalogObservation(
        CloudProvider.OPENROUTER, id, "fixture://openrouter", """{"id":"$id"}""",
        buildJsonObject { put("displayName", "Router A"); put("description", "Router A") },
      ),
    ), rawResponsePages = listOf("""{"data":[{"id":"$id","name":"Router A"}],"total_count":1,"links":{"next":null}}"""))
    val gemini = FixtureSource(CloudProvider.GEMINI_DEVELOPER, mutableListOf(
      Result.success(geminiA), Result.success(geminiB), Result.success(geminiA),
    ))
    val router = FixtureSource(CloudProvider.OPENROUTER, MutableList(3) { Result.success(routerA) })
    val resolver = CloudCatalogResolverRepository(dataStore, registry, gemini, router)
    repeat(3) { resolver.runAll() }
    val state = dataStore.data.first()
    val geminiVersions = state.resolverObservationVersionsList.filter {
      it.provider == CloudProvider.GEMINI_DEVELOPER.name && it.exactModelId == id
    }
    val routerVersions = state.resolverObservationVersionsList.filter {
      it.provider == CloudProvider.OPENROUTER.name && it.exactModelId == id
    }
    val providerPresence = state.resolverModelPresenceList.associateBy { it.provider to it.exactModelId }
    assertEquals(CloudCatalogFingerprint.model(CloudProvider.GEMINI_DEVELOPER, geminiA.observations.single().fields),
      providerPresence[CloudProvider.GEMINI_DEVELOPER.name to id]?.observationFingerprint)
    assertEquals(CloudCatalogFingerprint.model(CloudProvider.OPENROUTER, routerA.observations.single().fields),
      providerPresence[CloudProvider.OPENROUTER.name to id]?.observationFingerprint)
    assertEquals(2, geminiVersions.size)
    assertEquals(1, routerVersions.size)
    assertEquals(3, state.resolverSnapshotsCount)
    assertEquals(3, state.resolverRunsCount)
    assertTrue(geminiVersions.map { it.observationFingerprint }.toSet().size == 2)
    assertTrue(state.resolverChangesList.filter { it.exactModelId == id }.map { it.runId }.toSet().size >= 2)
    val firstA = geminiVersions.single { it.fieldsJson.contains("Gemini A") }
    val sourceSnapshot = state.resolverSnapshotsList.single { it.snapshotId == firstA.sourceSnapshotId }
    assertTrue(sourceSnapshot.contentFingerprint.isNotBlank())
    assertTrue(sourceSnapshot.rawSnapshotGzip.size() > 0)
    file.delete()
  }

  @Test
  fun providerCheckpointsResumeWithoutRefetchingSuccessAndPreserveReviewedRegistry(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-test-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      scope = newTestDataStoreScope(),
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    val registry = CloudModelRegistryRepository(
      dataStore,
      CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )
    registry.initialize()
    val originalReviewedRecord = registry.find(CloudProvider.OPENROUTER, "openai/gpt-oss-safeguard-20b")
    val originalRegistryModelCount = registry.overview().records.size
    val gemini = FixtureSource(CloudProvider.GEMINI_DEVELOPER, mutableListOf(
      Result.failure(CloudCatalogFetchException(CloudProvider.GEMINI_DEVELOPER, 503, "HTTP_ERROR", "fixture failure")),
      Result.success(geminiCatalog("new-gemini-model", "Gemini new")),
      Result.success(geminiCatalog("new-gemini-model", "Gemini new")),
      Result.success(geminiCatalog("new-gemini-model", "Gemini new")),
      Result.success(geminiCatalog("new-gemini-model", "Gemini new")),
    ))
    val openRouter = FixtureSource(CloudProvider.OPENROUTER, mutableListOf(
      Result.success(openRouterCatalog("OpenRouter new")),
      Result.success(openRouterCatalog("OpenRouter changed")),
      Result.success(openRouterCatalog("OpenRouter new")),
      Result.success(openRouterCatalog("OpenRouter changed")),
    ))
    val resolver = CloudCatalogResolverRepository(dataStore, registry, gemini, openRouter)

    val partial = resolver.runAll()
    assertEquals(CloudResolverStatus.PARTIALLY_COMPLETED, partial.status)
    assertEquals(1, gemini.calls)
    assertEquals(1, openRouter.calls)
    assertEquals(1, dataStore.data.first().resolverSnapshotsCount)

    val resumed = resolver.resume(partial.runId)
    assertEquals(CloudResolverStatus.COMPLETED, resumed.status)
    assertEquals(2, gemini.calls)
    assertEquals(1, openRouter.calls)
    assertEquals(2, dataStore.data.first().resolverSnapshotsCount)
    assertEquals(setOf("new-gemini-model", "resolver-new-model"), resumed.newModels.map { it.exactModelId }.toSet())
    assertEquals(setOf("resolver-new-model"), resumed.newModels.filter {
      it.provider == CloudProvider.OPENROUTER.name
    }.map { it.exactModelId }.toSet())
    assertTrue(resumed.disappeared.isNotEmpty())
    assertTrue(resumed.pendingResearch.isNotEmpty())

    val newRouterDiscovery = dataStore.data.first().resolverDiscoveriesList.single {
      it.provider == CloudProvider.OPENROUTER.name && it.exactModelId == "resolver-new-model"
    }
    resolver.completeResearch(newRouterDiscovery.researchTaskId, "{}", "[]", "[]")
    assertEquals(
      CloudResolverResearchStatus.COMPLETED.name,
      dataStore.data.first().resolverResearchTasksList.single { it.taskId == newRouterDiscovery.researchTaskId }.status,
    )

    val changed = resolver.runAll()
    assertEquals(CloudResolverStatus.COMPLETED, changed.status)
    val descriptionChange = changed.changes.single {
      it.provider == CloudProvider.OPENROUTER.name &&
        it.exactModelId == "resolver-new-model" && it.fieldPath == "description"
    }
    assertEquals("CHANGED", descriptionChange.observationKind)
    assertEquals("\"OpenRouter new\"", descriptionChange.previousValueJson)
    assertEquals("\"OpenRouter changed\"", descriptionChange.observedValueJson)

    val reverted = resolver.runAll()
    val revertEvent = reverted.changes.single {
      it.provider == CloudProvider.OPENROUTER.name &&
        it.exactModelId == "resolver-new-model" && it.fieldPath == "description"
    }
    assertNotEquals(descriptionChange.eventId, revertEvent.eventId)
    assertEquals("\"OpenRouter changed\"", revertEvent.previousValueJson)
    assertEquals("\"OpenRouter new\"", revertEvent.observedValueJson)

    val repeatedTransition = resolver.runAll().changes.single {
      it.provider == CloudProvider.OPENROUTER.name &&
        it.exactModelId == "resolver-new-model" && it.fieldPath == "description"
    }
    assertNotEquals(descriptionChange.eventId, repeatedTransition.eventId)
    assertFalse(descriptionChange.eventId == repeatedTransition.eventId)
    assertEquals(originalReviewedRecord, registry.find(CloudProvider.OPENROUTER, "openai/gpt-oss-safeguard-20b"))
    assertEquals(originalRegistryModelCount, registry.overview().records.size)
    file.delete()
  }

  @Test
  fun resumedPartialRunUsesFinalCompletionTimestamp(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-partial-time-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      scope = newTestDataStoreScope(),
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    val registry = CloudModelRegistryRepository(
      dataStore,
      CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )
    registry.initialize()
    compactResolverFixture(dataStore)
    var now = 1_000L
    val gemini = FixtureSource(
      CloudProvider.GEMINI_DEVELOPER,
      mutableListOf(Result.success(geminiCatalog("timestamp-gemini", "Timestamp Gemini"))),
    )
    val router = FixtureSource(
      CloudProvider.OPENROUTER,
      mutableListOf(
        Result.failure(CloudCatalogFetchException(CloudProvider.OPENROUTER, 503, "HTTP_ERROR", "fixture failure")),
        Result.success(openRouterCatalog("Timestamp Router")),
      ),
      beforeRetrieve = { call -> now = if (call == 1) 2_000L else 3_000L },
    )
    val resolver = CloudCatalogResolverRepository(dataStore, registry, gemini, router) { now }

    val partial = resolver.runAll()
    assertEquals(CloudResolverStatus.PARTIALLY_COMPLETED, partial.status)
    assertEquals(CloudResolverStatus.COMPLETED, partial.providers.single { it.provider == CloudProvider.GEMINI_DEVELOPER }.status)
    assertEquals(CloudResolverStatus.FAILED, partial.providers.single { it.provider == CloudProvider.OPENROUTER }.status)
    assertEquals(2_000L, partial.completedAtEpochMillis)
    assertEquals(2_000L, dataStore.data.first().resolverRunsList.single { it.runId == partial.runId }.completedAtEpochMillis)

    val resumed = resolver.resume(partial.runId)
    assertEquals(CloudResolverStatus.COMPLETED, resumed.status)
    assertEquals(3_000L, resumed.completedAtEpochMillis)
    assertEquals(3_000L, dataStore.data.first().resolverRunsList.single { it.runId == partial.runId }.completedAtEpochMillis)
    assertEquals(1, gemini.calls)
    assertEquals(2, router.calls)
    file.delete()
  }

  @Test
  fun partialRunFinalizationBoundsResumableAttemptsAndPreservesReferencedEvidence(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-partial-retention-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      scope = newTestDataStoreScope(),
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    val registry = CloudModelRegistryRepository(
      dataStore,
      CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )
    registry.initialize()
    // The retention assertions concern resolver-owned evidence, not the large seeded catalog.
    // Remove unrelated seed records and its compressed source archive before repeatedly
    // exercising the checkpoint/finalization path on the constrained emulator heap.
    compactResolverFixture(dataStore)
    val attemptCount = RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER + 2
    val stableGemini = geminiCatalog("retention-stable-gemini", "Retention stable Gemini")
    val gemini = FixtureSource(
      CloudProvider.GEMINI_DEVELOPER,
      MutableList(attemptCount + 1) { Result.success(stableGemini) },
    )
    val unavailable = CloudCatalogFetchException(
      CloudProvider.OPENROUTER, 503, "HTTP_ERROR", "fixture failure",
    )
    val openRouter = FixtureSource(
      CloudProvider.OPENROUTER,
      MutableList(attemptCount) { Result.failure(unavailable) },
    )
    val resolver = CloudCatalogResolverRepository(dataStore, registry, gemini, openRouter)

    val baseline = resolver.runProvider(CloudProvider.GEMINI_DEVELOPER)
    assertEquals(CloudResolverStatus.COMPLETED, baseline.status)
    val partialRuns = List(attemptCount) { resolver.runAll().also {
      assertEquals(CloudResolverStatus.PARTIALLY_COMPLETED, it.status)
    } }

    val retained = dataStore.data.first()
    val retainedPartialIds = retained.resolverRunsList
      .filter { it.status == CloudResolverStatus.PARTIALLY_COMPLETED.name }
      .map { it.runId }.toSet()
    assertEquals(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER + 1, retained.resolverRunsCount)
    assertEquals(setOf(baseline.runId) + partialRuns.takeLast(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER)
      .map { it.runId }.toSet(), retained.resolverRunsList.map { it.runId }.toSet())
    assertEquals(RESOLVER_RECENT_CHECKPOINTS_PER_PROVIDER, retainedPartialIds.size)
    assertTrue(retained.resolverSnapshotsList.isNotEmpty())
    assertTrue(retained.resolverObservationVersionsList.all { version ->
      retained.resolverSnapshotsList.any { it.snapshotId == version.sourceSnapshotId }
    })
    assertEquals(attemptCount + 1, gemini.calls)
    assertEquals(attemptCount, openRouter.calls)
    file.delete()
  }

  @Test
  fun resumingAllCompletedProvidersFinalizesInterruptedOverallRunIdempotently(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-resume-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      scope = newTestDataStoreScope(),
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    val registry = CloudModelRegistryRepository(
      dataStore,
      CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )
    registry.initialize()
    val gemini = FixtureSource(CloudProvider.GEMINI_DEVELOPER, mutableListOf(Result.success(geminiCatalog("new-gemini", "New Gemini"))))
    val openRouter = FixtureSource(CloudProvider.OPENROUTER, mutableListOf(Result.success(openRouterCatalog("New Router"))))
    val resolver = CloudCatalogResolverRepository(dataStore, registry, gemini, openRouter)

    val completed = resolver.runAll()
    val afterProviderCheckpoints = dataStore.data.first()
    val index = afterProviderCheckpoints.resolverRunsList.indexOfFirst { it.runId == completed.runId }
    val interrupted = afterProviderCheckpoints.resolverRunsList[index].toBuilder()
      .setStatus(CloudResolverStatus.RUNNING.name)
      .setCompletedAtEpochMillis(0)
      .clearReportJson()
      .build()
    dataStore.updateData { it.toBuilder().setResolverRuns(index, interrupted).build() }

    val resumed = resolver.resume(completed.runId)
    assertEquals(CloudResolverStatus.COMPLETED, resumed.status)
    assertTrue(resumed.completedAtEpochMillis != null)
    assertEquals(1, gemini.calls)
    assertEquals(1, openRouter.calls)
    val finalized = dataStore.data.first().resolverRunsList.single { it.runId == completed.runId }
    assertEquals(CloudResolverStatus.COMPLETED.name, finalized.status)
    assertTrue(finalized.completedAtEpochMillis > 0)
    assertEquals(2, finalized.providersCount)
    assertEquals(2, dataStore.data.first().resolverSnapshotsCount)
    assertTrue(finalized.reportJson.contains("COMPLETED"))

    val completionTime = finalized.completedAtEpochMillis
    val resumedAgain = resolver.resume(completed.runId)
    val finalizedAgain = dataStore.data.first().resolverRunsList.single { it.runId == completed.runId }
    assertEquals(CloudResolverStatus.COMPLETED, resumedAgain.status)
    assertEquals(completionTime, finalizedAgain.completedAtEpochMillis)
    assertEquals(1, gemini.calls)
    assertEquals(1, openRouter.calls)
    file.delete()
  }

  @Test
  fun firstLiveFetchMatchesSeededGeminiAndOpenRouterMetadataButDetectsRealChanges(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-first-live-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      scope = newTestDataStoreScope(),
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    val registry = CloudModelRegistryRepository(
      dataStore,
      CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )
    registry.initialize()
    compactResolverFixture(dataStore) {
      (it.provider == CloudProvider.GEMINI_DEVELOPER.name && it.exactModelId == "gemini-flash-latest") ||
        (it.provider == CloudProvider.OPENROUTER.name && it.exactModelId == "openai/gpt-oss-safeguard-20b")
    }
    val seededSafeguard = checkNotNull(
      registry.find(CloudProvider.OPENROUTER, "openai/gpt-oss-safeguard-20b")
    )

    fun geminiLive(description: String = "Latest release of Gemini Flash") = fetch(
      CloudProvider.GEMINI_DEVELOPER,
      listOf(CloudCatalogObservation(
        CloudProvider.GEMINI_DEVELOPER,
        "gemini-flash-latest",
        "fixture://gemini/models",
        """{"name":"models/gemini-flash-latest","displayName":"Gemini Flash Latest","description":"$description","inputTokenLimit":1048576,"outputTokenLimit":65536,"supportedGenerationMethods":["generateContent","countTokens","createCachedContent","batchGenerateContent"]}""",
        buildJsonObject {
          put("displayName", "Gemini Flash Latest")
          put("description", description)
          put("inputTokenLimit", 1048576)
          put("outputTokenLimit", 65536)
          put("supportedGenerationMethods", kotlinx.serialization.json.Json.parseToJsonElement("[\"batchGenerateContent\",\"countTokens\",\"createCachedContent\",\"generateContent\"]"))
          put("generationMethodsReported", true)
        },
      )),
    )

    fun openRouterLive(
      description: String = "gpt-oss-safeguard-20b is a safety reasoning model from OpenAI built upon gpt-oss-20b. This open-weight, 21B-parameter Mixture-of-Experts (MoE) model offers lower latency for safety tasks like content classification, LLM filtering, and trust...",
      includeSupportedParameters: Boolean = false,
    ) = fetch(
      CloudProvider.OPENROUTER,
      listOf(CloudCatalogObservation(
        CloudProvider.OPENROUTER,
        "openai/gpt-oss-safeguard-20b",
        "fixture://openrouter/models",
        """{"id":"openai/gpt-oss-safeguard-20b","name":"OpenAI: gpt-oss-safeguard-20b","description":"$description","architecture":{"provider":"openai","input_modalities":["text"],"output_modalities":["text"]},"context_length":131072,"top_provider":{"max_completion_tokens":65536}${if (includeSupportedParameters) ",\"supported_parameters\":[\"tools\"]" else ""}}""",
        buildJsonObject {
          put("displayName", "OpenAI: gpt-oss-safeguard-20b")
          put("description", description)
          put("providerAttribution", "openai")
          put("input_modalities", kotlinx.serialization.json.Json.parseToJsonElement("[\"text\"]"))
          put("output_modalities", kotlinx.serialization.json.Json.parseToJsonElement("[\"text\"]"))
          put("context_length", 131072)
          put("max_completion_tokens", 65536)
          put("pricing", JsonObject(emptyMap()))
          if (includeSupportedParameters) put("supported_parameters", kotlinx.serialization.json.Json.parseToJsonElement("[\"tools\"]"))
        },
      )),
    )

    val gemini = FixtureSource(CloudProvider.GEMINI_DEVELOPER, mutableListOf(
      Result.success(geminiLive()), Result.success(geminiLive("Updated Gemini Flash release description")),
      Result.success(geminiLive("Updated Gemini Flash release description")),
    ))
    val openRouter = FixtureSource(CloudProvider.OPENROUTER, mutableListOf(
      Result.success(openRouterLive()), Result.success(openRouterLive(includeSupportedParameters = true)),
      Result.success(openRouterLive(includeSupportedParameters = true)),
    ))
    val resolver = CloudCatalogResolverRepository(dataStore, registry, gemini, openRouter)

    val first = resolver.runAll()
    assertEquals(CloudResolverStatus.COMPLETED, first.status)
    assertTrue(first.newModels.isEmpty())
    val firstManifests = dataStore.data.first().resolverChangeManifestsList.filter { it.runId == first.runId }
    assertTrue(firstManifests.isEmpty())
    assertTrue(first.changes.isEmpty())
    assertEquals(setOf(CloudProvider.GEMINI_DEVELOPER, CloudProvider.OPENROUTER), first.providers.map { it.provider }.toSet())
    assertNotEquals(
      CloudCatalogFetchResult(CloudProvider.GEMINI_DEVELOPER, "fixture", 1L, emptyList(), listOf(
        CloudCatalogObservation(CloudProvider.GEMINI_DEVELOPER, "shared-exact-id", "fixture", "{}", buildJsonObject { put("displayName", "same") }),
      )).identityFingerprint,
      CloudCatalogFetchResult(CloudProvider.OPENROUTER, "fixture", 1L, emptyList(), listOf(
        CloudCatalogObservation(CloudProvider.OPENROUTER, "shared-exact-id", "fixture", "{}", buildJsonObject { put("displayName", "same") }),
      )).identityFingerprint,
    )
    assertNotEquals(
      CloudCatalogObservation(CloudProvider.GEMINI_DEVELOPER, "same", "fixture", "{}", buildJsonObject { put("displayName", "same") }).modelMetadataFingerprint,
      CloudCatalogObservation(CloudProvider.OPENROUTER, "same", "fixture", "{}", buildJsonObject { put("displayName", "same") }).modelMetadataFingerprint,
    )

    val second = resolver.runAll()
    val secondManifests = dataStore.data.first().resolverChangeManifestsList.filter { it.runId == second.runId }
    assertEquals(2, secondManifests.size)
    val descriptionChange = second.changes.single { it.provider == CloudProvider.GEMINI_DEVELOPER.name && it.fieldPath == "description" }
    assertEquals("CHANGED", descriptionChange.observationKind)
    assertEquals(setOf("gemini-flash-latest", "openai/gpt-oss-safeguard-20b"), second.changes.map { it.exactModelId }.toSet())
    assertTrue(second.changes.any {
      it.provider == CloudProvider.OPENROUTER.name && it.fieldPath == "supported_parameters" &&
        it.observationKind == "NEWLY_AVAILABLE"
    })

    val third = resolver.runAll()
    assertTrue(third.changes.isEmpty())
    assertTrue(dataStore.data.first().resolverChangeManifestsList.none { it.runId == third.runId })
    val registryManifests = registry.recentPickerManifests()
    val manifestToAcknowledge = registryManifests.first()
    registry.acknowledgePickerManifest(manifestToAcknowledge.manifestId)
    val acknowledgedAt = registry.recentPickerManifests().single { it.manifestId == manifestToAcknowledge.manifestId }.acknowledgedAtEpochMillis
    registry.acknowledgePickerManifest(manifestToAcknowledge.manifestId)
    assertEquals(acknowledgedAt, registry.recentPickerManifests().single { it.manifestId == manifestToAcknowledge.manifestId }.acknowledgedAtEpochMillis)
    val manifestToDismiss = registry.recentPickerManifests().first { it.manifestId != manifestToAcknowledge.manifestId }
    registry.dismissPickerManifest(manifestToDismiss.manifestId)
    val dismissedRecord = registry.recentPickerManifests().single { it.manifestId == manifestToDismiss.manifestId }
    assertTrue(dismissedRecord.dismissedAtEpochMillis > 0)
    assertEquals(0L, dismissedRecord.acknowledgedAtEpochMillis)

    // A fresh repository instance reads both lifecycle markers from the same durable DataStore;
    // neither dismissal nor acknowledgement deletes the historical manifest.
    val recreatedRegistry = CloudModelRegistryRepository(
      dataStore,
      CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )
    val restoredManifests = recreatedRegistry.recentPickerManifests()
    assertEquals(acknowledgedAt, restoredManifests.single { it.manifestId == manifestToAcknowledge.manifestId }.acknowledgedAtEpochMillis)
    assertEquals(dismissedRecord.dismissedAtEpochMillis, restoredManifests.single { it.manifestId == manifestToDismiss.manifestId }.dismissedAtEpochMillis)
    assertEquals(0L, restoredManifests.single { it.manifestId == manifestToDismiss.manifestId }.acknowledgedAtEpochMillis)
    assertEquals(3, gemini.calls)
    assertEquals(3, openRouter.calls)
    file.delete()
  }

  @Test
  fun rejectedManifestWriteDoesNotReturnSuccessAndRetryIsIdempotent(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "manifest-write-${UUID.randomUUID()}.pb")
    val backing = DataStoreFactory.create(
      scope = newTestDataStoreScope(),
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    var rejectWrites = false
    val store = object : DataStore<CloudModelRegistryData> by backing {
      override suspend fun updateData(transform: suspend (CloudModelRegistryData) -> CloudModelRegistryData): CloudModelRegistryData {
        if (rejectWrites) throw java.io.IOException("Simulated DataStore write failure")
        return backing.updateData(transform)
      }
    }
    val registry = CloudModelRegistryRepository(store, CloudModelRegistrySeedSource {
      context.assets.open("cloud_model_registry_seed.bin")
    })
    val resolver = CloudCatalogResolverRepository(store, registry,
      RepeatSource(geminiCatalog("manifest-write-model", "Manifest test")),
      RepeatSource(openRouterCatalog("Unused")),
    )
    resolver.runProvider(CloudProvider.GEMINI_DEVELOPER)
    val original = registry.recentPickerManifests().single()
    rejectWrites = true
    assertTrue(runCatching { registry.dismissPickerManifest(original.manifestId) }.exceptionOrNull() is java.io.IOException)
    assertTrue(runCatching { registry.acknowledgePickerManifest(original.manifestId) }.exceptionOrNull() is java.io.IOException)
    assertEquals(original, registry.recentPickerManifests().single())
    rejectWrites = false
    val dismissed = registry.dismissPickerManifest(original.manifestId)
    assertTrue(dismissed.isDismissed)
    assertFalse(dismissed.isAcknowledged)
    assertEquals(dismissed, registry.dismissPickerManifest(original.manifestId))
    val acknowledged = registry.acknowledgePickerManifest(original.manifestId)
    assertTrue(acknowledged.isAcknowledged)
    assertEquals(acknowledged, registry.acknowledgePickerManifest(original.manifestId))
    assertNull(selectRecentPickerManifestForReopen(registry.recentPickerManifests()))
    file.delete()
  }

  @Test
  fun providerScopedRunDoesNotRetrieveOrCheckpointOtherProviders(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-provider-scope-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      scope = newTestDataStoreScope(),
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    val registry = CloudModelRegistryRepository(
      dataStore,
      CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )
    registry.initialize()
    val gemini = FixtureSource(CloudProvider.GEMINI_DEVELOPER, mutableListOf(
      Result.success(geminiCatalog("scoped-gemini-model", "Scoped Gemini")),
    ))
    val router = FixtureSource(CloudProvider.OPENROUTER, mutableListOf(
      Result.success(openRouterCatalog("Should not be fetched")),
    ))
    val resolver = CloudCatalogResolverRepository(dataStore, registry, gemini, router)

    val report = resolver.runProvider(CloudProvider.GEMINI_DEVELOPER)
    val state = dataStore.data.first()
    assertEquals(CloudResolverStatus.COMPLETED, report.status)
    assertEquals(setOf(CloudProvider.GEMINI_DEVELOPER), report.providers.map { it.provider }.toSet())
    assertEquals(1, gemini.calls)
    assertEquals(0, router.calls)
    assertEquals(1, state.resolverSnapshotsCount)
    assertEquals(setOf(CloudProvider.GEMINI_DEVELOPER.name), state.resolverChangeManifestsList
      .filter { it.runId == report.runId }.map { it.provider }.toSet())
    file.delete()
  }

  @Test
  fun pickerRefreshCommitsOneSharedResultAndKeepsBothCachesOnIncompleteRetrieval(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-picker-${UUID.randomUUID()}.pb")
    val store = DataStoreFactory.create(
      scope = newTestDataStoreScope(),
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    val registry = CloudModelRegistryRepository(store, CloudModelRegistrySeedSource {
      context.assets.open("cloud_model_registry_seed.bin")
    })
    val cache = mutableMapOf<String, String>()
    val catalogStore = java.lang.reflect.Proxy.newProxyInstance(
      javaClass.classLoader,
      arrayOf(com.google.ai.edge.gallery.data.DataStoreRepository::class.java),
    ) { _, method, args ->
      when (method.name) {
        "saveCloudCatalogSnapshot" -> { cache[args[0] as String] = args[1] as String; Unit }
        "readCloudCatalogSnapshot" -> cache[args[0] as String]
        else -> error("Unexpected cache operation: ${method.name}")
      }
    } as com.google.ai.edge.gallery.data.DataStoreRepository
    val complete = openRouterCatalog("complete")
    val router = FixtureSource(CloudProvider.OPENROUTER, mutableListOf(
      Result.success(complete), Result.success(complete.copy(isComplete = false)),
    ))
    val gemini = FixtureSource(CloudProvider.GEMINI_DEVELOPER, mutableListOf(
      Result.success(geminiCatalog("picker-gemini", "Picker Gemini")),
    ))
    val credentials = object : CloudCredentialStore by noCredentials {
      override fun getApiKey(provider: CloudProvider) = "fixture-key"
    }
    val catalog = CloudModelCatalogRepository(credentials, catalogStore, registry,
      CloudCatalogResolverRepository(store, registry, gemini, router))
    catalog.refresh(CloudProvider.GEMINI_DEVELOPER)
    val projected = catalog.refresh(CloudProvider.OPENROUTER)
    val before = store.data.first()
    val checkpoint = before.resolverSnapshotsList.single { it.provider == CloudProvider.OPENROUTER.name }
    assertEquals(1, router.calls)
    assertEquals(1, gemini.calls)
    assertEquals(complete.observations.map { it.exactModelId }, projected.models.map { it.id })
    assertEquals(complete.retrievedAtEpochMillis, projected.fetchedAtEpochMillis)
    assertEquals(complete.identityFingerprint, checkpoint.identityFingerprint)
    assertEquals(complete.metadataFingerprint, checkpoint.metadataFingerprint)
    assertEquals(CloudCatalogFingerprint.snapshot(complete.provider, complete.rawResponsePages), checkpoint.contentFingerprint)
    assertTrue(projected.changeManifestId != null)
    val cachedBefore = cache.toMap()
    val failure = runCatching { catalog.refresh(CloudProvider.OPENROUTER) }.exceptionOrNull()
    assertTrue(failure is CloudProviderException)
    val after = store.data.first()
    assertEquals(2, router.calls)
    assertEquals(1, gemini.calls)
    assertEquals(before.resolverSnapshotsList, after.resolverSnapshotsList)
    assertEquals(before.resolverObservationVersionsList, after.resolverObservationVersionsList)
    assertEquals(before.resolverModelPresenceList, after.resolverModelPresenceList)
    assertEquals(before.resolverChangesList, after.resolverChangesList)
    assertEquals(before.resolverChangeManifestsList, after.resolverChangeManifestsList)
    assertEquals(cachedBefore, cache)
    file.delete()
  }

  @Test
  fun incompleteProviderCatalogDoesNotRecordDisappearanceOrDiscardOtherProviderSuccess(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-incomplete-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      scope = newTestDataStoreScope(),
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    val registry = CloudModelRegistryRepository(
      dataStore,
      CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )
    registry.initialize()
    val initialRegistryModelCount = registry.overview().records.size
    val gemini = FixtureSource(CloudProvider.GEMINI_DEVELOPER, mutableListOf(
      Result.success(geminiCatalog("new-gemini-model", "New Gemini")),
      Result.success(geminiCatalog("second-gemini-model", "Second Gemini")),
    ))
    val partialRouter = CloudCatalogFetchResult(
      CloudProvider.OPENROUTER,
      "fixture://openrouter",
      System.currentTimeMillis(),
      listOf("partial page 1"),
      listOf(CloudCatalogObservation(
        CloudProvider.OPENROUTER, "resolver-new-model", "fixture://openrouter", "{}",
        buildJsonObject { put("displayName", "Partial only") },
      )),
      isComplete = false,
    )
    val router = FixtureSource(CloudProvider.OPENROUTER, mutableListOf(
      Result.success(openRouterCatalog("Known complete")),
      Result.success(partialRouter),
    ))
    val resolver = CloudCatalogResolverRepository(dataStore, registry, gemini, router)

    val baseline = resolver.runAll()
    assertEquals(CloudResolverStatus.COMPLETED, baseline.status)
    assertTrue(baseline.disappeared.isNotEmpty())
    val knownGemini = baseline.disappeared.any { it.provider == CloudProvider.GEMINI_DEVELOPER.name }
    assertTrue(knownGemini)
    val snapshotsBeforeIncompleteRun = dataStore.data.first().resolverSnapshotsCount
    val previousRouterLastSeen = dataStore.data.first().resolverModelPresenceList.single {
      it.provider == CloudProvider.OPENROUTER.name && it.exactModelId == "resolver-new-model"
    }.lastSuccessfulObservedAtEpochMillis

    val incompleteResolver = CloudCatalogResolverRepository(dataStore, registry, gemini, router)
    val incomplete = incompleteResolver.runAll()
    assertEquals(CloudResolverStatus.PARTIALLY_COMPLETED, incomplete.status)
    assertTrue(incomplete.providers.single { it.provider == CloudProvider.OPENROUTER }.status != CloudResolverStatus.COMPLETED)
    assertFalse(incomplete.disappeared.any { it.provider == CloudProvider.OPENROUTER.name })
    assertTrue(dataStore.data.first().resolverChangeManifestsList.none {
      it.runId == incomplete.runId && it.provider == CloudProvider.OPENROUTER.name
    })
    assertEquals(snapshotsBeforeIncompleteRun + 1, dataStore.data.first().resolverSnapshotsCount)
    assertTrue(dataStore.data.first().resolverModelPresenceList.any {
      it.provider == CloudProvider.GEMINI_DEVELOPER.name && it.exactModelId == "second-gemini-model" &&
        it.status == CloudResolverPresenceStatus.PRESENT.name
    })
    assertEquals(previousRouterLastSeen, dataStore.data.first().resolverModelPresenceList.single {
      it.provider == CloudProvider.OPENROUTER.name && it.exactModelId == "resolver-new-model"
    }.lastSuccessfulObservedAtEpochMillis)
    assertEquals(initialRegistryModelCount, registry.overview().records.size)
    file.delete()
  }

  private class RepeatSource(private val result: CloudCatalogFetchResult) : CloudCatalogResolverSource {
    override val provider = result.provider
    override val sourceUrl = result.sourceUrl
    override suspend fun retrieve(): CloudCatalogFetchResult = result
  }

  private fun storageBreakdown(state: CloudModelRegistryData): String = listOf(
    "total=${state.serializedSize}",
    "archive=${state.sourceArtifactsArchiveGzip.size()}",
    "importedRecords=${state.recordsList.sumOf { it.serializedSize }}",
    "baselineCatalogs=${state.providerCatalogsList.sumOf { it.serializedSize }}",
    "experienceDecisionsWithinRecords=${state.recordsList.sumOf { record -> record.experienceDecisionsList.sumOf { it.serializedSize } }}",
    "reviewCases=${state.reviewCasesList.sumOf { it.serializedSize }}",
    "proposals=${state.proposedChangesList.sumOf { it.serializedSize }}",
    "canonicalHistory=${state.historyList.sumOf { it.serializedSize }}",
    "presence=${state.resolverModelPresenceList.sumOf { it.serializedSize }}",
    "manifests=${state.resolverChangeManifestsList.sumOf { it.serializedSize }}",
    "snapshots=${state.resolverSnapshotsList.sumOf { it.serializedSize }}",
    "legacyObservationJson=${state.resolverSnapshotsList.sumOf { it.observationsJson.toByteArray(Charsets.UTF_8).size }}",
    "observationVersions=${state.resolverObservationVersionsList.sumOf { it.serializedSize }}",
    "runs=${state.resolverRunsList.sumOf { it.serializedSize }}",
    "events=${state.resolverChangesList.sumOf { it.serializedSize }}",
    "discoveries=${state.resolverDiscoveriesList.sumOf { it.serializedSize }}",
    "research=${state.resolverResearchTasksList.sumOf { it.serializedSize }}",
  ).joinToString(",")

  private fun geminiCatalog(newId: String, newName: String): CloudCatalogFetchResult {
    return fetch(CloudProvider.GEMINI_DEVELOPER, listOf(
      CloudCatalogObservation(
        CloudProvider.GEMINI_DEVELOPER,
        newId,
        "fixture://gemini",
        """{"id":"$newId"}""",
        buildJsonObject { put("displayName", newName); put("description", "New model") },
      ),
    ))
  }

  private fun openRouterCatalog(newDescription: String): CloudCatalogFetchResult {
    return fetch(CloudProvider.OPENROUTER, listOf(
      CloudCatalogObservation(
        CloudProvider.OPENROUTER,
        "resolver-new-model",
        "fixture://openrouter",
        """{"id":"resolver-new-model"}""",
        buildJsonObject {
          put("displayName", "Resolver new model")
          put("description", newDescription)
          put("providerAttribution", "fixture")
        },
      ),
    ))
  }

  private fun fetch(provider: CloudProvider, observations: List<CloudCatalogObservation>) = CloudCatalogFetchResult(
    provider,
    "fixture://${provider.name.lowercase()}",
    System.currentTimeMillis(),
    listOf(when (provider) {
      CloudProvider.GEMINI_DEVELOPER -> kotlinx.serialization.json.buildJsonObject {
        put("models", kotlinx.serialization.json.JsonArray(observations.map { observation ->
          val raw = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(observation.rawModelJson) as JsonObject }
            .getOrElse { JsonObject(emptyMap()) }
          kotlinx.serialization.json.buildJsonObject {
            raw.forEach { (key, value) -> put(key, value) }
            if ("name" !in raw) put("name", "models/${observation.exactModelId}")
            put("fixture_fields", observation.fields)
          }
        }))
      }.toString()
      CloudProvider.OPENROUTER -> kotlinx.serialization.json.buildJsonObject {
        put("data", kotlinx.serialization.json.JsonArray(observations.map { observation ->
          val raw = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(observation.rawModelJson) as JsonObject }
            .getOrElse { JsonObject(emptyMap()) }
          kotlinx.serialization.json.buildJsonObject {
            raw.forEach { (key, value) -> put(key, value) }
            if ("id" !in raw) put("id", observation.exactModelId)
            put("fixture_fields", observation.fields)
          }
        }))
        put("total_count", observations.size)
        put("links", kotlinx.serialization.json.buildJsonObject { put("next", kotlinx.serialization.json.JsonNull) })
      }.toString()
    }),
    observations,
    isComplete = true,
  )

  private class FixtureSource(
    override val provider: CloudProvider,
    private val results: MutableList<Result<CloudCatalogFetchResult>>,
    private val beforeRetrieve: (Int) -> Unit = {},
  ) : CloudCatalogResolverSource {
    override val sourceUrl: String = "fixture://${provider.name.lowercase()}"
    var calls: Int = 0
      private set

    override suspend fun retrieve(): CloudCatalogFetchResult {
      calls++
      beforeRetrieve(calls)
      return results.removeAt(0).getOrThrow()
    }
  }
}
