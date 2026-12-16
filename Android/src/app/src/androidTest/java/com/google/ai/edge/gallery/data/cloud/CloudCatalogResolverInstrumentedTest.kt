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

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.ai.edge.gallery.CloudModelRegistrySerializer
import com.google.ai.edge.gallery.proto.CloudModelRegistryData
import java.io.File
import java.util.ArrayDeque
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudCatalogResolverInstrumentedTest {
  @Test
  fun providerCheckpointsResumeWithoutRefetchingSuccessAndPreserveReviewedRegistry(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-test-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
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
    assertEquals(503, registry.overview().records.size)
    file.delete()
  }

  @Test
  fun resumedPartialRunUsesFinalCompletionTimestamp(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-partial-time-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    val registry = CloudModelRegistryRepository(
      dataStore,
      CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )
    registry.initialize()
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
  fun resumingAllCompletedProvidersFinalizesInterruptedOverallRunIdempotently(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-resume-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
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
      serializer = CloudModelRegistrySerializer,
      produceFile = { file },
    )
    val registry = CloudModelRegistryRepository(
      dataStore,
      CloudModelRegistrySeedSource { context.assets.open("cloud_model_registry_seed.bin") },
    )
    registry.initialize()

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
        """{"id":"openai/gpt-oss-safeguard-20b","name":"OpenAI: gpt-oss-safeguard-20b","description":"$description","architecture":{"provider":"openai","input_modalities":["text"],"output_modalities":["text"]},"context_length":131072,"top_provider":{"max_completion_tokens":65536},"pricing":{"prompt":"0.00000017","completion":"0.00000036"}${if (includeSupportedParameters) ",\"supported_parameters\":[\"tools\"]" else ""}}""",
        buildJsonObject {
          put("displayName", "OpenAI: gpt-oss-safeguard-20b")
          put("description", description)
          put("providerAttribution", "openai")
          put("input_modalities", kotlinx.serialization.json.Json.parseToJsonElement("[\"text\"]"))
          put("output_modalities", kotlinx.serialization.json.Json.parseToJsonElement("[\"text\"]"))
          put("context_length", 131072)
          put("max_completion_tokens", 65536)
          put("pricing", kotlinx.serialization.json.Json.parseToJsonElement("{\"prompt\":0.17,\"completion\":0.36}"))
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
    // The two-model synthetic fixture is marked complete, so other seeded entries correctly
    // appear disappeared; constrain this assertion to the seeded identities under comparison.
    assertFalse(
      "Seed comparison changes: ${first.changes.map { "${it.provider}/${it.exactModelId}:${it.fieldPath}:${it.previousValueJson}->${it.observedValueJson}" }}",
      first.changes.any {
        it.fieldPath != "catalog_presence" &&
          it.exactModelId in setOf("gemini-flash-latest", "openai/gpt-oss-safeguard-20b")
      },
    )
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
    val descriptionChange = second.changes.single { it.provider == CloudProvider.GEMINI_DEVELOPER.name && it.fieldPath == "description" }
    assertEquals("CHANGED", descriptionChange.observationKind)
    assertEquals(setOf("gemini-flash-latest", "openai/gpt-oss-safeguard-20b"), second.changes.map { it.exactModelId }.toSet())
    assertTrue(second.changes.any {
      it.provider == CloudProvider.OPENROUTER.name && it.fieldPath == "supported_parameters" &&
        it.observationKind == "NEWLY_AVAILABLE"
    })

    val third = resolver.runAll()
    assertTrue(third.changes.isEmpty())
    assertEquals(3, gemini.calls)
    assertEquals(3, openRouter.calls)
    file.delete()
  }

  @Test
  fun incompleteProviderCatalogDoesNotRecordDisappearanceOrDiscardOtherProviderSuccess(): Unit = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File(context.cacheDir, "resolver-incomplete-${UUID.randomUUID()}.pb")
    val dataStore: DataStore<CloudModelRegistryData> = DataStoreFactory.create(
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
    listOf("fixture-response-${observations.size}"),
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
