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
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudEmbeddingInferenceTransportTest {
  @Test
  fun geminiEmbeddingCompletesAuthenticatedHttpRoundTripAndParsesVector() = runBlocking {
    var capturedUrl = ""
    var capturedKey: String? = null
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedUrl = request.url.toString()
      capturedKey = request.headers["x-goog-api-key"]
      capturedBody = (request.body as TextContent).text
      respond(
        """{"embedding":{"values":[0.125,0.25,0.5]}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json"), "x-request-id" to listOf("gemini-embed-1")),
      )
    })
    try {
      val request = testRequest(CloudProvider.GEMINI_DEVELOPER)
      val result = executeGeminiEmbeddingTransport(
        client,
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-embedding-2:embedContent",
        "gemini-offline-test-key",
        request,
      )
      assertTrue(capturedUrl.endsWith("/v1beta/models/gemini-embedding-2:embedContent"))
      assertEquals("gemini-offline-test-key", capturedKey)
      assertTrue(capturedBody.contains("\"content\""))
      assertTrue(capturedBody.contains("A small test input"))
      assertEquals(listOf(0.125, 0.25, 0.5), result.embeddings.single().values)
      assertEquals("gemini-embed-1", result.providerRequestId)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterEmbeddingCompletesAuthenticatedHttpRoundTripAndOrdersVectors() = runBlocking {
    var capturedUrl = ""
    var capturedAuthorization: String? = null
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedUrl = request.url.toString()
      capturedAuthorization = request.headers[HttpHeaders.Authorization]
      capturedBody = (request.body as TextContent).text
      respond(
        """{"model":"openai/text-embedding-3-small","data":[{"index":1,"embedding":[0.3,0.4]},{"index":0,"embedding":[0.1,0.2]}],"usage":{"prompt_tokens":7,"total_tokens":7}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json"), "x-request-id" to listOf("or-embed-1")),
      )
    })
    try {
      val request = testRequest(CloudProvider.OPENROUTER).copy(
        parts = listOf(CloudEmbeddingInputPart.Text("first"), CloudEmbeddingInputPart.Text("second")),
      )
      val result = executeOpenRouterEmbeddingTransport(
        client,
        "https://openrouter.ai/api/v1/embeddings",
        "openrouter-offline-test-key",
        request,
        disableProviderFallbacks = true,
      )
      assertEquals("https://openrouter.ai/api/v1/embeddings", capturedUrl)
      assertEquals("Bearer openrouter-offline-test-key", capturedAuthorization)
      assertTrue(capturedBody.contains("\"allow_fallbacks\":false"))
      assertTrue(capturedBody.contains("\"input\":[\"first\",\"second\"]"))
      assertEquals(listOf(listOf(0.1, 0.2), listOf(0.3, 0.4)), result.embeddings.map { it.values })
      assertEquals(7L, result.usage.inputTokens)
      assertEquals("or-embed-1", result.providerRequestId)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterEmbedding429PreservesRetryAfterAndSanitizesProviderBody() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"error":{"message":"private provider detail"}}""",
        HttpStatusCode.TooManyRequests,
        headersOf("Retry-After" to listOf("3"), "x-request-id" to listOf("or-rate-limited")),
      )
    })
    try {
      val failure = runCatching {
        executeOpenRouterEmbeddingTransport(
          client,
          "https://openrouter.ai/api/v1/embeddings",
          "offline-test-key",
          testRequest(CloudProvider.OPENROUTER),
          disableProviderFallbacks = true,
        )
      }.exceptionOrNull() as CloudProviderException
      assertEquals(429, failure.normalizedError.httpStatus)
      assertEquals(3L, failure.normalizedError.retryAfterSeconds)
      assertEquals("or-rate-limited", failure.normalizedError.providerRequestId)
      assertFalse(failure.message.orEmpty().contains("private provider detail"))
      assertFalse(failure.message.orEmpty().contains("offline-test-key"))
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterTransportRejectsPartialBatchResponses() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"model":"provider/embed","data":[{"index":0,"embedding":[0.1,0.2]}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val request = testRequest(CloudProvider.OPENROUTER).copy(
        parts = listOf(CloudEmbeddingInputPart.Text("first"), CloudEmbeddingInputPart.Text("second")),
      )
      val failure = runCatching {
        executeOpenRouterEmbeddingTransport(
          client,
          "https://openrouter.ai/api/v1/embeddings",
          "offline-test-key",
          request,
          disableProviderFallbacks = true,
        )
      }.exceptionOrNull()
      assertTrue(failure is IllegalArgumentException)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiImageEmbeddingCompletesAuthenticatedHttpRoundTrip() {
    assertGeminiMediaEmbeddingTransport(
      "image-embedding",
      CloudEmbeddingInputPart.InlineMedia("image/png", byteArrayOf(1, 2)),
      "image/png",
    )
  }

  @Test
  fun geminiAudioEmbeddingCompletesAuthenticatedHttpRoundTrip() {
    assertGeminiMediaEmbeddingTransport(
      "audio-embedding",
      CloudEmbeddingInputPart.InlineMedia("audio/mpeg", byteArrayOf(1, 2), durationMillis = 12_000L),
      "audio/mpeg",
    )
  }

  @Test
  fun geminiVideoEmbeddingCompletesAuthenticatedHttpRoundTrip() {
    assertGeminiMediaEmbeddingTransport(
      "video-embedding",
      CloudEmbeddingInputPart.InlineMedia("video/mp4", byteArrayOf(1, 2), durationMillis = 60_000L, videoCodec = "H264"),
      "video/mp4",
    )
  }

  @Test
  fun geminiDocumentEmbeddingCompletesAuthenticatedHttpRoundTrip() {
    assertGeminiMediaEmbeddingTransport(
      "document-embedding",
      CloudEmbeddingInputPart.InlineMedia("application/pdf", byteArrayOf(1, 2), pageCount = 2),
      "application/pdf",
    )
  }

  private fun assertGeminiMediaEmbeddingTransport(
    operationId: String,
    media: CloudEmbeddingInputPart.InlineMedia,
    expectedMimeType: String,
  ) = runBlocking {
    var capturedKey: String? = null
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedKey = request.headers["x-goog-api-key"]
      capturedBody = (request.body as TextContent).text
      respond(
        """{"embedding":{"values":[0.125,0.25]}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val request = CloudEmbeddingRequest(
        model = CloudModel(
          provider = CloudProvider.GEMINI_DEVELOPER,
          id = "gemini-embedding-2",
          displayName = "Gemini Embedding 2",
        ),
        parts = listOf(media),
        semanticOperationId = operationId,
      )
      val result = executeGeminiEmbeddingTransport(
        client,
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-embedding-2:embedContent",
        "gemini-offline-test-key",
        request,
      )
      assertEquals("gemini-offline-test-key", capturedKey)
      assertTrue(capturedBody.contains("\"inlineData\""))
      assertTrue(capturedBody.contains("\"mimeType\":\"$expectedMimeType\""))
      assertEquals(listOf(0.125, 0.25), result.embeddings.single().values)
    } finally {
      client.close()
    }
  }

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
