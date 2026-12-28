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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class GeminiInteractionsArtifactTransportTest {
  private class Credentials : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? =
      if (provider == CloudProvider.GEMINI_DEVELOPER) "gemini-test-key" else null
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }

  @Test
  fun downloadRetrievesOnlyTheReferencedInlineArtifact() = runBlocking {
    var path = ""
    val http = HttpClient(MockEngine { request ->
      path = request.url.encodedPath
      respond(
        """{"id":"interaction_123","status":"completed","steps":[{"type":"model_output","content":[{"type":"video","mime_type":"video/mp4","data":"AQID"},{"type":"text","text":"done"}]}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val reference = CloudArtifactReference(
        provider = CloudProvider.GEMINI_DEVELOPER,
        kind = CloudArtifactKind.VIDEO,
        providerArtifactId = "interaction_123#0#0",
        mimeType = "video/mp4",
        byteLength = 3L,
      )
      val result = GeminiInteractionsArtifactTransport(http, Credentials()).download(reference, 3L)
      assertEquals("/v1beta/interactions/interaction_123", path)
      assertArrayEquals(byteArrayOf(1, 2, 3), result.bytes)
      assertEquals(reference.kind, result.reference.kind)
    } finally {
      http.close()
    }
  }

  @Test
  fun declaredOversizeArtifactIsRejectedBeforeNetworkRequest() = runBlocking {
    var requests = 0
    val http = HttpClient(MockEngine {
      requests++
      respond("{}", HttpStatusCode.OK)
    })
    try {
      val reference = CloudArtifactReference(
        provider = CloudProvider.GEMINI_DEVELOPER,
        kind = CloudArtifactKind.VIDEO,
        providerArtifactId = "interaction_123#0#0",
        mimeType = "video/mp4",
        byteLength = 10L,
      )
      val failure = runCatching {
        GeminiInteractionsArtifactTransport(http, Credentials()).download(reference, 5L)
      }.exceptionOrNull() as CloudProviderException
      assertEquals(413, failure.normalizedError.httpStatus)
      assertEquals(0, requests)
    } finally {
      http.close()
    }
  }

  @Test
  fun cloudStorageUriIsNotFetchedByApiKeyTransport() = runBlocking {
    var requests = 0
    val http = HttpClient(MockEngine {
      requests++
      respond("{}", HttpStatusCode.OK)
    })
    try {
      val reference = CloudArtifactReference(
        provider = CloudProvider.GEMINI_DEVELOPER,
        kind = CloudArtifactKind.VIDEO,
        providerArtifactId = "interaction_123#0#0",
        mimeType = "video/mp4",
        delivery = CloudArtifactDelivery.CLOUD_STORAGE_URI,
        providerStorageUri = "gs://gallery-output/video.mp4",
      )
      val failure = runCatching {
        GeminiInteractionsArtifactTransport(http, Credentials()).download(reference, 10L)
      }.exceptionOrNull() as CloudProviderException
      assertEquals(501, failure.normalizedError.httpStatus)
      assertEquals(0, requests)
    } finally {
      http.close()
    }
  }

  @Test
  fun expiredArtifactIsRejectedBeforeNetworkRequest() = runBlocking {
    var requests = 0
    val http = HttpClient(MockEngine {
      requests++
      respond("{}", HttpStatusCode.OK)
    })
    try {
      val reference = CloudArtifactReference(
        provider = CloudProvider.GEMINI_DEVELOPER,
        kind = CloudArtifactKind.VIDEO,
        providerArtifactId = "interaction_123#0#0",
        mimeType = "video/mp4",
        byteLength = 3L,
        expiresAtEpochMillis = 1L,
      )
      val failure = runCatching {
        GeminiInteractionsArtifactTransport(http, Credentials()).download(reference, 10L)
      }.exceptionOrNull() as CloudProviderException
      assertEquals(410, failure.normalizedError.httpStatus)
      assertEquals(0, requests)
    } finally {
      http.close()
    }
  }
}
