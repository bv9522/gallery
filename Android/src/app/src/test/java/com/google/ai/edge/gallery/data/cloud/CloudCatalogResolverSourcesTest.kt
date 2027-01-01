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

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudCatalogResolverSourcesTest {
  @Test
  fun geminiRetainsEveryPageAndUsesExactProviderIdentity() = runBlocking {
    val bodies = listOf(
      """{"models":[{"name":"models/gemini-a","displayName":"A","inputTokenLimit":100,"supportedGenerationMethods":["generateContent"]}],"nextPageToken":"next"}""",
      """{"models":[{"name":"models/gemini-b","displayName":"B","supportedGenerationMethods":[] }]}""",
    )
    val requests = mutableListOf<String?>()
    val client = HttpClient(MockEngine { request ->
      requests += request.url.parameters["pageToken"]
      respond(bodies[requests.size - 1], HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val result = GeminiCloudCatalogResolverSource(client, TestCredentials("test-key")).retrieve()
      assertEquals(listOf(null, "next"), requests)
      assertEquals(listOf("gemini-a", "gemini-b"), result.observations.map { it.exactModelId })
      assertEquals(bodies, result.rawResponsePages)
      assertEquals("true", result.observations.first().fields["generationMethodsReported"].toString())
      assertEquals("[]", result.observations.last().fields["supportedGenerationMethods"].toString())
      assertEquals(
        CloudModelRegistrySnapshotFingerprint.sha256(
          setOf("GEMINI_DEVELOPER" to "gemini-a", "GEMINI_DEVELOPER" to "gemini-b")
        ),
        result.identityFingerprint,
      )
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiRejectsEmptyCatalogsRepeatedTokensAndDuplicateIds() = runBlocking {
    assertFetchError("""{"models":[]}""", "EMPTY_CATALOG")
    assertFetchError("""{"models":[{"name":"models/a"},{"name":"models/a"}]}""", "INVALID_IDENTITY_SET")

    var calls = 0
    val client = HttpClient(MockEngine {
      calls++
      respond(
        """{"models":[{"name":"models/a"}],"nextPageToken":"again"}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val failure = runCatching { GeminiCloudCatalogResolverSource(client, TestCredentials("test-key")).retrieve() }.exceptionOrNull()
      assertTrue(failure is CloudCatalogFetchException)
      assertEquals("INCOMPLETE_PAGINATION", (failure as CloudCatalogFetchException).safeCode)
      assertEquals(2, calls)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterNormalizesComparableFieldsButRetainsVerbatimBody() = runBlocking {
    val body = """{"data":[{"id":"org/model-exact","name":"Example","description":"Description","architecture":{"provider":"org","input_modalities":["text","image"],"output_modalities":["text"]},"context_length":64000,"top_provider":{"max_completion_tokens":4096},"pricing":{"prompt":"0.000001","completion":"0.000002","audio":"0.000003","audio_output":"0.000004","image":"0.000005"},"supported_parameters":["tools","response_format"]}],"total_count":1,"links":{"next":null}}"""
    val client = HttpClient(MockEngine { request ->
      assertEquals("all", request.url.parameters["output_modalities"])
      assertEquals("1000", request.url.parameters["limit"])
      assertEquals("0", request.url.parameters["offset"])
      respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val result = OpenRouterCloudCatalogResolverSource(client, TestCredentials(null)).retrieve()
      val model = result.observations.single()
      assertEquals("org/model-exact", model.exactModelId)
      assertEquals(body, result.rawResponsePages.single())
      assertEquals("org", model.fields["providerAttribution"].toString().trim('"'))
      assertEquals("[\"image\",\"text\"]", model.fields["input_modalities"].toString())
      assertEquals("64000", model.fields["context_length"].toString())
      assertEquals("4096", model.fields["max_completion_tokens"].toString())
      val pricing = model.fields["pricing"] as JsonObject
      assertEquals("1", pricing["prompt"]?.toString())
      assertEquals("2", pricing["completion"]?.toString())
      assertEquals("3", pricing["audio"]?.toString())
      assertEquals("4", pricing["audio_output"]?.toString())
      assertEquals("5", pricing["image"]?.toString())
      assertTrue(model.fields.containsKey("supported_parameters"))
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterPricingNormalizationRetainsUnknownFutureRateKeys() {
    val raw = kotlinx.serialization.json.Json.parseToJsonElement(
      """{"prompt":"0.000001","completion":"0.000002","audio":"0.000003","future_unit":"0.000004"}"""
    )
    val normalized = normalizeOpenRouterPricing(raw) as JsonObject

    assertEquals(setOf("prompt", "completion", "audio", "future_unit"), normalized.keys)
    assertEquals("1", normalized["prompt"]?.toString())
    assertEquals("2", normalized["completion"]?.toString())
    assertEquals("3", normalized["audio"]?.toString())
    // Unknown future dimensions remain intact rather than being discarded or assigned guessed units.
    assertEquals("\"0.000004\"", normalized["future_unit"]?.toString())
  }

  @Test
  fun openRouterRejectsEmptyAndDuplicateCatalogs() = runBlocking {
    assertOpenRouterFetchError("""{"data":[],"total_count":0,"links":{"next":null}}""", "EMPTY_CATALOG")
    assertOpenRouterFetchError("""{"data":[{"id":"same"},{"id":"same"}],"total_count":2,"links":{"next":null}}""", "INCOMPLETE_PAGINATION")
    assertOpenRouterFetchError("""{"data":[{"id":"present"}],"total_count":2,"links":{"next":null}}""", "INCOMPLETE_CATALOG")
    assertOpenRouterFetchError("""{"data":[{"id":"present"}],"total_count":1}""", "INCOMPLETE_CATALOG")
  }

  @Test
  fun openRouterRetrievesEveryPageAndRejectsRepeatedOrInterruptedPagination() = runBlocking {
    val pageBodies = listOf(
      """{"data":[{"id":"first"},{"id":"second"}],"total_count":3,"links":{"next":"/api/v1/models?output_modalities=all&offset=2&limit=1000"}}""",
      """{"data":[{"id":"third"}],"total_count":3,"links":{"next":null}}""",
    )
    val requestedOffsets = mutableListOf<String?>()
    val client = HttpClient(MockEngine { request ->
      requestedOffsets += request.url.parameters["offset"]
      respond(pageBodies[requestedOffsets.size - 1], HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val result = OpenRouterCloudCatalogResolverSource(client, TestCredentials(null)).retrieve()
      assertEquals(listOf("0", "2"), requestedOffsets)
      assertEquals(listOf("first", "second", "third"), result.observations.map { it.exactModelId })
      assertEquals(pageBodies, result.rawResponsePages)
    } finally {
      client.close()
    }

    val repeatedPage = HttpClient(MockEngine { request ->
      val body = if (request.url.parameters["offset"] == "0") {
        """{"data":[{"id":"same"}],"total_count":2,"links":{"next":"/api/v1/models?output_modalities=all&limit=1000&offset=1"}}"""
      } else {
        """{"data":[{"id":"same"}],"total_count":2,"links":{"next":null}}"""
      }
      respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val failure = runCatching { OpenRouterCloudCatalogResolverSource(repeatedPage, TestCredentials(null)).retrieve() }.exceptionOrNull()
      assertTrue(failure is CloudCatalogFetchException)
      assertEquals("INCOMPLETE_PAGINATION", (failure as CloudCatalogFetchException).safeCode)
    } finally {
      repeatedPage.close()
    }

    var calls = 0
    val interrupted = HttpClient(MockEngine {
      calls++
      if (calls == 1) {
        respond(pageBodies.first(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
      } else {
        respond("unavailable", HttpStatusCode.ServiceUnavailable)
      }
    })
    try {
      val failure = runCatching { OpenRouterCloudCatalogResolverSource(interrupted, TestCredentials(null)).retrieve() }.exceptionOrNull()
      assertTrue(failure is CloudCatalogFetchException)
      assertEquals("HTTP_ERROR", (failure as CloudCatalogFetchException).safeCode)
      assertEquals(2, calls)
    } finally {
      interrupted.close()
    }
  }

  @Test
  fun fingerprintsAreOrderIndependentAndIdentityRemainsExactAndProviderAware() {
    val first = CloudCatalogFetchResult(
      CloudProvider.OPENROUTER,
      "fixture",
      1L,
      emptyList(),
      listOf(observation("OpenAI/Model"), observation("openai/model")),
    )
    val reordered = first.copy(observations = first.observations.reversed())
    val changedCase = first.copy(observations = listOf(observation("openai/model")))
    assertEquals(first.identityFingerprint, reordered.identityFingerprint)
    assertEquals(first.metadataFingerprint, reordered.metadataFingerprint)
    assertFalse(first.identityFingerprint == changedCase.identityFingerprint)
    assertFalse(first.metadataFingerprint == changedCase.metadataFingerprint)
    val sameIdDifferentProvider = CloudCatalogFetchResult(
      CloudProvider.GEMINI_DEVELOPER,
      "fixture",
      1L,
      emptyList(),
      listOf(CloudCatalogObservation(
        CloudProvider.GEMINI_DEVELOPER, "OpenAI/Model", "fixture", "{}", buildJsonObject { put("displayName", "Example") },
      )),
    )
    assertFalse(first.identityFingerprint == sameIdDifferentProvider.identityFingerprint)
    assertFalse(first.metadataFingerprint == sameIdDifferentProvider.metadataFingerprint)
  }

  private suspend fun assertFetchError(body: String, expectedCode: String) {
    val client = HttpClient(MockEngine {
      respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val failure = runCatching {
        GeminiCloudCatalogResolverSource(client, TestCredentials("test-key")).retrieve()
      }.exceptionOrNull()
      assertTrue(failure is CloudCatalogFetchException)
      assertEquals(expectedCode, (failure as CloudCatalogFetchException).safeCode)
    } finally {
      client.close()
    }
  }

  private suspend fun assertOpenRouterFetchError(body: String, expectedCode: String) {
    val client = HttpClient(MockEngine {
      respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val failure = runCatching { OpenRouterCloudCatalogResolverSource(client, TestCredentials(null)).retrieve() }.exceptionOrNull()
      assertTrue(failure is CloudCatalogFetchException)
      assertEquals(expectedCode, (failure as CloudCatalogFetchException).safeCode)
    } finally {
      client.close()
    }
  }

  private fun observation(id: String) = CloudCatalogObservation(
    CloudProvider.OPENROUTER,
    id,
    "fixture",
    "{}",
    buildJsonObject { put("displayName", "Example") },
  )

  private class TestCredentials(private val key: String?) : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? = key
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }
}
