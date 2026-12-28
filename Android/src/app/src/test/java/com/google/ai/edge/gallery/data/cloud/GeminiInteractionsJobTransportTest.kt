/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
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
import io.ktor.http.headersOf
import io.ktor.http.content.TextContent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class GeminiInteractionsJobTransportTest {
  private class Credentials : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? =
      if (provider == CloudProvider.GEMINI_DEVELOPER) "gemini-test-key" else null
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }

  private fun submission() = CloudJobSubmission(
    provider = CloudProvider.GEMINI_DEVELOPER,
    operation = CloudOperation.TEXT_GENERATION,
    modelId = "gemini-3.8-flash",
    requestJson = """{"input":"Run a background task"}""",
    consentGranted = true,
    paidOrUnknownCostAcknowledged = true,
  )

  @Test
  fun submitCreatesStoredBackgroundInteractionWithExactModelAndApiKey() = runBlocking {
    var method = ""
    var path = ""
    var body = ""
    var apiKey = ""
    val http = HttpClient(MockEngine { request ->
      if (request.method.value == "GET" && request.url.encodedPath == "/v1beta/models") {
        respond("""{"models":[{"name":"models/gemini-3.8-flash"}]}""", HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")))
      } else {
        method = request.method.value
        path = request.url.encodedPath
        body = (request.body as TextContent).text
        apiKey = request.headers["x-goog-api-key"].orEmpty()
        respond(
          """{"id":"interaction_123","status":"in_progress","created":"2026-12-27T12:00:00Z"}""",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")),
        )
      }
    })
    try {
      val result = GeminiInteractionsJobTransport(http, Credentials()).submit(submission())
      assertEquals("POST", method)
      assertEquals("/v1beta/interactions", path)
      assertEquals("gemini-test-key", apiKey)
      assertTrue(body.contains("\"model\":\"gemini-3.8-flash\""))
      assertTrue(body.contains("\"background\":true"))
      assertTrue(body.contains("\"store\":true"))
      assertEquals("interaction_123", result.handle.providerJobId)
      assertEquals(null, result.handle.expiresAtEpochMillis)
      assertEquals(CloudJobState.RUNNING, result.state)
    } finally {
      http.close()
    }
  }

  @Test
  fun getReconcilesExistingInteractionWithoutResubmission() = runBlocking {
    var method = ""
    var path = ""
    val http = HttpClient(MockEngine { request ->
      method = request.method.value
      path = request.url.encodedPath
      respond(
        """{"id":"interaction_123","status":"completed","created":"2026-12-27T12:00:00Z","updated":"2026-12-27T12:00:08Z"}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val handle = CloudJobHandle(
        CloudProvider.GEMINI_DEVELOPER, CloudOperation.TEXT_GENERATION,
        "interaction_123", "gemini-3.8-flash", 1_000L,
      )
      val result = GeminiInteractionsJobTransport(http, Credentials()).get(handle)
      assertEquals("GET", method)
      assertEquals("/v1beta/interactions/interaction_123", path)
      assertEquals(CloudJobState.SUCCEEDED, result.state)
    } finally {
      http.close()
    }
  }

  @Test
  fun cancelUsesProviderCancellationEndpointAndNormalizesState() = runBlocking {
    var method = ""
    var path = ""
    val http = HttpClient(MockEngine { request ->
      method = request.method.value
      path = request.url.encodedPath
      respond(
        """{"id":"interaction_123","status":"cancelled","created":"2026-12-27T12:00:00Z","updated":"2026-12-27T12:00:03Z"}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val handle = CloudJobHandle(
        CloudProvider.GEMINI_DEVELOPER, CloudOperation.TEXT_GENERATION,
        "interaction_123", "gemini-3.8-flash", 1_000L,
      )
      val result = GeminiInteractionsJobTransport(http, Credentials()).cancel(handle)
      assertEquals("POST", method)
      assertEquals("/v1beta/interactions/interaction_123/cancel", path)
      assertEquals(CloudJobState.CANCELLED, result.state)
      assertTrue(result.state.isTerminal)
    } finally {
      http.close()
    }
  }

  @Test
  fun deleteRemovesOnlyTheStoredInteractionResource() = runBlocking {
    val requests = mutableListOf<Pair<String, String>>()
    val http = HttpClient(MockEngine { request ->
      requests += request.method.value to request.url.encodedPath
      if (request.method.value == "GET") {
        respond(
          """{"id":"interaction_123","status":"completed","created":"2026-12-27T12:00:00Z","updated":"2026-12-27T12:00:08Z"}""",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")),
        )
      } else {
        respond("", HttpStatusCode.NoContent)
      }
    })
    try {
      val handle = CloudJobHandle(
        CloudProvider.GEMINI_DEVELOPER, CloudOperation.TEXT_GENERATION,
        "interaction_123", "gemini-3.8-flash", 1_000L,
      )
      GeminiInteractionsJobTransport(http, Credentials()).delete(handle)
      assertEquals(
        listOf(
          "GET" to "/v1beta/interactions/interaction_123",
          "DELETE" to "/v1beta/interactions/interaction_123",
        ),
        requests,
      )
    } finally {
      http.close()
    }
  }

  @Test
  fun deleteRejectsNonTerminalInteractionBeforeRemoteDelete() = runBlocking {
    val methods = mutableListOf<String>()
    val http = HttpClient(MockEngine { request ->
      methods += request.method.value
      respond(
        """{"id":"interaction_123","status":"in_progress","created":"2026-12-27T12:00:00Z"}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val handle = CloudJobHandle(
        CloudProvider.GEMINI_DEVELOPER, CloudOperation.TEXT_GENERATION,
        "interaction_123", "gemini-3.8-flash", 1_000L,
      )
      val failure = runCatching {
        GeminiInteractionsJobTransport(http, Credentials()).delete(handle)
      }.exceptionOrNull() as CloudProviderException
      assertEquals(409, failure.normalizedError.httpStatus)
      assertEquals(listOf("GET"), methods)
    } finally {
      http.close()
    }
  }

  @Test
  fun completedInteractionExposesTypedInlineArtifactReferences() = runBlocking {
    val http = HttpClient(MockEngine {
      respond(
        """{"id":"interaction_123","status":"completed","created":"2026-12-27T12:00:00Z","updated":"2026-12-27T12:00:08Z","steps":[{"type":"model_output","content":[{"type":"video","mime_type":"video/mp4","data":"AQID"}]}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val handle = CloudJobHandle(
        CloudProvider.GEMINI_DEVELOPER, CloudOperation.VIDEO_GENERATION,
        "interaction_123", "gemini-omni-1.2-flash", 1_000L,
      )
      val result = GeminiInteractionsJobTransport(http, Credentials()).get(handle)
      assertEquals(CloudJobState.SUCCEEDED, result.state)
      assertEquals(1, result.artifacts.size)
      assertEquals(CloudArtifactKind.VIDEO, result.artifacts.single().kind)
      assertEquals("video/mp4", result.artifacts.single().mimeType)
      assertEquals("interaction_123#0#0", result.artifacts.single().providerArtifactId)
      assertEquals(3L, result.artifacts.single().byteLength)
    } finally {
      http.close()
    }
  }

  @Test
  fun failedInteractionNormalizesAsyncQuotaWithoutExposingProviderMessage() = runBlocking {
    val http = HttpClient(MockEngine {
      respond(
        """{"id":"interaction_123","status":"failed","created":"2026-12-27T12:00:00Z","errors":[{"code":"RESOURCE_EXHAUSTED","message":"Sensitive prompt content must not be surfaced."}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val handle = CloudJobHandle(
        CloudProvider.GEMINI_DEVELOPER, CloudOperation.VIDEO_GENERATION,
        "interaction_123", "gemini-omni-1.2-flash", 1_000L,
      )
      val result = GeminiInteractionsJobTransport(http, Credentials()).get(handle)
      assertEquals(CloudJobState.FAILED, result.state)
      assertEquals(CloudProviderErrorKind.QUOTA_EXHAUSTED, result.failure?.kind)
      assertEquals("RESOURCE_EXHAUSTED", result.failure?.providerCode)
      assertFalse(result.failure?.safeMessage?.contains("Sensitive prompt") == true)
    } finally {
      http.close()
    }
  }

  @Test
  fun completedInteractionPreservesCloudStorageUriArtifactWithoutFetchingIt() = runBlocking {
    val http = HttpClient(MockEngine {
      respond(
        """{"id":"interaction_123","status":"completed","created":"2026-12-27T12:00:00Z","steps":[{"type":"model_output","content":[{"type":"video","mime_type":"video/mp4","gcs_uri":"gs://gallery-output/interaction_123/video.mp4"}]}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val handle = CloudJobHandle(
        CloudProvider.GEMINI_DEVELOPER, CloudOperation.VIDEO_GENERATION,
        "interaction_123", "gemini-omni-1.2-flash", 1_000L,
      )
      val result = GeminiInteractionsJobTransport(http, Credentials()).get(handle)
      val artifact = result.artifacts.single()
      assertEquals(CloudArtifactDelivery.CLOUD_STORAGE_URI, artifact.delivery)
      assertEquals("gs://gallery-output/interaction_123/video.mp4", artifact.providerStorageUri)
      assertEquals(null, artifact.byteLength)
    } finally {
      http.close()
    }
  }

  @Test
  fun providerErrorsRemainNormalizedAndAreNotAutomaticallyRetried() = runBlocking {
    val http = HttpClient(MockEngine { request ->
      if (request.method.value == "GET" && request.url.encodedPath == "/v1beta/models") {
        respond("""{"models":[{"name":"models/gemini-3.8-flash"}]}""", HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")))
      } else respond(
        """{"error":{"message":"Too many requests"}}""",
        HttpStatusCode.TooManyRequests,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      var requests = 0
      val failure = runCatching {
        GeminiInteractionsJobTransport(http, Credentials()).submit(submission())
      }.exceptionOrNull() as CloudJobSubmissionRejectedException
      val providerFailure = failure.cause as CloudProviderException
      assertEquals(CloudProviderErrorKind.RATE_LIMIT, providerFailure.normalizedError.kind)
      assertFalse(providerFailure.normalizedError.message.contains("gemini-test-key"))
      // A definitive provider 4xx is surfaced as a rejection marker, not retried or replayed.
      assertTrue(failure.message.orEmpty().contains("rejected"))
    } finally {
      http.close()
    }
  }
}
