/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.data.cloud

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudEmbeddingInferenceTransportTest {
  @Test
  fun geminiEmbeddingAdapterRemainsFailClosedUntilTransportTestsAreAccepted() = runBlocking {
    val adapter = GalleryAdapterRegistry.default.contract(
      CloudProvider.GEMINI_DEVELOPER,
      "text-embedding",
    )
    val route = ProviderOperationRegistry.default.definition(
      CloudProvider.GEMINI_DEVELOPER,
      "text-embedding",
    )
    var httpRequests = 0
    var accountChecks = 0
    val client = HttpClient(MockEngine {
      httpRequests++
      respond("{}", HttpStatusCode.OK, headersOf("Content-Type" to listOf("application/json")))
    })
    try {
      val source = GeminiDeveloperEmbeddingInferenceSource(
        client,
        TestCredentials(CloudProvider.GEMINI_DEVELOPER),
        CloudRuntimeAccountEligibilityChecker { _, _, _ -> accountChecks++; CapabilitySupport.SUPPORTED },
      )
      val failure = runCatching { source.embed(testRequest(CloudProvider.GEMINI_DEVELOPER)) }.exceptionOrNull()
      assertTrue(failure is CloudProviderException)
      assertEquals(0, accountChecks)
      assertEquals(0, httpRequests)
    } finally {
      client.close()
    }

    assertNotNull(adapter)
    assertNotNull(route)
    assertEquals("https://generativelanguage.googleapis.com/v1beta/models/{model}:embedContent", route?.endpointTemplate)
    assertTrue(adapter?.testCoverage?.any { it == GalleryAdapterTestCase.GEMINI_EMBEDDING_PREFLIGHT } == true)
    assertEquals(GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED, adapter?.implementationStatus)
    assertFalse(adapter?.completeAndTested == true)
  }

  @Test
  fun multimodalEmbeddingRoutesAreDeclaredButRemainPartiallyImplemented() {
    val geminiOperations = listOf("image-embedding", "audio-embedding", "video-embedding", "document-embedding")
    geminiOperations.forEach { operationId ->
      val route = ProviderOperationRegistry.default.definition(
        CloudProvider.GEMINI_DEVELOPER,
        operationId,
      )
      val adapter = GalleryAdapterRegistry.default.contract(
        CloudProvider.GEMINI_DEVELOPER,
        operationId,
      )
      assertNotNull(route)
      assertNotNull(adapter)
      assertEquals(GalleryAdapterImplementationStatus.PARTIALLY_IMPLEMENTED, adapter?.implementationStatus)
      assertFalse(adapter?.completeAndTested == true)
    }

    assertNotNull(ProviderOperationRegistry.default.definition(
      CloudProvider.OPENROUTER,
      "image-embedding",
    ))
    assertNotNull(GalleryAdapterRegistry.default.contract(
      CloudProvider.OPENROUTER,
      "image-embedding",
    ))
  }

  @Test
  fun openRouterEmbeddingAdapterRemainsFailClosedUntilTransportTestsAreAccepted() = runBlocking {
    val adapter = GalleryAdapterRegistry.default.contract(
      CloudProvider.OPENROUTER,
      "text-embedding",
    )
    val route = ProviderOperationRegistry.default.definition(
      CloudProvider.OPENROUTER,
      "text-embedding",
    )
    var httpRequests = 0
    var accountChecks = 0
    val client = HttpClient(MockEngine {
      httpRequests++
      respond("{}", HttpStatusCode.OK, headersOf("Content-Type" to listOf("application/json")))
    })
    try {
      val source = OpenRouterEmbeddingInferenceSource(
        client,
        TestCredentials(CloudProvider.OPENROUTER),
        CloudRuntimeAccountEligibilityChecker { _, _, _ -> accountChecks++; CapabilitySupport.SUPPORTED },
      )
      val failure = runCatching { source.embed(testRequest(CloudProvider.OPENROUTER)) }.exceptionOrNull()
      assertTrue(failure is CloudProviderException)
      assertEquals(0, accountChecks)
      assertEquals(0, httpRequests)
    } finally {
      client.close()
    }

    assertNotNull(adapter)
    assertNotNull(route)
    assertEquals("https://openrouter.ai/api/v1/embeddings", route?.endpointTemplate)
    assertTrue(adapter?.testCoverage?.any { it == GalleryAdapterTestCase.OPENROUTER_EMBEDDING_PREFLIGHT } == true)
    assertEquals(GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED, adapter?.implementationStatus)
    assertFalse(adapter?.completeAndTested == true)
  }

  private fun testRequest(provider: CloudProvider) = CloudEmbeddingRequest(
    model = CloudModel(
      provider = provider,
      id = if (provider == CloudProvider.GEMINI_DEVELOPER) "gemini-embedding-2" else "openai/text-embedding-3-small",
      displayName = "Embedding test model",
    ),
    parts = listOf(CloudEmbeddingInputPart.Text("A small test input")),
    paidOrUnknownAcknowledged = true,
  )

  private class TestCredentials(private val provider: CloudProvider) : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? =
      if (provider == this.provider) "offline-test-key" else null
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }
}
