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
import org.junit.Assert.assertEquals
import org.junit.Test

class CloudRuntimeAccountEligibilityTest {
  @Test
  fun geminiExactModelMustAppearInCompleteKeyScopedCatalog() = runBlocking {
    val client = HttpClient(MockEngine { request ->
      assertEquals("runtime-secret", request.headers["x-goog-api-key"])
      assertEquals("1000", request.url.parameters["pageSize"])
      respond(
        """{"models":[{"name":"models/gemini-allowed"},{"name":"models/gemini-other"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val checker = ProviderCloudRuntimeAccountEligibilityChecker(client)
      assertEquals(CapabilitySupport.SUPPORTED,
        checker.check(CloudProvider.GEMINI_DEVELOPER, "gemini-allowed", "runtime-secret"))
      assertEquals(CapabilitySupport.UNSUPPORTED,
        checker.check(CloudProvider.GEMINI_DEVELOPER, "gemini-absent", "runtime-secret"))
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiVideoGenerationAccountEligibilityRequiresExactOmniModelListing() = runBlocking {
    val client = HttpClient(MockEngine { request ->
      assertEquals("runtime-secret", request.headers["x-goog-api-key"])
      respond(
        """{"models":[{"name":"models/gemini-omni-1.2-flash"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val checker = ProviderCloudRuntimeAccountEligibilityChecker(client)
      assertEquals(
        CapabilitySupport.SUPPORTED,
        checker.check(
          CloudProvider.GEMINI_DEVELOPER,
          "gemini-omni-1.2-flash",
          "runtime-secret",
          CloudOperation.VIDEO_GENERATION,
        ),
      )
      assertEquals(
        CapabilitySupport.UNSUPPORTED,
        checker.check(
          CloudProvider.GEMINI_DEVELOPER,
          "gemini-omni-1.1-flash",
          "runtime-secret",
          CloudOperation.VIDEO_GENERATION,
        ),
      )
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiPaginationFailureAndMalformedCatalogRemainUnknown() = runBlocking {
    var page = 0
    val client = HttpClient(MockEngine { request ->
      page++
      if (page == 1) {
        assertEquals(null, request.url.parameters["pageToken"])
        respond(
          """{"models":[{"name":"models/gemini-allowed"}],"nextPageToken":"next"}""",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")),
        )
      } else {
        assertEquals("next", request.url.parameters["pageToken"])
        respond("not-json", HttpStatusCode.OK)
      }
    })
    try {
      val checker = ProviderCloudRuntimeAccountEligibilityChecker(client)
      assertEquals(CapabilitySupport.UNKNOWN,
        checker.check(CloudProvider.GEMINI_DEVELOPER, "gemini-allowed", "runtime-secret"))
      assertEquals(2, page)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterRequiresCompleteAuthenticatedUserFilteredCatalog() = runBlocking {
    val requests = mutableListOf<String>()
    val client = HttpClient(MockEngine { request ->
      requests += request.url.toString()
      assertEquals("Bearer runtime-secret", request.headers[HttpHeaders.Authorization])
      assertEquals("all", request.url.parameters["output_modalities"])
      respond(
        """{"data":[{"id":"vendor/allowed"},{"id":"vendor/multimodal"}],"total_count":2,"links":{"next":null}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val checker = ProviderCloudRuntimeAccountEligibilityChecker(client)
      assertEquals(CapabilitySupport.SUPPORTED,
        checker.check(CloudProvider.OPENROUTER, "vendor/allowed", "runtime-secret"))
      assertEquals(CapabilitySupport.UNSUPPORTED,
        checker.check(CloudProvider.OPENROUTER, "vendor/absent", "runtime-secret"))
      assertEquals(2, requests.size)
    } finally {
      client.close()
    }
  }

  @Test
  fun embeddingAccountEligibilityUsesExactEmbeddingMethodAndUserFilteredModality() = runBlocking {
    var geminiMethod = "embedContent"
    val geminiClient = HttpClient(MockEngine { request ->
      assertEquals("runtime-secret", request.headers["x-goog-api-key"])
      respond(
        """{"models":[{"name":"models/gemini-embedding-2","supportedGenerationMethods":["$geminiMethod"]}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val checker = ProviderCloudRuntimeAccountEligibilityChecker(geminiClient)
      assertEquals(
        CapabilitySupport.SUPPORTED,
        checker.check(
          CloudProvider.GEMINI_DEVELOPER,
          "gemini-embedding-2",
          "runtime-secret",
          CloudOperation.EMBEDDINGS,
        ),
      )
      geminiMethod = "generateContent"
      assertEquals(
        CapabilitySupport.UNSUPPORTED,
        checker.check(
          CloudProvider.GEMINI_DEVELOPER,
          "gemini-embedding-2",
          "runtime-secret",
          CloudOperation.EMBEDDINGS,
        ),
      )
    } finally {
      geminiClient.close()
    }

    val openRouterClient = HttpClient(MockEngine { request ->
      assertEquals("embeddings", request.url.parameters["output_modalities"])
      assertEquals("Bearer runtime-secret", request.headers[HttpHeaders.Authorization])
      respond(
        """{"data":[{"id":"vendor/embed"}],"total_count":1,"links":{"next":null}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val checker = ProviderCloudRuntimeAccountEligibilityChecker(openRouterClient)
      assertEquals(
        CapabilitySupport.SUPPORTED,
        checker.check(
          CloudProvider.OPENROUTER,
          "vendor/embed",
          "runtime-secret",
          CloudOperation.EMBEDDINGS,
        ),
      )
    } finally {
      openRouterClient.close()
    }
  }

  @Test
  fun openRouterIncompleteOrUnauthorizedCatalogRemainsUnknown() = runBlocking {
    var status = HttpStatusCode.OK
    val client = HttpClient(MockEngine {
      if (status == HttpStatusCode.OK) {
        respond(
          """{"data":[{"id":"vendor/allowed"}],"total_count":2,"links":{"next":null}}""",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")),
        )
      } else {
        respond("{}", status)
      }
    })
    try {
      val checker = ProviderCloudRuntimeAccountEligibilityChecker(client)
      assertEquals(CapabilitySupport.UNKNOWN,
        checker.check(CloudProvider.OPENROUTER, "vendor/allowed", "runtime-secret"))
      status = HttpStatusCode.Unauthorized
      assertEquals(CapabilitySupport.UNKNOWN,
        checker.check(CloudProvider.OPENROUTER, "vendor/allowed", "runtime-secret"))
    } finally {
      client.close()
    }
  }
}
