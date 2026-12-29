/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingItem
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingNormalization
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingRequest
import com.google.ai.edge.gallery.services.semanticretrieval.EmbedPart
import java.io.IOException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiEmbeddingApiTest {
  @Test
  fun embeddingBatchSerializesMixedPartsAndPreservesIndependentItemOrder() = runBlocking {
    var requestPath = ""
    var requestBody = ""
    var apiKey = ""
    val client = HttpClient(MockEngine { request ->
      requestPath = request.url.encodedPath
      requestBody = (request.body as TextContent).text
      apiKey = request.headers["x-goog-api-key"].orEmpty()
      respond(
        embeddingResponse(2),
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val provider = GeminiEmbeddingProviderFactory(
        client, FakeCredentialStore("gemini-test-key"),
      ).create(testModel())
      assertEquals(
        setOf(EmbeddingModality.TEXT, EmbeddingModality.IMAGE, EmbeddingModality.AUDIO, EmbeddingModality.VIDEO),
        provider.capabilities.inputModalities,
      )
      assertEquals(6, provider.capabilities.maxImagesPerItem)
      assertEquals(180, provider.capabilities.maxAudioDurationSecondsPerItem)
      assertEquals(120, provider.capabilities.maxVideoDurationSecondsPerItem)
      assertEquals(20_000_000L, provider.capabilities.maxInlineRequestBytes)
      val result = provider.embed(EmbeddingRequest(listOf(
        EmbeddingItem(listOf(
          EmbedPart.Text("a frame from a video"),
          EmbedPart.Image(pngBytes()),
          EmbedPart.Audio(shortArrayOf(1, 2, 3), 16_000),
          EmbedPart.Video(videoBytes(), "video/mp4", 120_000L),
        )),
        EmbeddingItem(listOf(EmbedPart.Text("a separate query"))),
      )))
      assertEquals("/v1beta/models/gemini-embedding-2:batchEmbedContents", requestPath)
      assertEquals("gemini-test-key", apiKey)
      val requests = Json.parseToJsonElement(requestBody).jsonObject["requests"]!!.jsonArray
      assertEquals(2, requests.size)
      assertEquals("models/gemini-embedding-2",
        requests[0].jsonObject["model"]!!.jsonPrimitive.content)
      assertEquals(768,
        requests[0].jsonObject["embedContentConfig"]!!.jsonObject["outputDimensionality"]!!.jsonPrimitive.content.toInt())
      val parts = requests[0].jsonObject["content"]!!.jsonObject["parts"]!!.jsonArray
      assertEquals(4, parts.size)
      assertEquals("a frame from a video", parts[0].jsonObject["text"]!!.jsonPrimitive.content)
      assertEquals("image/png",
        parts[1].jsonObject["inlineData"]!!.jsonObject["mimeType"]!!.jsonPrimitive.content)
      assertEquals("audio/wav",
        parts[2].jsonObject["inlineData"]!!.jsonObject["mimeType"]!!.jsonPrimitive.content)
      assertEquals("video/mp4",
        parts[3].jsonObject["inlineData"]!!.jsonObject["mimeType"]!!.jsonPrimitive.content)
      assertEquals(listOf(0, 1), result.vectors.map { it.itemIndex })
      assertEquals(768, result.space.dimensions)
      assertEquals(EmbeddingNormalization.L2, result.space.normalization)
      assertEquals(768, result.vectors.first().values.size)
    } finally {
      client.close()
    }
  }

  @Test
  fun embeddingPreflightRejectsUnsupportedMediaAndProviderLimitViolations() = runBlocking {
    var requests = 0
    val client = HttpClient(MockEngine {
      requests++
      respond(embeddingResponse(1), HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val provider = GeminiEmbeddingProviderFactory(client, FakeCredentialStore("key"))
        .create(testModel())
      val zeroSampleRateFailure = runCatching {
        EmbedPart.Audio(shortArrayOf(1), sampleRateHz = 0)
      }.exceptionOrNull()
      val negativeSampleRateFailure = runCatching {
        EmbedPart.Audio(shortArrayOf(1), sampleRateHz = -16_000)
      }.exceptionOrNull()
      val emptyAudioFailure = runCatching {
        EmbedPart.Audio(shortArrayOf(), sampleRateHz = 16_000)
      }.exceptionOrNull()
      assertTrue(zeroSampleRateFailure is IllegalArgumentException)
      assertTrue(negativeSampleRateFailure is IllegalArgumentException)
      assertTrue(emptyAudioFailure is IllegalArgumentException)
      val emptyVideoFailure = runCatching {
        EmbedPart.Video(byteArrayOf(), "video/mp4", 1_000L)
      }.exceptionOrNull()
      val zeroDurationVideoFailure = runCatching {
        EmbedPart.Video(byteArrayOf(1), "video/mp4", 0L)
      }.exceptionOrNull()
      assertTrue(emptyVideoFailure is IllegalArgumentException)
      assertTrue(zeroDurationVideoFailure is IllegalArgumentException)

      val invalidItems = listOf(
        EmbeddingItem(listOf(EmbedPart.Image(byteArrayOf(1, 2, 3)))),
        EmbeddingItem(listOf(EmbedPart.RemoteImageUrl("https://images.example.test/frame.jpg"))),
        EmbeddingItem(List(7) { EmbedPart.Image(pngBytes()) }),
        EmbeddingItem(listOf(EmbedPart.Audio(ShortArray(181), sampleRateHz = 1))),
        EmbeddingItem(listOf(EmbedPart.Video(byteArrayOf(1), "video/webm", 1_000L))),
        EmbeddingItem(listOf(EmbedPart.Video(byteArrayOf(1), "video/mp4", 120_001L))),
      )
      invalidItems.forEach { item ->
        val failure = runCatching {
          provider.embed(EmbeddingRequest(listOf(item)))
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
      }
      assertEquals(0, requests)
    } finally {
      client.close()
    }
  }

  @Test
  fun embeddingResponseRejectsMissingVectorsWrongDimensionsAndNonFiniteValues() = runBlocking {
    val invalidValues = List(GEMINI_EMBEDDING_2_OUTPUT_DIMENSIONS) {
      if (it == 0) "1e9999" else "0.1"
    }.joinToString(",")
    val responses = ArrayDeque(listOf(
      """{"embeddings":[]}""",
      """{"embeddings":[{"values":[0.1,0.2]}]}""",
      """{"embeddings":[{"values":[$invalidValues]}]}""",
    ))
    val client = HttpClient(MockEngine {
      respond(responses.removeFirst(), HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val provider = GeminiEmbeddingProviderFactory(client, FakeCredentialStore("key"))
        .create(testModel())
      repeat(3) {
        val failure = runCatching {
          provider.embed(EmbeddingRequest(listOf(
            EmbeddingItem(listOf(EmbedPart.Text("validate this response"))),
          )))
        }.exceptionOrNull()
        assertTrue(failure is CloudProviderException)
        assertEquals(CloudProviderErrorKind.INVALID_REQUEST,
          (failure as CloudProviderException).normalizedError.kind)
      }
    } finally {
      client.close()
    }
  }

  @Test
  fun embeddingHttpErrorsPreserveRateLimitAndRequestCorrelationMetadata() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"error":{"code":429,"message":"Resource exhausted"}}""",
        HttpStatusCode.TooManyRequests,
        headersOf(
          HttpHeaders.ContentType to listOf("application/json"),
          "Retry-After" to listOf("17"),
          "x-goog-request-id" to listOf("gemini-request-123"),
        ),
      )
    })
    try {
      val provider = GeminiEmbeddingProviderFactory(client, FakeCredentialStore("key"))
        .create(testModel())
      val failure = runCatching {
        provider.embed(EmbeddingRequest(listOf(
          EmbeddingItem(listOf(EmbedPart.Text("rate limit test"))),
        )))
      }.exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.RATE_LIMIT, failure.normalizedError.kind)
      assertEquals(17L, failure.normalizedError.retryAfterSeconds)
      assertEquals("gemini-request-123", failure.normalizedError.providerRequestId)
      assertTrue((failure.normalizedError.requestDurationMillis ?: -1L) >= 0L)
    } finally {
      client.close()
    }
  }

  @Test
  fun embeddingTransportRetriesTransientServerFailureButNotRateLimitOrQuotaFailure() = runBlocking {
    var serverRequests = 0
    val serverClient = HttpClient(MockEngine {
      serverRequests++
      if (serverRequests == 1) {
        respond(
          """{"error":{"code":503,"message":"temporary failure"}}""",
          HttpStatusCode.ServiceUnavailable,
          headersOf(HttpHeaders.ContentType to listOf("application/json"), "Retry-After" to listOf("0")),
        )
      } else {
        respond(embeddingResponse(1), HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")))
      }
    })
    try {
      val provider = GeminiEmbeddingProviderFactory(serverClient, FakeCredentialStore("key"))
        .create(testModel())
      provider.embed(EmbeddingRequest(listOf(EmbeddingItem(listOf(EmbedPart.Text("retry once"))))))
      assertEquals(2, serverRequests)
    } finally {
      serverClient.close()
    }

    var rateLimitRequests = 0
    val rateLimitClient = HttpClient(MockEngine {
      rateLimitRequests++
      respond(
        """{"error":{"code":429,"message":"Resource exhausted"}}""",
        HttpStatusCode.TooManyRequests,
        headersOf(HttpHeaders.ContentType to listOf("application/json"), "Retry-After" to listOf("0")),
      )
    })
    try {
      val provider = GeminiEmbeddingProviderFactory(rateLimitClient, FakeCredentialStore("key"))
        .create(testModel())
      val failure = runCatching {
        provider.embed(EmbeddingRequest(listOf(EmbeddingItem(listOf(EmbedPart.Text("do not retry quota"))))))
      }.exceptionOrNull()
      assertTrue(failure is CloudProviderException)
      assertEquals(1, rateLimitRequests)
    } finally {
      rateLimitClient.close()
    }

    var longRetryAfterRequests = 0
    val longRetryAfterClient = HttpClient(MockEngine {
      longRetryAfterRequests++
      respond(
        """{"error":{"code":503,"message":"retry later"}}""",
        HttpStatusCode.ServiceUnavailable,
        headersOf(HttpHeaders.ContentType to listOf("application/json"), "Retry-After" to listOf("61")),
      )
    })
    try {
      val provider = GeminiEmbeddingProviderFactory(longRetryAfterClient, FakeCredentialStore("key"))
        .create(testModel())
      val failure = runCatching {
        provider.embed(EmbeddingRequest(listOf(EmbeddingItem(listOf(EmbedPart.Text("respect retry ceiling"))))))
      }.exceptionOrNull()
      assertTrue(failure is CloudProviderException)
      assertEquals(1, longRetryAfterRequests)
    } finally {
      longRetryAfterClient.close()
    }

    var networkRequests = 0
    val networkClient = HttpClient(MockEngine {
      networkRequests++
      if (networkRequests == 1) throw IOException("simulated connection interruption")
      respond(embeddingResponse(1), HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val provider = GeminiEmbeddingProviderFactory(networkClient, FakeCredentialStore("key"))
        .create(testModel())
      provider.embed(EmbeddingRequest(listOf(EmbeddingItem(listOf(EmbedPart.Text("retry network"))))))
      assertEquals(2, networkRequests)
    } finally {
      networkClient.close()
    }
  }

  @Test
  fun embeddingTransportPropagatesCancellationWithoutRetrying() = runBlocking {
    val requestStarted = CompletableDeferred<Unit>()
    var requests = 0
    val client = HttpClient(MockEngine {
      requests++
      requestStarted.complete(Unit)
      awaitCancellation()
    })
    try {
      val provider = GeminiEmbeddingProviderFactory(client, FakeCredentialStore("key"))
        .create(testModel())
      val job = launch {
        provider.embed(EmbeddingRequest(listOf(EmbeddingItem(listOf(EmbedPart.Text("cancel this request"))))))
      }
      requestStarted.await()
      job.cancelAndJoin()
      assertEquals(1, requests)
    } finally {
      client.close()
    }
  }

  @Test
  fun embeddingFactoryRequiresExactGeminiModelAndEmbedMethodEvidence() {
    val client = HttpClient(MockEngine {
      respond(embeddingResponse(1), HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val factory = GeminiEmbeddingProviderFactory(client, FakeCredentialStore("key"))
      val noMethod = testModel().copy(generationMethodsReported = false)
      assertTrue(runCatching { factory.create(noMethod) }.exceptionOrNull() is IllegalArgumentException)
      val wrongModel = testModel().copy(id = "gemini-embedding-001")
      assertTrue(runCatching { factory.create(wrongModel) }.exceptionOrNull() is IllegalArgumentException)
    } finally {
      client.close()
    }
  }

  private fun testModel() = CloudModel(
    provider = CloudProvider.GEMINI_DEVELOPER,
    id = GEMINI_EMBEDDING_2_MODEL_ID,
    displayName = "Gemini Embedding 2",
    supportedGenerationMethods = setOf("embedContent"),
    generationMethodsReported = true,
  )

  private fun embeddingResponse(count: Int): String {
    val values = List(GEMINI_EMBEDDING_2_OUTPUT_DIMENSIONS) { "0.03608439182435161" }.joinToString(",")
    val embeddings = List(count) { """{"values":[$values]}""" }.joinToString(",")
    return """{"embeddings":[$embeddings]}"""
  }

  private fun videoBytes() = byteArrayOf(0, 0, 0, 24, 0x66, 0x74, 0x79, 0x70)
  
  private fun pngBytes() = byteArrayOf(
    0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
  )

  private class FakeCredentialStore(private val key: String?) : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? = key
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }
}
