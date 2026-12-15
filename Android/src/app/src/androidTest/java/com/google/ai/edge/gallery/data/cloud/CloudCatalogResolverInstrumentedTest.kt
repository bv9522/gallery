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
  fun providerCheckpointsResumeWithoutRefetchingSuccessAndPreserveReviewedRegistry() = runBlocking {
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
    assertEquals(setOf("new-gemini-model"), resumed.newModels.map { it.exactModelId }.toSet())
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
  )

  private class FixtureSource(
    override val provider: CloudProvider,
    private val results: MutableList<Result<CloudCatalogFetchResult>>,
  ) : CloudCatalogResolverSource {
    override val sourceUrl: String = "fixture://${provider.name.lowercase()}"
    var calls: Int = 0
      private set

    override suspend fun retrieve(): CloudCatalogFetchResult {
      calls++
      return results.removeAt(0).getOrThrow()
    }
  }
}
