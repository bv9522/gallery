/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingItem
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenRouterEmbeddingApiTest {
  @Test
  fun dedicatedCatalogUsesEmbeddingEndpointAndValidatesCompletePagination() = runBlocking {
    var requestPath = ""
    val client = HttpClient(MockEngine { request ->
      requestPath = request.url.encodedPath
      respond(
        """{"data":[{"id":"openai/text-embedding-3-small","canonical_slug":"openai/text-embedding-3-small","name":"Text Embedding 3 Small","description":"Text embedding model","architecture":{"input_modalities":["text","image"],"output_modalities":["embeddings"]},"endpoints":["/api/v1/embeddings"],"context_length":8192,"pricing":{"prompt":"0.00000002"}}],"total_count":1,"links":{"next":null}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val snapshot = OpenRouterEmbeddingCatalogSource(client, FakeEmbeddingCredentialStore()).retrieve()
      assertEquals("/api/v1/embeddings/models", requestPath)
      assertEquals(1, snapshot.totalCount)
      assertEquals("openai/text-embedding-3-small", snapshot.models.single().id)
      assertEquals(
        setOf(EmbeddingModality.TEXT, EmbeddingModality.IMAGE),
        snapshot.models.single().providerInputModalities,
      )
      // Gallery can submit already-hosted HTTPS image URLs, but does not claim local-byte support.
      assertEquals(
        setOf(EmbeddingModality.TEXT, EmbeddingModality.IMAGE),
        snapshot.models.single().galleryExecutableInputModalities,
      )
    } finally {
      client.close()
    }

    val incompleteClient = HttpClient(MockEngine {
      respond(
        """{"data":[{"id":"openai/text-embedding-3-small","name":"Text Embedding 3 Small","architecture":{"input_modalities":["text"],"output_modalities":["embeddings"]},"endpoints":["/api/v1/embeddings"]}],"total_count":2,"links":{"next":null}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val failure = runCatching {
        OpenRouterEmbeddingCatalogSource(incompleteClient, FakeEmbeddingCredentialStore()).retrieve()
      }.exceptionOrNull()
      assertTrue(failure is OpenRouterEmbeddingCatalogException)
      assertEquals("INCOMPLETE_CATALOG", (failure as OpenRouterEmbeddingCatalogException).code)
    } finally {
      incompleteClient.close()
    }
  }

  @Test
  fun embeddingTransportSendsTextBatchAndPreservesResponseOrder() = runBlocking {
    var requestPath = ""
    var requestBody = ""
    val client = HttpClient(MockEngine { request ->
      requestPath = request.url.encodedPath
      requestBody = (request.body as TextContent).text
      respond(
        """{"data":[{"object":"embedding","index":1,"embedding":[0.3,0.4]},{"object":"embedding","index":0,"embedding":[0.1,0.2]}],"model":"openai/text-embedding-3-small","usage":{"prompt_tokens":4,"total_tokens":4}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val credentials = FakeEmbeddingCredentialStore("test-key")
      val model = testModel()
      val provider = OpenRouterEmbeddingProviderFactory(client, credentials).create(model)
      val result = provider.embed(EmbeddingRequest(listOf(
        EmbeddingItem(listOf(EmbedPart.Text("first"))),
        EmbeddingItem(listOf(EmbedPart.Text("second"))),
      )))
      assertEquals("/api/v1/embeddings", requestPath)
      assertTrue(requestBody.contains("\"model\":\"openai/text-embedding-3-small\""))
      assertTrue(requestBody.contains("\"encoding_format\":\"float\""))
      assertEquals(2, result.vectors.size)
      assertEquals(listOf(0, 1), result.vectors.map { it.itemIndex })
      assertEquals(2, result.space.dimensions)
      assertEquals(listOf(0.1f, 0.2f), result.vectors[0].values.toList())
      assertEquals(listOf(0.3f, 0.4f), result.vectors[1].values.toList())
    } finally {
      client.close()
    }
  }

  @Test
  fun remoteImageUrlRejectsUnsafeHostsAndRedactsSignedQuery() {
    listOf(
      "http://images.example.test/frame.jpg",
      "https://localhost/frame.jpg",
      "https://localhost./frame.jpg",
      "https://media.local/frame.jpg",
      "https://media.local./frame.jpg",
      "https://127.0.0.1/frame.jpg",
      "https://2130706433/frame.jpg",
      "https://0x7f000001/frame.jpg",
      "https://0177.0.0.1/frame.jpg",
      "https://user:password@images.example.test/frame.jpg",
    ).forEach { url ->
      assertTrue(runCatching { EmbedPart.RemoteImageUrl(url) }.isFailure)
    }
    val signed = EmbedPart.RemoteImageUrl(
      "https://images.example.test/frame.jpg?token=private-secret",
    )
    assertTrue(!signed.toString().contains("private-secret"))
  }

  @Test
  fun embeddingTransportSerializesRemoteImageUrlsWithoutClaimingLocalByteSupport() = runBlocking {
    var requestBody = ""
    val client = HttpClient(MockEngine { request ->
      requestBody = (request.body as TextContent).text
      respond(
        """{"data":[{"index":0,"embedding":[0.1,0.2]}],"model":"openai/text-embedding-3-small"}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val imageModel = testModel(
        inputModalities = setOf(EmbeddingModality.TEXT, EmbeddingModality.IMAGE),
      )
      val provider = OpenRouterEmbeddingProviderFactory(
        client, FakeEmbeddingCredentialStore("test-key"),
      ).create(imageModel)
      assertTrue(EmbeddingModality.IMAGE in provider.capabilities.inputModalities)
      assertTrue(provider.capabilities.supportsRemoteImageUrls)
      assertTrue(!provider.capabilities.supportsLocalImageBytes)
      provider.embed(EmbeddingRequest(listOf(EmbeddingItem(listOf(
        EmbedPart.Text("a red bicycle"),
        EmbedPart.RemoteImageUrl("https://images.example.test/bicycle.jpg"),
      )))))
      assertTrue(requestBody.contains("image_url"))
      assertTrue(requestBody.contains("https://images.example.test/bicycle.jpg"))
    } finally {
      client.close()
    }
  }

  @Test
  fun embeddingTransportRejectsUnsupportedImageAndAudioInputsBeforeDispatch() = runBlocking {
    var requests = 0
    val client = HttpClient(MockEngine {
      requests++
      respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val factory = OpenRouterEmbeddingProviderFactory(
        client, FakeEmbeddingCredentialStore("test-key"),
      )
      val missingEndpoint = runCatching {
        factory.create(testModel().copy(endpointPaths = setOf("/api/v1/chat/completions")))
      }.exceptionOrNull()
      assertTrue(missingEndpoint is IllegalArgumentException)
      val provider = factory.create(testModel())
      val unsupported = listOf(
        EmbedPart.Image(byteArrayOf(1, 2, 3)),
        EmbedPart.RemoteImageUrl("https://images.example.test/not-enabled.jpg"),
        EmbedPart.Audio(shortArrayOf(1, 2, 3)),
      )
      unsupported.forEach { part ->
        val failure = runCatching {
          provider.embed(EmbeddingRequest(listOf(EmbeddingItem(listOf(part)))))
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
      }
      assertEquals(0, requests)
    } finally {
      client.close()
    }
  }

  @Test
  fun embeddingTransportRejectsMalformedIndicesDimensionsAndModelIdentity() = runBlocking {
    val responses = ArrayDeque(listOf(
      """{"data":[{"index":0,"embedding":[0.1,0.2]},{"index":0,"embedding":[0.3,0.4]}]}""",
      """{"data":[{"index":0,"embedding":[0.1,0.2]},{"index":1,"embedding":[0.3]}]}""",
      """{"model":"openai/other-model","data":[{"index":0,"embedding":[0.1,0.2]},{"index":1,"embedding":[0.3,0.4]}]}""",
      """{"data":[{"index":0,"embedding":[0.1,0.2]},{"index":1,"embedding":[0.3,0.4]}],"model":"openai/text-embedding-3-small"}""",
      """{"data":[{"index":0,"embedding":[0.1,0.2,0.3]},{"index":1,"embedding":[0.4,0.5,0.6]}],"model":"openai/text-embedding-3-small"}""",
    ))
    val client = HttpClient(MockEngine {
      respond(responses.removeFirst(), HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val provider = OpenRouterEmbeddingProviderFactory(
        client, FakeEmbeddingCredentialStore("test-key"),
      ).create(testModel())
      repeat(3) {
        val failure = runCatching {
          provider.embed(EmbeddingRequest(listOf(
            EmbeddingItem(listOf(EmbedPart.Text("first"))),
            EmbeddingItem(listOf(EmbedPart.Text("second"))),
          )))
        }.exceptionOrNull()
        assertTrue(failure is CloudProviderException)
      }
      val firstValid = provider.embed(
        EmbeddingRequest(listOf(
          EmbeddingItem(listOf(EmbedPart.Text("first valid"))),
          EmbeddingItem(listOf(EmbedPart.Text("second valid"))),
        )),
      )
      assertEquals(2, firstValid.space.dimensions)
      val dimensionDrift = runCatching {
        provider.embed(
          EmbeddingRequest(listOf(
            EmbeddingItem(listOf(EmbedPart.Text("first after drift"))),
            EmbeddingItem(listOf(EmbedPart.Text("second after drift"))),
          )),
        )
      }.exceptionOrNull()
      assertTrue(dimensionDrift is CloudProviderException)
      assertEquals(
        CloudProviderErrorKind.INVALID_REQUEST,
        (dimensionDrift as CloudProviderException).normalizedError.kind,
      )
    } finally {
      client.close()
    }
  }

  @Test
  fun embeddingTransportRetriesTransientServerFailureButNotPermissionFailure() = runBlocking {
    var requests = 0
    val client = HttpClient(MockEngine {
      requests++
      if (requests == 1) {
        respond(
          """{"error":{"message":"temporary provider failure"}}""",
          HttpStatusCode.ServiceUnavailable,
          headersOf(HttpHeaders.ContentType to listOf("application/json"), "Retry-After" to listOf("0")),
        )
      } else {
        respond(
          """{"data":[{"index":0,"embedding":[0.1,0.2]}],"model":"openai/text-embedding-3-small"}""",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")),
        )
      }
    })
    try {
      val provider = OpenRouterEmbeddingProviderFactory(
        client, FakeEmbeddingCredentialStore("test-key"),
      ).create(testModel())
      val result = provider.embed(
        EmbeddingRequest(listOf(EmbeddingItem(listOf(EmbedPart.Text("retry safely"))))),
      )
      assertEquals(2, requests)
      assertEquals(2, result.space.dimensions)
    } finally {
      client.close()
    }

    var deniedRequests = 0
    val deniedClient = HttpClient(MockEngine {
      deniedRequests++
      respond(
        """{"error":{"message":"forbidden"}}""",
        HttpStatusCode.Forbidden,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val provider = OpenRouterEmbeddingProviderFactory(
        deniedClient, FakeEmbeddingCredentialStore("test-key"),
      ).create(testModel())
      val failure = runCatching {
        provider.embed(EmbeddingRequest(listOf(EmbeddingItem(listOf(EmbedPart.Text("do not retry"))))))
      }.exceptionOrNull()
      assertTrue(failure is CloudProviderException)
      assertEquals(CloudProviderErrorKind.PERMISSION, (failure as CloudProviderException).normalizedError.kind)
      assertEquals(1, deniedRequests)
    } finally {
      deniedClient.close()
    }

    var quotaRequests = 0
    val quotaClient = HttpClient(MockEngine {
      quotaRequests++
      respond(
        """{"error":{"message":"daily limit exceeded"}}""",
        HttpStatusCode.TooManyRequests,
        headersOf(
          HttpHeaders.ContentType to listOf("application/json"),
          "Retry-After" to listOf("0"),
          "X-Should-Retry" to listOf("true"),
        ),
      )
    })
    try {
      val provider = OpenRouterEmbeddingProviderFactory(
        quotaClient, FakeEmbeddingCredentialStore("test-key"),
      ).create(testModel())
      val failure = runCatching {
        provider.embed(EmbeddingRequest(listOf(EmbeddingItem(listOf(EmbedPart.Text("quota must not retry"))))))
      }.exceptionOrNull()
      assertTrue(failure is CloudProviderException)
      assertEquals(CloudProviderErrorKind.QUOTA_EXHAUSTED, (failure as CloudProviderException).normalizedError.kind)
      assertEquals(1, quotaRequests)
    } finally {
      quotaClient.close()
    }

    var networkRequests = 0
    val networkClient = HttpClient(MockEngine {
      networkRequests++
      if (networkRequests == 1) throw IOException("simulated connection interruption")
      respond(
        """{"data":[{"index":0,"embedding":[0.1,0.2]}],"model":"openai/text-embedding-3-small"}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val provider = OpenRouterEmbeddingProviderFactory(
        networkClient, FakeEmbeddingCredentialStore("test-key"),
      ).create(testModel())
      provider.embed(
        EmbeddingRequest(listOf(EmbeddingItem(listOf(EmbedPart.Text("retry network failure"))))),
      )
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
      val provider = OpenRouterEmbeddingProviderFactory(
        client, FakeEmbeddingCredentialStore("test-key"),
      ).create(testModel())
      val job = launch {
        provider.embed(
          EmbeddingRequest(listOf(EmbeddingItem(listOf(EmbedPart.Text("cancel this request"))))),
        )
      }
      requestStarted.await()
      job.cancelAndJoin()
      assertTrue(job.isCancelled)
      assertEquals(1, requests)
    } finally {
      client.close()
    }
  }

  private fun testModel(
    inputModalities: Set<EmbeddingModality> = setOf(EmbeddingModality.TEXT),
  ) = OpenRouterEmbeddingModel(
    id = "openai/text-embedding-3-small",
    canonicalSlug = "openai/text-embedding-3-small",
    name = "Text Embedding 3 Small",
    description = null,
    contextLength = 8192,
    providerInputModalities = inputModalities,
    promptPricePerToken = "0.00000002",
    endpointPaths = setOf("/api/v1/embeddings"),
  )

  private class FakeEmbeddingCredentialStore(private val key: String? = null) : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? = key
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }
}
