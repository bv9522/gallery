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
import io.ktor.utils.io.ByteChannel
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

class CloudInferenceTransportTest {
  @Before
  fun installPassingValidationEvidenceForTransportTests() {
    GalleryAdapterValidationEvidence.installForTest(
      GalleryAdapterValidationEvidence.validForTest(
        "0123456789abcdef0123456789abcdef01234567",
        GalleryAdapterTestCase.entries.map { it.name }.toSet(),
      ),
    )
  }

  @After
  fun clearValidationEvidenceAfterTransportTests() {
    GalleryAdapterValidationEvidence.installForTest(null)
  }


  @Test
  fun openRouterRejectsWorkspaceFileIdsBeforeChatCompletionsDispatch() = runBlocking {
    var requests = 0
    val client = HttpClient(MockEngine {
      requests++
      respond(
        """{"choices":[{"message":{"content":"unexpected"},"finish_reason":"stop"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val remoteFile = CloudRemoteFileReference(
        provider = CloudProvider.OPENROUTER,
        id = "or_file_test123",
        displayName = "clip.mp4",
        mimeType = "video/mp4",
        sizeBytes = 5L,
        state = CloudRemoteFileState.ACTIVE,
      )
      val failure = runCatching {
        source.generate(
          request(CloudProvider.OPENROUTER).copy(
            stream = false,
            operation = CloudOperation.VIDEO_ANALYSIS,
            messages = listOf(CloudChatMessage(
              role = CloudMessageRole.USER,
              content = "Analyze this video.",
              remoteFileReferences = listOf(remoteFile),
            )),
          ),
        )
      }.exceptionOrNull() as CloudProviderException

      assertEquals(CloudProviderErrorKind.INVALID_REQUEST, failure.normalizedError.kind)
      assertTrue(failure.message.orEmpty().contains("cannot be attached directly"))
      assertEquals(0, requests)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterRejectsUnsupportedAttachmentMimeBeforeDispatch() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond(
        """{"choices":[{"message":{"content":"Unexpected request"},"finish_reason":"stop"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val unsupported = listOf(
        CloudOperation.VIDEO_ANALYSIS to
          CloudChatAttachment("clip.mov", "video/quicktime", byteArrayOf(1)),
        CloudOperation.VIDEO_ANALYSIS to
          CloudChatAttachment("clip.mp4", "video/mp4", byteArrayOf(1)),
        CloudOperation.VIDEO_ANALYSIS to
          CloudChatAttachment("clip.avi", "video/avi", byteArrayOf(1)),
        CloudOperation.AUDIO_TRANSCRIPTION to
          CloudChatAttachment("voice.opus", "audio/opus", byteArrayOf(1)),
        CloudOperation.IMAGE_UNDERSTANDING to
          CloudChatAttachment("vector.svg", "image/svg+xml", byteArrayOf(1)),
        CloudOperation.IMAGE_UNDERSTANDING to
          CloudChatAttachment("bitmap.bmp", "image/bmp", byteArrayOf(1)),
      )
      unsupported.forEach { (operation, attachment) ->
        val failure = runCatching {
          source.generate(attachmentRequest(CloudProvider.OPENROUTER, operation, attachment))
        }.exceptionOrNull() as CloudProviderException
        assertEquals(CloudProviderErrorKind.INVALID_REQUEST, failure.normalizedError.kind)
        assertTrue(failure.message.orEmpty().contains("does not support attachment MIME type") || failure.message.orEmpty().contains("JPEG, PNG, WebP, and GIF"))
      }
      assertEquals(
        "Unsupported attachments must be rejected before Chat Completions dispatch.",
        0,
        attempts,
      )
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiRejectsUnsupportedRemoteAskImageMimeBeforeDispatch() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond(
        """{"candidates":[{"content":{"parts":[{"text":"Unexpected request"}]},"finishReason":"STOP"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val remoteImage = CloudRemoteFileReference(
        provider = CloudProvider.GEMINI_DEVELOPER,
        id = "files/test_image",
        displayName = "vector.svg",
        mimeType = "image/svg+xml",
        sizeBytes = 3L,
        state = CloudRemoteFileState.ACTIVE,
        uri = "https://generativelanguage.googleapis.com/v1beta/files/test_image",
      )
      val failure = runCatching {
        source.generate(
          request(CloudProvider.GEMINI_DEVELOPER).copy(
            operation = CloudOperation.IMAGE_UNDERSTANDING,
            messages = listOf(CloudChatMessage(
              CloudMessageRole.USER,
              "Describe this image.",
              remoteFileReferences = listOf(remoteImage),
            )),
          ),
        )
      }.exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.INVALID_REQUEST, failure.normalizedError.kind)
      assertTrue(failure.message.orEmpty().contains("JPEG, PNG, WebP, and GIF"))
      assertEquals(0, attempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun imageUnderstandingRejectsUnsupportedImageMimeBeforeEitherProviderDispatches() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond(
        """{"candidates":[{"content":{"parts":[{"text":"Unexpected request"}]},"finishReason":"STOP"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      listOf(CloudProvider.GEMINI_DEVELOPER, CloudProvider.OPENROUTER).forEach { provider ->
        val credentials = FakeCloudCredentialStore(mapOf(provider to "${provider.name}-test-key"))
        val source = if (provider == CloudProvider.GEMINI_DEVELOPER) {
          geminiSource(client, credentials)
        } else {
          openRouterSource(client, credentials)
        }
        listOf("image/svg+xml", "image/bmp", "image/tiff").forEach { mimeType ->
          val attachment = CloudChatAttachment("unsupported-image", mimeType, byteArrayOf(1, 2, 3))
          val request = attachmentRequest(provider, CloudOperation.IMAGE_UNDERSTANDING, attachment)
          listOf(false, true).forEach { streaming ->
            val failure = runCatching {
              if (streaming) source.stream(request.copy(stream = true)).toList()
              else source.generate(request)
            }.exceptionOrNull() as CloudProviderException
            assertEquals(CloudProviderErrorKind.INVALID_REQUEST, failure.normalizedError.kind)
            assertTrue(failure.message.orEmpty().contains("JPEG, PNG, WebP, and GIF"))
          }
        }
      }
      assertEquals("Unsupported image formats must never reach either provider", 0, attempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterNormalizesInBandErrorEventsAndGenerationIds() = runBlocking {
    assertEquals(
      "Bearer [redacted] and [redacted]",
      sanitizedOpenRouterProviderMessage("Bearer sk-or-v1-1234567890 and AIza1234567890"),
    )
    assertEquals(CloudProviderErrorKind.AUTHENTICATION, openRouterProviderErrorKind(401, "Unauthorized", "authentication"))
    assertEquals(CloudProviderErrorKind.PERMISSION, openRouterProviderErrorKind(403, "Forbidden", "permission_denied"))
    assertEquals(CloudProviderErrorKind.QUOTA_EXHAUSTED, openRouterProviderErrorKind(402, "No credits", "payment_required"))
    assertEquals(CloudProviderErrorKind.RATE_LIMIT, openRouterProviderErrorKind(429, "Slow down", "rate_limit_exceeded"))
    assertEquals(
      CloudProviderErrorKind.QUOTA_EXHAUSTED,
      openRouterProviderErrorKind(429, "Daily free-model quota exhausted", "rate_limit_exceeded"),
    )
    assertEquals(CloudProviderErrorKind.NETWORK, openRouterProviderErrorKind(504, "Timed out", "timeout"))
    assertEquals(CloudProviderErrorKind.SERVER, openRouterProviderErrorKind(503, "Busy", "provider_overloaded"))
    assertEquals(CloudProviderErrorKind.MODEL_UNAVAILABLE, openRouterProviderErrorKind(404, "Missing", "not_found"))
    assertEquals(CloudProviderErrorKind.CONTENT_POLICY, openRouterProviderErrorKind(403, "Blocked", "content_policy_violation"))
    assertEquals(CloudProviderErrorKind.INVALID_REQUEST, openRouterProviderErrorKind(400, "Bad input", "invalid_prompt"))
    val topLevelStreamClient = HttpClient(MockEngine {
      respond(
        """data: {"id":"gen-top","error":{"code":502,"message":"Provider disconnected"},"choices":[{"delta":{"content":""},"finish_reason":"error"}]}

""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream"), "X-Generation-Id" to listOf("gen-header-top")),
      )
    })
    try {
      val source = openRouterSource(topLevelStreamClient, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")))
      val failure = runCatching { source.stream(request(CloudProvider.OPENROUTER)).toList() }.exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.SERVER, failure.normalizedError.kind)
      assertEquals(502, failure.normalizedError.httpStatus)
      assertEquals("gen-header-top", failure.normalizedError.providerRequestId)
    } finally { topLevelStreamClient.close() }

    val choiceStreamClient = HttpClient(MockEngine {
      respond(
        """data: {"id":"gen-choice","choices":[{"delta":{"content":""},"finish_reason":"error","error":{"code":502,"message":"Upstream failed"}}]}

""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = openRouterSource(choiceStreamClient, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")))
      val failure = runCatching { source.stream(request(CloudProvider.OPENROUTER)).toList() }.exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.SERVER, failure.normalizedError.kind)
      assertEquals(502, failure.normalizedError.httpStatus)
      assertEquals("gen-choice", failure.normalizedError.providerRequestId)
    } finally { choiceStreamClient.close() }

    val jsonClient = HttpClient(MockEngine {
      respond(
        """{"id":"gen-json","choices":[{"message":{"content":"partial"},"finish_reason":"error","error":{"code":502,"message":"Upstream failed"}}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = openRouterSource(jsonClient, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")))
      val failure = runCatching { source.generate(request(CloudProvider.OPENROUTER).copy(stream = false)) }.exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.SERVER, failure.normalizedError.kind)
      assertEquals(502, failure.normalizedError.httpStatus)
      assertEquals("gen-json", failure.normalizedError.providerRequestId)
    } finally { jsonClient.close() }
  }

  @Test
  fun geminiRejectsMalformedStreamedFunctionCalls() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """data: {"candidates":[{"content":{"parts":[{"functionCall":"not-an-object"}]},"finishReason":"STOP"}]}

""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = geminiSource(client, FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")))
      val failure = runCatching { source.stream(request(CloudProvider.GEMINI_DEVELOPER)).toList() }
        .exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.UNKNOWN, failure.normalizedError.kind)
      assertTrue(failure.message.orEmpty().contains("malformed"))
    } finally { client.close() }

    val languageBlockedClient = HttpClient(MockEngine {
      respond(
        """data: {"candidates":[{"finishReason":"LANGUAGE"}]}

""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = geminiSource(languageBlockedClient, FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")))
      val result = source.stream(request(CloudProvider.GEMINI_DEVELOPER)).toList()
        .filterIsInstance<CloudStreamEvent.Completed>().single().result
      assertEquals(CloudFinishReason.CONTENT_FILTER, result.finishReason)
      assertTrue(result.text.isEmpty())
    } finally { languageBlockedClient.close() }

    val accountLimitedClient = HttpClient(MockEngine {
      respond(
        """data: {"candidates":[{"finishReason":"PUP_LIMITED_DISABLED"}]}

""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = geminiSource(accountLimitedClient, FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")))
      val failure = runCatching { source.stream(request(CloudProvider.GEMINI_DEVELOPER)).toList() }
        .exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.PERMISSION, failure.normalizedError.kind)
    } finally { accountLimitedClient.close() }

    val nonObjectClient = HttpClient(MockEngine {
      respond(
        """data: ["unexpected"]

""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = geminiSource(nonObjectClient, FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")))
      val failure = runCatching { source.stream(request(CloudProvider.GEMINI_DEVELOPER)).toList() }
        .exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.UNKNOWN, failure.normalizedError.kind)
      assertTrue(failure.message.orEmpty().contains("non-object"))
    } finally { nonObjectClient.close() }
  }

  @Test
  fun openRouterRejectsMalformedStreamedToolCallFragments() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """data: {"choices":[{"delta":{"tool_calls":[{"function":{"name":"lookup"}}]},"finish_reason":"tool_calls"}]}

data: [DONE]

""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = openRouterSource(client, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")))
      val failure = runCatching { source.stream(request(CloudProvider.OPENROUTER)).toList() }
        .exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.UNKNOWN, failure.normalizedError.kind)
      assertTrue(failure.message.orEmpty().contains("without an index"))
    } finally { client.close() }

    val nonObjectClient = HttpClient(MockEngine {
      respond(
        """data: [1,2]

data: [DONE]

""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = openRouterSource(nonObjectClient, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")))
      val failure = runCatching { source.stream(request(CloudProvider.OPENROUTER)).toList() }
        .exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.UNKNOWN, failure.normalizedError.kind)
      assertTrue(failure.message.orEmpty().contains("non-object"))
    } finally { nonObjectClient.close() }

    val unknownFinishClient = HttpClient(MockEngine {
      respond(
        """data: {"choices":[{"delta":{"content":"partial"},"finish_reason":"future_reason"}]}

data: [DONE]

""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = openRouterSource(unknownFinishClient, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")))
      val failure = runCatching { source.stream(request(CloudProvider.OPENROUTER)).toList() }
        .exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.UNKNOWN, failure.normalizedError.kind)
      assertTrue(failure.message.orEmpty().contains("unsupported finish reason"))
    } finally { unknownFinishClient.close() }
  }

  @Test
  fun geminiRejectsBlockedAndMalformedNonStreamingResponses() = runBlocking {
    val blockedClient = HttpClient(MockEngine {
      respond("""{"promptFeedback":{"blockReason":"SAFETY"}}""", HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val source = geminiSource(blockedClient, FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")))
      val failure = runCatching { source.generate(request(CloudProvider.GEMINI_DEVELOPER).copy(stream = false)) }
        .exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.CONTENT_POLICY, failure.normalizedError.kind)
      assertTrue(failure.message.orEmpty().contains("SAFETY"))
    } finally { blockedClient.close() }

    val languageBlockedClient = HttpClient(MockEngine {
      respond(
        """{"candidates":[{"finishReason":"LANGUAGE"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(languageBlockedClient, FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")))
      val result = source.generate(request(CloudProvider.GEMINI_DEVELOPER).copy(stream = false))
      assertEquals(CloudFinishReason.CONTENT_FILTER, result.finishReason)
      assertTrue(result.text.isEmpty())
    } finally { languageBlockedClient.close() }

    val accountLimitedClient = HttpClient(MockEngine {
      respond(
        """{"candidates":[{"finishReason":"PUP_LIMITED_DISABLED"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(accountLimitedClient, FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")))
      val failure = runCatching {
        source.generate(request(CloudProvider.GEMINI_DEVELOPER).copy(stream = false))
      }.exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.PERMISSION, failure.normalizedError.kind)
      assertEquals(null, failure.normalizedError.httpStatus)
    } finally { accountLimitedClient.close() }

    listOf("""{"candidates":[]}""", """{"candidates":[{"content":{"parts":[{"text":"No finish"}]}}]}""", "not-json").forEach { body ->
      val client = HttpClient(MockEngine {
        respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
      })
      try {
        val source = geminiSource(client, FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")))
        val failure = runCatching { source.generate(request(CloudProvider.GEMINI_DEVELOPER).copy(stream = false)) }
          .exceptionOrNull() as CloudProviderException
        assertEquals(CloudProviderErrorKind.UNKNOWN, failure.normalizedError.kind)
      } finally { client.close() }
    }
  }



  @Test
  fun readCloudSseLineEnforcesIdleTimeoutAndPropagatesCancellation() = runBlocking {
    val idleChannel = ByteChannel(autoFlush = true)
    val timeout = runCatching { readCloudSseLine(idleChannel, idleTimeoutMillis = 10) }.exceptionOrNull()
    assertTrue(timeout is IOException)
    assertTrue(timeout?.message.orEmpty().contains("idle"))

    val cancelledChannel = ByteChannel(autoFlush = true)
    val read = async { readCloudSseLine(cancelledChannel, idleTimeoutMillis = 30_000) }
    read.cancel()
    val cancellation = runCatching { read.await() }.exceptionOrNull()
    assertTrue(cancellation is CancellationException)
  }

  @Test
  fun geminiHandlesSseCommentsAndMultilineData() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """: keepalive

data: {
data: "candidates":[{"content":{"parts":[{"text":"Gemini framed."}]},"finishReason":"STOP"}],"responseId":"gemini-sse-response-id"}
""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = geminiSource(client, FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")))
      val result = source.stream(request(CloudProvider.GEMINI_DEVELOPER)).toList()
        .filterIsInstance<CloudStreamEvent.Completed>().single().result
      assertEquals("Gemini framed.", result.text)
      assertEquals(CloudFinishReason.STOP, result.finishReason)
      assertEquals("gemini-sse-response-id", result.providerRequestId)
    } finally { client.close() }
  }

  @Test
  fun openRouterHandlesSseCommentsMultilineDataAndUsageChunks() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """: keepalive

data: {"id":"gen-framed",
data: "choices":[{"delta":{"content":"OpenRouter framed."},"finish_reason":"stop"}]}

data: {"choices":[],"usage":{"prompt_tokens":7,"completion_tokens":3,"total_tokens":10}}

data: [DONE]

""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = openRouterSource(client, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")))
      val result = source.stream(request(CloudProvider.OPENROUTER)).toList()
        .filterIsInstance<CloudStreamEvent.Completed>().single().result
      assertEquals("OpenRouter framed.", result.text)
      assertEquals(CloudFinishReason.STOP, result.finishReason)
      assertEquals(7L, result.usage.inputTokens)
      assertEquals(3L, result.usage.outputTokens)
      assertEquals("gen-framed", result.providerRequestId)

      val multibyteEvent = StringBuilder()
      val oversizedUtf8 = "界".repeat((MAX_CLOUD_SSE_EVENT_BYTES / 3) + 1)
      val eventFailure = runCatching {
        appendCloudSseEventData(multibyteEvent, oversizedUtf8, CloudProvider.OPENROUTER)
      }.exceptionOrNull()
      assertTrue("SSE event size must be measured in UTF-8 bytes, not UTF-16 characters.",
        eventFailure is CloudProviderException)
    } finally { client.close() }
  }

  @Test
  fun openRouterParsesTextContentBlocksAndRejectsUnsupportedOutput() = runBlocking {
    val textClient = HttpClient(MockEngine {
      respond(
        """{"choices":[{"message":{"content":[{"type":"text","text":"First "},{"type":"text","text":"second."}]},"finish_reason":"stop"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = openRouterSource(textClient, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")))
      val result = source.generate(request(CloudProvider.OPENROUTER).copy(stream = false))
      assertEquals("First second.", result.text)
    } finally { textClient.close() }

    val unsupportedClient = HttpClient(MockEngine {
      respond(
        """{"choices":[{"message":{"content":[{"type":"image","image_url":{"url":"data:image/png;base64,AQI="}}]},"finish_reason":"stop"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = openRouterSource(unsupportedClient, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")))
      val failure = runCatching { source.generate(request(CloudProvider.OPENROUTER).copy(stream = false)) }
        .exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.UNKNOWN, failure.normalizedError.kind)
      assertTrue(failure.message.orEmpty().contains("unsupported non-text output block"))
    } finally { unsupportedClient.close() }
  }

  @Test
  fun openRouterRejectsMalformedNonStreamingResponses() = runBlocking {
    listOf("""{"choices":[]}""", """{"choices":[{"message":{"content":"No finish"}}]}""", "[]",
      """{"choices":[{"message":{"tool_calls":[{"function":{"name":"lookup","arguments":"[]"}}]},"finish_reason":"tool_calls"}]}""",
      "not-json").forEach { body ->
      val client = HttpClient(MockEngine {
        respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
      })
      try {
        val source = openRouterSource(client, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")))
        val failure = runCatching { source.generate(request(CloudProvider.OPENROUTER).copy(stream = false)) }
          .exceptionOrNull() as CloudProviderException
        assertEquals(CloudProviderErrorKind.UNKNOWN, failure.normalizedError.kind)
      } finally { client.close() }
    }
  }

  @Test
  fun gemini503ExhaustsBoundedRetryAndDoesNotExposeProviderBody() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine { request ->
      attempts++
      assertTrue(request.url.toString().substringBefore('?').endsWith(":generateContent"))
      assertTrue(!request.url.toString().contains("fake-test-secret"))
      respond(
        "Provider body containing fake-test-secret",
        HttpStatusCode.ServiceUnavailable,
        headersOf("Retry-After" to listOf("0"), "x-request-id" to listOf("request-503")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "fake-test-secret")),
      )
      val failure = runCatching {
        source.generateWithBoundedRetry(request(CloudProvider.GEMINI_DEVELOPER).copy(stream = false))
      }.exceptionOrNull() as CloudProviderException
      assertEquals(2, attempts)
      assertEquals(503, failure.normalizedError.httpStatus)
      assertEquals("request-503", failure.normalizedError.providerRequestId)
      assertTrue(failure.message.orEmpty().contains("temporarily unavailable"))
      assertTrue(!failure.message.orEmpty().contains("fake-test-secret"))
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiStreamingSendsAuthenticatedRequestAndMapsUsageAndTerminalState() = runBlocking {
    val responseBody = """
      data: {"candidates":[{"content":{"parts":[{"text":"Hello from Gemini."}]},"finishReason":"STOP"}],"responseId":"gemini-body-request","usageMetadata":{"promptTokenCount":11,"candidatesTokenCount":4,"totalTokenCount":15,"cachedContentTokenCount":3,"thoughtsTokenCount":5,"toolUsePromptTokenCount":2}}

    """.trimIndent()
    var capturedUrl = ""
    var capturedKey: String? = null
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedUrl = request.url.toString()
      capturedKey = request.headers["x-goog-api-key"]
      capturedBody = (request.body as TextContent).text
      respond(
        responseBody,
        HttpStatusCode.OK,
        headersOf(
          HttpHeaders.ContentType to listOf("text/event-stream"),
          "x-request-id" to listOf("gemini-test-request"),
        ),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val events = source.stream(request(CloudProvider.GEMINI_DEVELOPER)).toList()
      val completed = events.filterIsInstance<CloudStreamEvent.Completed>().single().result

      assertTrue(capturedUrl.contains("/v1beta/models/gemini-test:streamGenerateContent?alt=sse"))
      assertEquals("gemini-test-key", capturedKey)
      assertTrue(capturedBody.contains("\"role\":\"user\""))
      assertTrue(capturedBody.contains("\"text\":\"Say hello\""))
      assertEquals("Hello from Gemini.", completed.text)
      assertEquals(CloudFinishReason.STOP, completed.finishReason)
      assertEquals(11L, completed.usage.inputTokens)
      assertEquals(4L, completed.usage.outputTokens)
      assertEquals(3L, completed.usage.cachedInputTokens)
      assertEquals(5L, completed.usage.thoughtTokens)
      assertEquals(2L, completed.usage.toolUsePromptTokens)
      assertEquals("gemini-test-request", completed.providerRequestId)
      assertTrue(completed.requestDurationMillis != null && completed.requestDurationMillis >= 0L)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiTextOperationsCompleteJsonRoundTrip() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"candidates":[{"content":{"parts":[{"text":"Gemini reply."}]},"finishReason":"STOP"}],"responseId":"gemini-json-response-id"}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      listOf(CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION).forEach { operation ->
        val result = source.generate(request(CloudProvider.GEMINI_DEVELOPER).copy(
          stream = false,
          operation = operation,
        ))
        assertEquals("Gemini reply.", result.text)
        assertEquals("gemini-json-response-id", result.providerRequestId)
        assertTrue(result.requestDurationMillis != null && result.requestDurationMillis >= 0L)
      }
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterReturnsRateLimitHeadersAndRequestTiming() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"id":"rate-meta","choices":[{"message":{"content":"Ready."},"finish_reason":"stop"}]}""",
        HttpStatusCode.OK,
        headersOf(
          HttpHeaders.ContentType to listOf("application/json"),
          "X-Ratelimit-Limit-Tokens" to listOf("12000"),
          "X-Ratelimit-Remaining-Tokens" to listOf("8400"),
          "X-Ratelimit-Reset-Tokens" to listOf("58s"),
          "X-Ratelimit-Limit-Requests" to listOf("60"),
          "X-Ratelimit-Remaining-Requests" to listOf("42"),
          "X-Ratelimit-Reset-Requests" to listOf("1m30s"),
        ),
      )
    })
    try {
      val source = openRouterSource(
        client, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val result = source.generate(request(CloudProvider.OPENROUTER).copy(stream = false))
      assertEquals("Ready.", result.text)
      assertTrue(result.requestDurationMillis != null && result.requestDurationMillis >= 0L)
      assertEquals(12_000L, result.rateLimit?.tokens?.limit)
      assertEquals(8_400L, result.rateLimit?.tokens?.remaining)
      assertEquals(58_000L, result.rateLimit?.tokens?.resetAfterMillis)
      assertEquals(60L, result.rateLimit?.requests?.limit)
      assertEquals(42L, result.rateLimit?.requests?.remaining)
      assertEquals(90_000L, result.rateLimit?.requests?.resetAfterMillis)
    } finally {
      client.close()
    }

    assertEquals(90_000L, parseProviderResetDurationMillis("1m30s"))
    assertEquals(null, parseProviderResetDurationMillis("58 seconds"))
    val errorMetadata = parseOpenRouterRateLimitMetadata(
      headersOf("X-RateLimit-Limit" to listOf("20"), "X-RateLimit-Remaining" to listOf("0")),
      """{"error":{"metadata":{"limit_source":"openrouter_new_account"}}}""",
    )
    assertEquals(20L, errorMetadata?.requests?.limit)
    assertEquals(0L, errorMetadata?.requests?.remaining)
    assertEquals("openrouter_new_account", errorMetadata?.limitSource)

    val limitedClient = HttpClient(MockEngine {
      respond(
        """{"error":{"code":429,"message":"Rate limit exceeded","metadata":{"error_type":"rate_limit_exceeded","limit_source":"openrouter_guardrail_rate_limit"}}}""",
        HttpStatusCode.TooManyRequests,
        headersOf(
          HttpHeaders.ContentType to listOf("application/json"),
          "Retry-After" to listOf("12"),
          "X-Should-Retry" to listOf("false"),
          "X-Ratelimit-Limit-Tokens" to listOf("1000"),
          "X-Ratelimit-Remaining-Tokens" to listOf("0"),
          "X-Ratelimit-Reset-Tokens" to listOf("12s"),
        ),
      )
    })
    try {
      val source = openRouterSource(
        limitedClient, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val failure = runCatching {
        source.generate(request(CloudProvider.OPENROUTER).copy(stream = false))
      }.exceptionOrNull() as CloudProviderException
      assertEquals(CloudProviderErrorKind.RATE_LIMIT, failure.normalizedError.kind)
      assertEquals(false, failure.normalizedError.rateLimit?.shouldRetry)
      assertEquals("openrouter_guardrail_rate_limit", failure.normalizedError.rateLimit?.limitSource)
      assertEquals(0L, failure.normalizedError.rateLimit?.tokens?.remaining)
      assertEquals(12L, failure.normalizedError.retryAfterSeconds)
      assertTrue(
        failure.normalizedError.requestDurationMillis != null &&
          failure.normalizedError.requestDurationMillis >= 0L,
      )
    } finally {
      limitedClient.close()
    }
  }

  @Test
  fun openRouterTextOperationsCompleteJsonRoundTrip() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"id":"openrouter-json-generation-id","choices":[{"message":{"content":"OpenRouter reply."},"finish_reason":"stop"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      listOf(CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION).forEach { operation ->
        val result = source.generate(request(CloudProvider.OPENROUTER).copy(
          stream = false,
          operation = operation,
        ))
        assertEquals("OpenRouter reply.", result.text)
        assertEquals("openrouter-json-generation-id", result.providerRequestId)
      }
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiAttachmentOperationsCompleteStreamingRoundTrip() = runBlocking {
    val capturedBodies = mutableListOf<String>()
    val client = HttpClient(MockEngine { request ->
      capturedBodies += (request.body as TextContent).text
      respond(
        """data: {"candidates":[{"content":{"parts":[{"text":"Gemini media reply."}]},"finishReason":"STOP"}]}

""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      listOf(
        CloudOperation.IMAGE_UNDERSTANDING to CloudChatAttachment(
        "photo.png",
        "image/png",
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
      ),
        CloudOperation.AUDIO_TRANSCRIPTION to CloudChatAttachment("voice.wav", "audio/wav", byteArrayOf(1, 2)),
        CloudOperation.VIDEO_ANALYSIS to CloudChatAttachment("clip.mp4", "video/mp4", byteArrayOf(1, 2)),
        CloudOperation.DOCUMENT_ANALYSIS to CloudChatAttachment("notes.pdf", "application/pdf", byteArrayOf(1, 2)),
      ).forEach { (operation, attachment) ->
        val events = source.stream(attachmentRequest(CloudProvider.GEMINI_DEVELOPER, operation, attachment).copy(stream = true)).toList()
        assertEquals("Gemini media reply.", events.filterIsInstance<CloudStreamEvent.Completed>().single().result.text)
      }
      assertEquals(4, capturedBodies.size)
      assertTrue(capturedBodies.any { it.contains("image/png") })
      assertTrue(capturedBodies.any { it.contains("audio/wav") })
      assertTrue(capturedBodies.any { it.contains("video/mp4") })
      assertTrue(capturedBodies.any { it.contains("application/pdf") })
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterSupportedAttachmentOperationsCompleteStreamingRoundTrip() = runBlocking {
    val capturedBodies = mutableListOf<String>()
    val client = HttpClient(MockEngine { request ->
      capturedBodies += (request.body as TextContent).text
      respond(
        """data: {"choices":[{"delta":{"content":"OpenRouter media reply."},"finish_reason":"stop"}]}

data: [DONE]

""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      listOf(
        CloudOperation.IMAGE_UNDERSTANDING to CloudChatAttachment("photo.png", "image/png", byteArrayOf(1, 2)),
        CloudOperation.AUDIO_TRANSCRIPTION to CloudChatAttachment("voice.wav", "audio/wav", byteArrayOf(1, 2)),
        CloudOperation.DOCUMENT_ANALYSIS to CloudChatAttachment("notes.pdf", "application/pdf", byteArrayOf(1, 2)),
      ).forEach { (operation, attachment) ->
        val events = source.stream(attachmentRequest(CloudProvider.OPENROUTER, operation, attachment).copy(stream = true)).toList()
        assertEquals("OpenRouter media reply.", events.filterIsInstance<CloudStreamEvent.Completed>().single().result.text)
      }
      assertEquals(3, capturedBodies.size)
      assertTrue(capturedBodies.any { it.contains("image_url") })
      assertTrue(capturedBodies.any { it.contains("input_audio") })
      assertTrue(capturedBodies.any { it.contains("\"type\":\"file\"") })
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiFunctionDeclarationOmitsUnsupportedAdditionalPropertiesWithoutChangingLocalSchema() = runBlocking {
    val localSchema = """{"type":"object","properties":{"additionalProperties":{"type":"string"},"options":{"type":"object","properties":{"mode":{"type":"string","enum":["fast","safe"]}},"additionalProperties":false}},"required":["options"],"additionalProperties":false}"""
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      respond(
        """{"candidates":[{"content":{"parts":[{"text":"Ready."}]},"finishReason":"STOP"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      source.generate(
        request(CloudProvider.GEMINI_DEVELOPER).copy(
          stream = false,
          tools = listOf(CloudToolDefinition("inspect", "Inspect safely", localSchema)),
        ),
      )
      assertTrue(capturedBody.contains("\"enum\":[\"fast\",\"safe\"]"))
      assertTrue(capturedBody.contains("\"required\":[\"options\"]"))
      assertTrue(capturedBody.contains("\"properties\":{\"additionalProperties\":{\"type\":\"string\"}"))
      assertTrue(!capturedBody.contains("\"additionalProperties\":false"))
      assertTrue(localSchema.contains("\"additionalProperties\":false"))
    } finally {
      client.close()
    }
  }

  @Test
  fun gemini400ProvidesOnlySanitizedUnsupportedSchemaDiagnostic() = runBlocking {
    val body = """{"error":{"code":400,"message":"Invalid JSON payload received. Unknown name \"additionalProperties\" at 'tools[0].function_declarations[0].parameters': Cannot find field. Secret: private-user-content"}}"""
    val client = HttpClient(MockEngine {
      respond(body, HttpStatusCode.BadRequest, headersOf("x-request-id" to listOf("safe-request-id")))
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "private-api-key")),
      )
      val failure = runCatching {
        source.stream(request(CloudProvider.GEMINI_DEVELOPER)).toList()
      }.exceptionOrNull() as CloudProviderException
      assertEquals(400, failure.normalizedError.httpStatus)
      assertEquals("safe-request-id", failure.normalizedError.providerRequestId)
      assertTrue(failure.message.orEmpty().contains("additionalProperties field"))
      assertTrue(!failure.message.orEmpty().contains("private-user-content"))
      assertTrue(!failure.message.orEmpty().contains("private-api-key"))
    } finally {
      client.close()
    }
  }

  @Test
  fun gemini3SerializesOriginalThoughtSignatureAndProviderFunctionResponseId() = runBlocking {
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      respond(
        """{"candidates":[{"content":{"parts":[{"text":"Done"}]},"finishReason":"STOP"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val rawPart = """{"functionCall":{"name":"lookup","id":"provider-call-7","args":{"city":"NYC"}},"thoughtSignature":"opaque-signature"}"""
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      source.generate(
        request(CloudProvider.GEMINI_DEVELOPER, modelId = "gemini-3.8-flash").copy(
          stream = false,
          messages = listOf(
            CloudChatMessage(
              role = CloudMessageRole.ASSISTANT,
              content = "",
              toolCalls = listOf(CloudToolCall(
                id = "gallery-internal-id",
                name = "lookup",
                argumentsJson = """{"city":"NYC"}""",
                providerToolCallId = "provider-call-7",
                providerCallPartJson = rawPart,
              )),
            ),
            CloudChatMessage(
              role = CloudMessageRole.TOOL,
              content = "found NYC",
              toolCallId = "gallery-internal-id",
              toolName = "lookup",
              providerToolCallId = "provider-call-7",
            ),
          ),
        ),
      )
      assertTrue(capturedBody.contains("\"thoughtSignature\":\"opaque-signature\""))
      assertTrue(capturedBody.contains("\"id\":\"provider-call-7\""))
      assertTrue(!capturedBody.contains("\"id\":\"gallery-internal-id\""))
    } finally {
      client.close()
    }
  }

  @Test
  fun gemini3RejectsToolCallWithoutRequiredThoughtSignatureBeforeDispatch() = runBlocking {
    val responseBody = """
      data: {"candidates":[{"content":{"parts":[{"functionCall":{"name":"lookup","args":{"city":"NYC"}}}]},"finishReason":"STOP"}]}

    """.trimIndent()
    val client = HttpClient(MockEngine {
      respond(responseBody, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("text/event-stream")))
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val failure = runCatching {
        source.stream(request(CloudProvider.GEMINI_DEVELOPER, modelId = "gemini-3.8-flash")).toList()
      }.exceptionOrNull()
      assertTrue(failure is CloudProviderException)
      assertTrue(failure?.message.orEmpty().contains("thought signature"))
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiImageUnderstandingSerializesAuthenticatedImageAndReturnsText() = runBlocking {
    var capturedBody = ""
    var capturedKey: String? = null
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      capturedKey = request.headers["x-goog-api-key"]
      assertTrue(request.url.toString().endsWith(":generateContent"))
      respond(
        """{"candidates":[{"content":{"parts":[{"text":"A blue square."}]},"finishReason":"STOP"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val result = source.generate(attachmentRequest(
        CloudProvider.GEMINI_DEVELOPER, CloudOperation.IMAGE_UNDERSTANDING,
        CloudChatAttachment("photo.png", "image/png", byteArrayOf(1, 2)),
      ))
      assertEquals("A blue square.", result.text)
      assertEquals("gemini-test-key", capturedKey)
      assertTrue(capturedBody.contains("\"mimeType\":\"image/png\""))
      assertTrue(capturedBody.contains("\"data\":\"iVBORw0KGgo=\""))
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiImageOperationsRejectStreamingBeforeProviderDispatch() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val failure = runCatching {
        source.stream(geminiImageGenerationRequest().copy(stream = true)).toList()
      }.exceptionOrNull()
      assertTrue(failure is IllegalArgumentException)
      assertTrue(failure?.message.orEmpty().contains("non-streaming Interactions API"))
      assertEquals(0, attempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiImageGenerationParsesInlineImageAndText() = runBlocking {
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      assertTrue(request.url.toString().endsWith("/v1beta/interactions"))
      respond(
        """{"id":"interaction-1","status":"completed","output_text":"A blue square.","steps":[{"type":"model_output","content":[{"type":"text","text":"A blue square."},{"type":"image","thought":true,"mime_type":"image/png","data":"iVBORw0KGgo="},{"type":"image","mime_type":"image/png","data":"iVBORw0KGgo="}]}],"output_image":{"mime_type":"image/png","data":"iVBORw0KGgo="}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val result = source.generate(geminiImageGenerationRequest())
      assertEquals("A blue square.", result.text)
      assertEquals(1, result.images.size)
      assertEquals("image/png", result.images.single().mimeType)
      assertEquals(
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).toList(),
        result.images.single().copyBytes().toList(),
      )
      assertTrue(capturedBody.contains("\"response_format\":{\"type\":\"image\"}"))
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiImageEditingSerializesReferenceImageAndParsesInlineImage() = runBlocking {
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      respond(
        """{"id":"interaction-2","status":"completed","steps":[{"type":"model_output","content":[{"type":"image","mime_type":"image/png","data":"iVBORw0KGgo="}]}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val result = source.generate(geminiImageEditingRequest())
      assertEquals(1, result.images.size)
      assertTrue(capturedBody.contains("\"type\":\"image\""))
      assertTrue(capturedBody.contains("\"mime_type\":\"image/png\""))
      assertTrue(capturedBody.contains("\"data\":\"AQI=\""))
      assertTrue(capturedBody.contains("\"store\":false"))
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiGenerateContentOnlyImageModelIsRejectedBeforeInteractionsDispatch() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond(
        """{"id":"unexpected","status":"completed","output_image":{"mime_type":"image/png","data":"iVBORw0KGgo="}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val base = geminiImageEditingRequest()
      val unsupportedId = "gemini-2.5-flash-image"
      val unsupported = base.copy(
        model = base.model.copy(
          id = unsupportedId,
          registryMetadata = base.model.registryMetadata!!.copy(exactModelId = unsupportedId),
        ),
      )
      val failure = runCatching { source.generate(unsupported) }.exceptionOrNull()
      assertTrue(failure is IllegalArgumentException)
      assertTrue(failure?.message.orEmpty().contains("not documented"))
      assertEquals(0, attempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiImageInteractionRejectsSerializedRequestOverTwentyMiBBeforeDispatch() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond(
        """{"id":"unexpected","status":"completed","output_image":{"mime_type":"image/png","data":"iVBORw0KGgo="}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val firstImage = CloudChatAttachment(
        "large-a.png", "image/png", ByteArray(8 * 1024 * 1024),
      )
      val secondImage = CloudChatAttachment(
        "large-b.png", "image/png", ByteArray(8 * 1024 * 1024),
      )
      val base = attachmentRequest(
        CloudProvider.GEMINI_DEVELOPER,
        CloudOperation.IMAGE_EDITING,
        firstImage,
      )
      val modelId = "gemini-3.1-flash-image"
      val model = base.model.copy(
        id = modelId,
        registryMetadata = base.model.registryMetadata!!.copy(exactModelId = modelId),
      )
      val messages = base.messages.map { it.copy(attachments = listOf(firstImage, secondImage)) }
      val failure = runCatching {
        source.generate(base.copy(model = model, messages = messages))
      }.exceptionOrNull()
      assertTrue(failure is IllegalArgumentException)
      assertTrue(failure?.message.orEmpty().contains("20 MiB"))
      assertEquals(0, attempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiRejectsMalformedGeneratedImageParts() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"id":"interaction-3","status":"completed","steps":[{"type":"model_output","content":[{"type":"image","mime_type":"image/png","data":"not-base64"}]}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val failure = runCatching { source.generate(geminiImageGenerationRequest()) }.exceptionOrNull()
      assertTrue(failure is CloudProviderException)
      assertTrue(failure?.message.orEmpty().contains("malformed base64"))
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiImageInteractionUsesApiRevisionAndApiKeyHeaders() = runBlocking {
    val client = HttpClient(MockEngine { request ->
      assertEquals("2026-05-20", request.headers["Api-Revision"])
      assertEquals("gemini-test-key", request.headers["x-goog-api-key"])
      respond(
        """{"id":"interaction-4","status":"completed","output_image":{"mime_type":"image/png","data":"iVBORw0KGgo="}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      assertEquals(1, source.generate(geminiImageGenerationRequest()).images.size)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiImageInteractionOmitsUnsupportedStateFields() = runBlocking {
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      respond(
        """{"id":"interaction-5","status":"completed","output_image":{"mime_type":"image/png","data":"iVBORw0KGgo="}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      source.generate(geminiImageGenerationRequest())
      assertTrue(capturedBody.contains("\"store\":false"))
      assertFalse(capturedBody.contains("\"background\""))
      assertFalse(capturedBody.contains("\"previous_interaction_id\""))
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiImageInteractionNormalizesProviderError() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"error":{"message":"quota exhausted"}}""",
        HttpStatusCode.TooManyRequests,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val failure = runCatching { source.generate(geminiImageGenerationRequest()) }.exceptionOrNull()
      assertTrue(failure is CloudProviderException)
      assertEquals(429, (failure as CloudProviderException).normalizedError.httpStatus)
    } finally {
      client.close()
    }
  }

  private fun geminiImageGenerationRequest(): CloudInferenceRequest {
    val base = request(CloudProvider.GEMINI_DEVELOPER, modelId = "gemini-3.1-flash-image")
    return base.copy(
      stream = false,
      operation = CloudOperation.IMAGE_GENERATION,
      model = base.model.copy(
        capabilities = base.model.capabilities.copy(
          outputModalities = setOf(ModelModality.IMAGE),
        ),
      ),
    )
  }

  private fun geminiImageEditingRequest(): CloudInferenceRequest {
    val base = attachmentRequest(
      CloudProvider.GEMINI_DEVELOPER,
      CloudOperation.IMAGE_EDITING,
      CloudChatAttachment("photo.png", "image/png", byteArrayOf(1, 2)),
    )
    return base.copy(
      model = base.model.copy(
        id = "gemini-3.1-flash-image",
        registryMetadata = base.model.registryMetadata!!.copy(
          exactModelId = "gemini-3.1-flash-image",
        ),
        capabilities = base.model.capabilities.copy(
          outputModalities = setOf(ModelModality.IMAGE),
        ),
      ),
    )
  }

  @Test
  fun geminiAudioTranscriptionSerializesAuthenticatedAudioAndReturnsText() = runBlocking {
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      respond(
        """{"candidates":[{"content":{"parts":[{"text":"Hello there."}]},"finishReason":"STOP"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val result = source.generate(attachmentRequest(
        CloudProvider.GEMINI_DEVELOPER, CloudOperation.AUDIO_TRANSCRIPTION,
        CloudChatAttachment("voice.wav", "audio/wav", byteArrayOf(1, 2)),
      ))
      assertEquals("Hello there.", result.text)
      assertTrue(capturedBody.contains("\"mimeType\":\"audio/wav\""))
      assertTrue(capturedBody.contains("\"data\":\"AQI=\""))
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiVideoAnalysisSupportsInlineAndLargeProviderHostedVideoFiles() = runBlocking {
    var capturedBody = ""
    var requestCount = 0
    val client = HttpClient(MockEngine { request ->
      requestCount++
      capturedBody = (request.body as TextContent).text
      respond(
        """{"candidates":[{"content":{"parts":[{"text":"A person walks into frame."}]},"finishReason":"STOP"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val inlineResult = source.generate(attachmentRequest(
        CloudProvider.GEMINI_DEVELOPER, CloudOperation.VIDEO_ANALYSIS,
        CloudChatAttachment("clip.mp4", "video/mp4", byteArrayOf(1, 2)),
      ))
      assertEquals("A person walks into frame.", inlineResult.text)
      assertTrue(capturedBody.contains("\"mimeType\":\"video/mp4\""))
      assertTrue(capturedBody.contains("\"data\":\"AQI=\""))

      val largeFile = CloudRemoteFileReference(
        provider = CloudProvider.GEMINI_DEVELOPER,
        id = "files/video-123",
        uri = "https://generativelanguage.googleapis.com/v1beta/files/video-123",
        displayName = "long-recording.mp4",
        mimeType = "video/mp4",
        sizeBytes = 512L * 1024L * 1024L,
        state = CloudRemoteFileState.ACTIVE,
      )
      val largeResult = source.generate(
        request(CloudProvider.GEMINI_DEVELOPER).copy(
          stream = false,
          operation = CloudOperation.VIDEO_ANALYSIS,
          messages = listOf(CloudChatMessage(
            CloudMessageRole.USER,
            "Find the important moments in this video.",
            remoteFileReferences = listOf(largeFile),
          )),
        ),
      )
      assertEquals("A person walks into frame.", largeResult.text)
      assertTrue(capturedBody.contains("\"fileData\":"))
      assertTrue(capturedBody.contains("\"fileUri\":\"https://generativelanguage.googleapis.com/v1beta/files/video-123\""))
      assertTrue(!capturedBody.contains("\"inlineData\":"))
      assertEquals(2, requestCount)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterImageUnderstandingSerializesImageAndParsesText() = runBlocking {
    var capturedBody = ""
    var authorization: String? = null
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      authorization = request.headers[HttpHeaders.Authorization]
      assertTrue(request.url.toString().endsWith("/api/v1/chat/completions"))
      respond(
        """{"choices":[{"message":{"content":"A blue square."},"finish_reason":"stop"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val result = source.generate(attachmentRequest(
        CloudProvider.OPENROUTER, CloudOperation.IMAGE_UNDERSTANDING,
        CloudChatAttachment("photo.png", "image/png", byteArrayOf(1, 2)),
      ))
      assertEquals("A blue square.", result.text)
      assertEquals("Bearer openrouter-test-key", authorization)
      assertTrue(capturedBody.contains("\"type\":\"image_url\""))
      assertTrue(capturedBody.contains("data:image/png;base64,AQI="))
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterImagesApiGeneratesAndParsesBoundedInlineArtifacts() = runBlocking {
    var capturedUrl = ""
    var capturedBody = ""
    var authorization: String? = null
    val client = HttpClient(MockEngine { request ->
      capturedUrl = request.url.toString()
      capturedBody = (request.body as TextContent).text
      authorization = request.headers[HttpHeaders.Authorization]
      respond(
        """{"data":[{"b64_json":"iVBORw0KGgo=","media_type":"image/png"}],"usage":{"prompt_tokens":12,"completion_tokens":34,"total_tokens":46}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json"), "X-Generation-Id" to listOf("image-gen-1")),
      )
    })
    try {
      val source = openRouterSource(
        client, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val base = request(CloudProvider.OPENROUTER)
      val imageModel = openRouterImageModel(
        base.model,
        inputModalities = setOf(ModelModality.TEXT),
        supportedParameters = setOf("response_format"),
      )
      val result = source.generate(
        base.copy(
          model = base.model.copy(
            registryMetadata = imageMetadata,
            capabilities = base.model.capabilities.copy(
              inputModalities = setOf(ModelModality.TEXT),
              outputModalities = setOf(ModelModality.IMAGE),
            ),
          ),
          stream = false,
          operation = CloudOperation.IMAGE_GENERATION,
          messages = listOf(CloudChatMessage(CloudMessageRole.USER, "A tiny red fox.")),
        ),
      )
      assertTrue(capturedUrl.endsWith("/api/v1/images"))
      assertEquals("Bearer openrouter-test-key", authorization)
      assertTrue(capturedBody.contains("\"model\":\"openrouter-test\""))
      assertTrue(capturedBody.contains("\"response_format\":\"b64_json\""))
      assertTrue(capturedBody.contains("\"provider\":{\"only\":[\"verified-provider\"]}"))
      assertTrue(capturedBody.contains("\"prompt\":\"A tiny red fox.\""))
      assertEquals("image-gen-1", result.providerRequestId)
      assertEquals(12L, result.usage.inputTokens)
      assertEquals(34L, result.usage.outputTokens)
      assertEquals(1, result.images.size)
      assertEquals("image/png", result.images.single().mimeType)
      result.images.forEach { it.clear() }
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterImagesApiDoesNotRetryBillableFailures() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond(
        """{"error":{"message":"Image provider temporarily unavailable."}}""",
        HttpStatusCode.ServiceUnavailable,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = openRouterSource(
        client, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val base = request(CloudProvider.OPENROUTER)
      val imageModel = openRouterImageModel(
        base.model,
        inputModalities = setOf(ModelModality.TEXT),
        supportedParameters = setOf("response_format"),
      )
      val failure = runCatching {
        source.generate(
          base.copy(
            model = imageModel,
            stream = false,
            operation = CloudOperation.IMAGE_GENERATION,
            messages = listOf(CloudChatMessage(CloudMessageRole.USER, "A tiny red fox.")),
          ),
        )
      }.exceptionOrNull() as CloudProviderException
      assertEquals(1, attempts)
      assertEquals(503, failure.normalizedError.httpStatus)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterImagesApiSendsLocalReferencesAsBase64DataUrls() = runBlocking {
    var capturedBody = ""
    var capturedUrl = ""
    val client = HttpClient(MockEngine { request ->
      capturedUrl = request.url.toString()
      capturedBody = (request.body as TextContent).text
      respond(
        """{"data":[{"b64_json":"iVBORw0KGgo=","media_type":"image/png"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = openRouterSource(
        client, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val base = request(CloudProvider.OPENROUTER)
      val image = CloudChatAttachment(
        "reference.png", "image/png",
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
      )
      val imageModel = openRouterImageModel(
        base.model,
        inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
        supportedParameters = setOf("input_references", "response_format"),
        inputImageRole = "edit",
      )
      val result = source.generate(
        base.copy(
          model = base.model.copy(
            registryMetadata = metadata,
            capabilities = base.model.capabilities.copy(
              inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
              outputModalities = setOf(ModelModality.IMAGE),
            ),
          ),
          stream = false,
          operation = CloudOperation.IMAGE_EDITING,
          messages = listOf(CloudChatMessage(
            CloudMessageRole.USER, "Turn this into a watercolor painting.", attachments = listOf(image),
          )),
        ),
      )
      assertTrue(capturedUrl.endsWith("/api/v1/images"))
      assertTrue(capturedBody.contains("\"input_references\""))
      assertTrue(capturedBody.contains("\"provider\":{\"only\":[\"provider-edit\"]}"))
      assertTrue(capturedBody.contains("data:image/png;base64,iVBORw0KGgo="))
      assertTrue(capturedBody.contains("\"prompt\":\"Turn this into a watercolor painting.\""))
      result.images.forEach { it.clear() }
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterImageEditingRejectsEndpointSpecificInputLimitsBeforeDispatch() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond(
        """{"data":[{"b64_json":"iVBORw0KGgo=","media_type":"image/png"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = openRouterSource(
        client, FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val base = request(CloudProvider.OPENROUTER)
      val image = CloudChatAttachment(
        "reference.png", "image/png",
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
        imageWidth = 32,
        imageHeight = 32,
      )
      val imageModel = openRouterImageModel(
        base.model,
        inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
        supportedParameters = setOf("input_references", "response_format"),
        inputImageRole = "edit",
        imageInputConstraintsJson = """{"formats":["image/jpeg"],"max_content_size_bytes":4,"max_total_content_size_bytes":4,"min_side_length":64,"max_side_length":1024,"max_pixels":100000}""",
      )
      val failure = runCatching {
        source.generate(
          base.copy(
            model = base.model.copy(
              registryMetadata = metadata,
              capabilities = base.model.capabilities.copy(
                inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
                outputModalities = setOf(ModelModality.IMAGE),
              ),
            ),
            stream = false,
            operation = CloudOperation.IMAGE_EDITING,
            messages = listOf(CloudChatMessage(
              CloudMessageRole.USER, "Edit this image.", attachments = listOf(image),
            )),
          ),
        )
      }.exceptionOrNull()
      assertTrue(failure is IllegalArgumentException)
      assertTrue(failure?.message.orEmpty().contains("no provider endpoint"))
      assertEquals(0, attempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterAudioTranscriptionSerializesAudioAndParsesText() = runBlocking {
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      respond(
        """{"choices":[{"message":{"content":"Hello there."},"finish_reason":"stop"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val result = source.generate(attachmentRequest(
        CloudProvider.OPENROUTER, CloudOperation.AUDIO_TRANSCRIPTION,
        CloudChatAttachment("voice.wav", "audio/wav", byteArrayOf(1, 2)),
      ))
      assertEquals("Hello there.", result.text)
      assertTrue(capturedBody.contains("\"type\":\"input_audio\""))
      assertTrue(capturedBody.contains("\"format\":\"wav\""))
      assertTrue(capturedBody.contains("\"data\":\"AQI=\""))
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterVideoAnalysisIsRejectedUntilResponsesAdapterExists() = runBlocking {
    var requestCount = 0
    val client = HttpClient(MockEngine {
      requestCount++
      error("OpenRouter Chat Completions must not receive native video input.")
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val result = runCatching {
        source.generate(attachmentRequest(
          CloudProvider.OPENROUTER, CloudOperation.VIDEO_ANALYSIS,
          CloudChatAttachment("clip.mp4", "video/mp4", byteArrayOf(1, 2)),
        ))
      }
      assertTrue(result.isFailure)
      assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("does not support attachment MIME type"))
      assertEquals(0, requestCount)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiSerializesPdfAsInlineDataWithoutProviderRequest() = runBlocking {
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      respond(
        """{"candidates":[{"content":{"parts":[{"text":"Document summary."}]},"finishReason":"STOP"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val result = source.generate(
        request(CloudProvider.GEMINI_DEVELOPER).copy(
          stream = false,
          operation = CloudOperation.DOCUMENT_ANALYSIS,
          messages = listOf(CloudChatMessage(
            CloudMessageRole.USER,
            "Summarize this PDF.",
            attachments = listOf(CloudChatAttachment("notes.pdf", "application/pdf", byteArrayOf(1, 2))),
          )),
        ),
      )
      assertEquals("Document summary.", result.text)
      assertTrue(capturedBody.contains("\"mimeType\":\"application/pdf\""))
      assertTrue(capturedBody.contains("\"data\":\"AQI=\""))
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterSerializesPdfUsingDocumentedFileContentPart() = runBlocking {
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      respond(
        """{"choices":[{"message":{"content":"Document summary."},"finish_reason":"stop"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val result = source.generate(
        request(CloudProvider.OPENROUTER).copy(
          stream = false,
          operation = CloudOperation.DOCUMENT_ANALYSIS,
          messages = listOf(CloudChatMessage(
            CloudMessageRole.USER,
            "Summarize this PDF.",
            attachments = listOf(CloudChatAttachment("notes.pdf", "application/pdf", byteArrayOf(1, 2))),
          )),
        ),
      )
      assertEquals("Document summary.", result.text)
      assertTrue(capturedBody.contains("\"type\":\"file\""))
      assertTrue(capturedBody.contains("\"filename\":\"notes.pdf\""))
      assertTrue(capturedBody.contains("data:application/pdf;base64,AQI="))
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterNonStreamingReusesProviderIdsForAssistantCallsAndToolResults() = runBlocking {
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      respond(
        """{"choices":[{"message":{"content":"Done."},"finish_reason":"stop"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      source.generate(
        request(CloudProvider.OPENROUTER).copy(
          stream = false,
          messages = listOf(
            CloudChatMessage(
              CloudMessageRole.ASSISTANT,
              "",
              toolCalls = listOf(
                CloudToolCall(
                  id = "gallery-internal-call",
                  name = "lookup",
                  argumentsJson = """{"city":"NYC"}""",
                  providerToolCallId = "provider-call-42",
                ),
              ),
            ),
            CloudChatMessage(
              CloudMessageRole.TOOL,
              """{"result":"found"}""",
              toolCallId = "gallery-internal-call",
              toolName = "lookup",
              providerToolCallId = "provider-call-42",
            ),
          ),
        ),
      )
      assertTrue(capturedBody.contains("\"id\":\"provider-call-42\""))
      assertTrue(capturedBody.contains("\"tool_call_id\":\"provider-call-42\""))
      assertTrue(!capturedBody.contains("gallery-internal-call"))
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterTextStreamingCompletesWithoutToolCalls() = runBlocking {
    val responseBody = """
      data: {"id":"openrouter-text-request","choices":[{"delta":{"content":"Plain text reply."},"finish_reason":"stop"}]}

      data: {"choices":[],"usage":{"prompt_tokens":12,"completion_tokens":4,"total_tokens":16}}

      data: [DONE]

    """.trimIndent()
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      respond(
        responseBody,
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val events = source.stream(request(CloudProvider.OPENROUTER)).toList()
      val completed = events.filterIsInstance<CloudStreamEvent.Completed>().single().result

      assertTrue(capturedBody.contains("\"model\":\"openrouter-test\""))
      assertTrue(capturedBody.contains("\"stream\":true"))
      assertEquals("Plain text reply.", completed.text)
      assertTrue(completed.toolCalls.isEmpty())
      assertEquals(CloudFinishReason.STOP, completed.finishReason)
      assertEquals(12L, completed.usage.inputTokens)
      assertEquals(4L, completed.usage.outputTokens)
      assertEquals("openrouter-text-request", completed.providerRequestId)
      assertTrue(completed.requestDurationMillis != null && completed.requestDurationMillis >= 0L)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterStreamingReassemblesFragmentedToolArgumentsAndUsage() = runBlocking {
    val responseBody = """
      data: {"id":"openrouter-test-request","choices":[{"delta":{"content":"Checking. ","tool_calls":[{"index":0,"id":"call_lookup","type":"function","function":{"name":"lookup","arguments":"{\"city\":"}}]},"finish_reason":null}]}

      data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"New York\"}"}}]},"finish_reason":"tool_calls"}]}

      data: {"choices":[],"usage":{"prompt_tokens":20,"completion_tokens":7,"total_tokens":27}}

      data: [DONE]

    """.trimIndent()
    var capturedUrl = ""
    var capturedAuthorization: String? = null
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedUrl = request.url.toString()
      capturedAuthorization = request.headers[HttpHeaders.Authorization]
      capturedBody = (request.body as TextContent).text
      respond(
        responseBody,
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val events = source.stream(request(CloudProvider.OPENROUTER)).toList()
      val completed = events.filterIsInstance<CloudStreamEvent.Completed>().single().result

      assertTrue(capturedUrl.endsWith("/api/v1/chat/completions"))
      assertEquals("Bearer openrouter-test-key", capturedAuthorization)
      assertTrue(capturedBody.contains("\"model\":\"openrouter-test\""))
      assertTrue(capturedBody.contains("\"stream\":true"))
      assertEquals("Checking. ", completed.text)
      assertEquals(CloudFinishReason.TOOL_CALLS, completed.finishReason)
      assertEquals(1, completed.toolCalls.size)
      assertEquals("call_lookup", completed.toolCalls.single().id)
      assertEquals("lookup", completed.toolCalls.single().name)
      assertEquals("{\"city\":\"New York\"}", completed.toolCalls.single().argumentsJson)
      assertEquals(20L, completed.usage.inputTokens)
      assertEquals(7L, completed.usage.outputTokens)
      assertEquals("openrouter-test-request", completed.providerRequestId)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiHttpAuthenticationFailureIsNormalizedWithoutRetrying() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        "{\"error\":{\"message\":\"Unauthorized\"}}",
        HttpStatusCode.Unauthorized,
        headersOf("x-request-id" to listOf("gemini-auth-failure")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "invalid-test-key")),
      )
      val failure = runCatching {
        source.stream(request(CloudProvider.GEMINI_DEVELOPER)).toList()
      }.exceptionOrNull() as CloudProviderException

      assertEquals(CloudProviderErrorKind.AUTHENTICATION, failure.normalizedError.kind)
      assertEquals(401, failure.normalizedError.httpStatus)
      assertEquals("gemini-auth-failure", failure.normalizedError.providerRequestId)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiStreamingReturnsStructuredFunctionCallsWithoutExecutingThem() = runBlocking {
    val responseBody = """
      data: {"candidates":[{"content":{"parts":[{"functionCall":{"name":"lookup","args":{"city":"NYC"}}}]},"finishReason":"STOP"}]}

    """.trimIndent()
    val client = HttpClient(MockEngine {
      respond(
        responseBody,
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val events = source.stream(request(CloudProvider.GEMINI_DEVELOPER)).toList()
      val completed = events.filterIsInstance<CloudStreamEvent.Completed>().single().result

      assertEquals(CloudFinishReason.TOOL_CALLS, completed.finishReason)
      assertEquals(1, completed.toolCalls.size)
      assertEquals("lookup", completed.toolCalls.single().name)
      assertEquals("{\"city\":\"NYC\"}", completed.toolCalls.single().argumentsJson)
      assertTrue(events.filterIsInstance<CloudStreamEvent.ToolCallDelta>().isNotEmpty())
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterStreamingFailureIncludesBoundedProviderReasonAndClassifiesQuota() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"error":{"message":"Free model daily limit reached. Please retry tomorrow."}}""",
        HttpStatusCode.TooManyRequests,
        headersOf("Retry-After" to listOf("30"), "x-request-id" to listOf("openrouter-quota-1")),
      )
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val failure = runCatching {
        source.stream(request(CloudProvider.OPENROUTER)).toList()
      }.exceptionOrNull() as CloudProviderException

      assertTrue(failure.message.orEmpty().contains("Free model daily limit reached"))
      assertEquals(CloudProviderErrorKind.QUOTA_EXHAUSTED, failure.normalizedError.kind)
      assertEquals(30L, failure.normalizedError.retryAfterSeconds)
      assertEquals("openrouter-quota-1", failure.normalizedError.providerRequestId)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterForbiddenFailureIncludesProviderReasonWithoutRetryClassification() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"error":{"message":"This model is not available for your account."}}""",
        HttpStatusCode.Forbidden,
      )
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val failure = runCatching {
        source.stream(request(CloudProvider.OPENROUTER)).toList()
      }.exceptionOrNull() as CloudProviderException

      assertTrue(failure.message.orEmpty().contains("not available for your account"))
      assertEquals(CloudProviderErrorKind.PERMISSION, failure.normalizedError.kind)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterRejectsStreamThatEndsWithoutDoneMarker() = runBlocking {
    val responseBody = """
      data: {"id":"openrouter-incomplete-request","choices":[{"delta":{"content":"Partial response"},"finish_reason":"stop"}]}

    """.trimIndent()
    val client = HttpClient(MockEngine {
      respond(
        responseBody,
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val failure = runCatching {
        source.stream(request(CloudProvider.OPENROUTER)).toList()
      }.exceptionOrNull() as CloudProviderException

      assertTrue(failure.message.orEmpty().contains("[DONE]"))
      assertEquals("openrouter-incomplete-request", failure.normalizedError.providerRequestId)
    } finally {
      client.close()
    }
  }

  @Test
  fun attachmentDoesNotSelectOrChangeTheExplicitOperationAndMissingMediaFailsPreflight() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val base = request(CloudProvider.GEMINI_DEVELOPER).copy(stream = false)
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val image = CloudChatAttachment("photo.jpg", "image/jpeg", byteArrayOf(1, 2, 3))
      val mismatch = runCatching {
        source.generate(base.copy(messages = listOf(CloudChatMessage(
          CloudMessageRole.USER, "Describe this", attachments = listOf(image),
        )), operation = CloudOperation.TEXT_CONVERSATION))
      }.exceptionOrNull() as CloudProviderException
      assertEquals(0, attempts)
      assertTrue(mismatch.message.orEmpty().contains("requires matching"))

      val missing = runCatching {
        source.generate(base.copy(operation = CloudOperation.IMAGE_UNDERSTANDING))
      }.exceptionOrNull() as CloudProviderException
      assertEquals(0, attempts)
      assertTrue(missing.message.orEmpty().contains("requires matching image input"))
    } finally {
      client.close()
    }
  }

  @Test
  fun cloudImageAttachmentBoundsMustBeCompletePositiveAndWithinPixelLimit() {
    val valid = CloudChatAttachment(
      displayName = "photo.png",
      mimeType = "image/png",
      bytes = byteArrayOf(1),
      imageWidth = 4_000,
      imageHeight = 10_000,
    )
    assertEquals(4_000, valid.imageWidth)
    assertEquals(10_000, valid.imageHeight)

    val missingHeight = runCatching {
      CloudChatAttachment("photo.png", "image/png", byteArrayOf(1), imageWidth = 100)
    }.exceptionOrNull()
    assertTrue(missingHeight is IllegalArgumentException)

    val excessiveDimensions = runCatching {
      CloudChatAttachment(
        "photo.png", "image/png", byteArrayOf(1),
        imageWidth = 10_000, imageHeight = 10_000,
      )
    }.exceptionOrNull()
    assertTrue(excessiveDimensions is IllegalArgumentException)

    val dimensionsOnNonImage = runCatching {
      CloudChatAttachment(
        "voice.wav", "audio/wav", byteArrayOf(1),
        imageWidth = 1, imageHeight = 1,
      )
    }.exceptionOrNull()
    assertTrue(dimensionsOnNonImage is IllegalArgumentException)
  }

  @Test
  fun imageUnderstandingRejectsAggregatePayloadOverLimitBeforeDispatch() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond(
        """{"candidates":[{"content":{"parts":[{"text":"Unexpected request"}]},"finishReason":"STOP"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val oversizedImages = (1..3).map { index ->
        CloudChatAttachment(
          displayName = "image-$index.png",
          mimeType = "image/png",
          bytes = ByteArray(9 * 1024 * 1024),
        )
      }
      listOf(CloudProvider.GEMINI_DEVELOPER, CloudProvider.OPENROUTER).forEach { provider ->
        val credentials = FakeCloudCredentialStore(mapOf(provider to "${provider.name}-test-key"))
        val source = if (provider == CloudProvider.GEMINI_DEVELOPER) {
          geminiSource(client, credentials)
        } else {
          openRouterSource(client, credentials)
        }
        val failure = runCatching {
          source.generate(
            attachmentRequest(
              provider,
              CloudOperation.IMAGE_UNDERSTANDING,
              oversizedImages.first(),
            ).copy(
              messages = listOf(CloudChatMessage(
                CloudMessageRole.USER,
                "Compare these images.",
                attachments = oversizedImages,
              )),
            ),
          )
        }.exceptionOrNull() as CloudProviderException
        assertEquals(CloudProviderErrorKind.INVALID_REQUEST, failure.normalizedError.kind)
        assertTrue(failure.message.orEmpty().contains("24 MiB per-request limit"))
      }
      assertEquals("Oversized image payloads must never reach either provider", 0, attempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun imageUnderstandingRejectsMoreThanTenImagesBeforeEitherProviderDispatches() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine { request ->
      attempts++
      val body = if (request.url.host == "generativelanguage.googleapis.com") {
        """{"candidates":[{"content":{"parts":[{"text":"Accepted."}]},"finishReason":"STOP"}]}"""
      } else {
        """{"choices":[{"message":{"content":"Accepted."},"finish_reason":"stop"}]}"""
      }
      respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      listOf(CloudProvider.GEMINI_DEVELOPER, CloudProvider.OPENROUTER).forEach { provider ->
        val credentials = FakeCloudCredentialStore(mapOf(provider to "${provider.name}-test-key"))
        val source = if (provider == CloudProvider.GEMINI_DEVELOPER) {
          geminiSource(client, credentials)
        } else {
          openRouterSource(client, credentials)
        }
        val base = attachmentRequest(
          provider,
          CloudOperation.IMAGE_UNDERSTANDING,
          CloudChatAttachment("image-1.png", "image/png", byteArrayOf(1)),
        )
        val images = (1..10).map { index ->
          CloudChatAttachment("image-$index.png", "image/png", byteArrayOf(index.toByte()))
        }
        val accepted = source.generate(base.copy(
          messages = listOf(CloudChatMessage(
            CloudMessageRole.USER,
            "Compare these images.",
            attachments = images,
          )),
        ))
        assertEquals("Accepted.", accepted.text)

        val excessiveImages = (1..11).map { index ->
          CloudChatAttachment("image-$index.png", "image/png", byteArrayOf(index.toByte()))
        }
        listOf(false, true).forEach { streaming ->
          val cloudRequest = base.copy(
            stream = streaming,
            messages = listOf(CloudChatMessage(
              CloudMessageRole.USER,
              "Compare these images.",
              attachments = excessiveImages,
            )),
          )
          val failure = runCatching {
            if (streaming) source.stream(cloudRequest).toList() else source.generate(cloudRequest)
          }.exceptionOrNull() as CloudProviderException
          assertEquals(CloudProviderErrorKind.INVALID_REQUEST, failure.normalizedError.kind)
          assertTrue(failure.message.orEmpty().contains("between 1 and 10 image inputs"))
        }
      }
      assertEquals("Only the two exact-limit requests may reach the providers", 2, attempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiRejectsAttachmentsOnNonUserMessagesBeforeDispatch() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      listOf(CloudMessageRole.SYSTEM, CloudMessageRole.ASSISTANT, CloudMessageRole.TOOL).forEach { role ->
        val base = attachmentRequest(
          CloudProvider.GEMINI_DEVELOPER,
          CloudOperation.IMAGE_UNDERSTANDING,
          CloudChatAttachment("photo.png", "image/png", byteArrayOf(1, 2)),
        )
        val failure = runCatching {
          source.generate(base.copy(messages = listOf(
            CloudChatMessage(role, "Describe this.", attachments = base.messages.single().attachments),
          )))
        }.exceptionOrNull() as CloudProviderException
        assertTrue(failure.message.orEmpty().contains("user messages"))
      }
      assertEquals(0, attempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiNormalizesMimeTypeCaseAndParametersBeforeSerialization() = runBlocking {
    val capturedBodies = mutableListOf<String>()
    val client = HttpClient(MockEngine { request ->
      capturedBodies += (request.body as TextContent).text
      if (request.headers[HttpHeaders.Accept] == "text/event-stream") {
        respond(
          "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Accepted.\"}]},\"finishReason\":\"STOP\"}]}\n\n",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
        )
      } else {
        respond(
          """{"candidates":[{"content":{"parts":[{"text":"Accepted."}]},"finishReason":"STOP"}]}""",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")),
        )
      }
    })
    try {
      val source = geminiSource(
        client, FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val attachments = listOf(
        CloudOperation.IMAGE_UNDERSTANDING to CloudChatAttachment(
          "photo.png", "IMAGE/PNG; charset=binary", byteArrayOf(1, 2),
        ),
        CloudOperation.AUDIO_TRANSCRIPTION to CloudChatAttachment(
          "voice.wav", "AUDIO/WAV; codecs=1", byteArrayOf(1, 2),
        ),
        CloudOperation.DOCUMENT_ANALYSIS to CloudChatAttachment(
          "notes.pdf", "APPLICATION/PDF; version=1.7", byteArrayOf(1, 2),
        ),
        CloudOperation.VIDEO_ANALYSIS to CloudChatAttachment(
          "clip.mov", "VIDEO/QUICKTIME; codecs=1", byteArrayOf(1, 2),
        ),
      )
      attachments.forEach { (operation, attachment) ->
        source.generate(attachmentRequest(CloudProvider.GEMINI_DEVELOPER, operation, attachment))
        source.stream(
          attachmentRequest(CloudProvider.GEMINI_DEVELOPER, operation, attachment).copy(stream = true),
        ).toList()
      }
      assertEquals(8, capturedBodies.size)
      val normalizedTypes = listOf("image/png", "audio/wav", "application/pdf", "video/quicktime")
      for (index in normalizedTypes.indices) {
        val expected = "\"mimeType\":\"${normalizedTypes[index]}\""
        assertTrue(capturedBodies[index * 2].contains(expected))
        assertTrue(capturedBodies[index * 2 + 1].contains(expected))
      }
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterRejectsAttachmentsOnNonUserMessagesBeforeDispatch() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      listOf(CloudMessageRole.SYSTEM, CloudMessageRole.ASSISTANT, CloudMessageRole.TOOL).forEach { role ->
        val base = attachmentRequest(
          CloudProvider.OPENROUTER,
          CloudOperation.IMAGE_UNDERSTANDING,
          CloudChatAttachment("photo.png", "image/png", byteArrayOf(1, 2)),
        )
        val failure = runCatching {
          source.generate(base.copy(messages = listOf(
            CloudChatMessage(role, "Describe this.", attachments = base.messages.single().attachments),
          )))
        }.exceptionOrNull() as CloudProviderException
        assertTrue(failure.message.orEmpty().contains("user messages"))
      }
      assertEquals(0, attempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterNormalizesMimeTypeCaseAndParametersBeforeSerialization() = runBlocking {
    val capturedBodies = mutableListOf<String>()
    val client = HttpClient(MockEngine { request ->
      val body = (request.body as TextContent).text
      capturedBodies += body
      if (body.contains("\"stream\":true")) {
        respond(
          "data: {\"choices\":[{\"delta\":{\"content\":\"Accepted.\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
        )
      } else {
        respond(
          """{"choices":[{"message":{"content":"Accepted."},"finish_reason":"stop"}]}""",
          HttpStatusCode.OK,
          headersOf(HttpHeaders.ContentType to listOf("application/json")),
        )
      }
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val attachments = listOf(
        CloudOperation.IMAGE_UNDERSTANDING to CloudChatAttachment(
          "photo.png", "IMAGE/PNG; charset=binary", byteArrayOf(1, 2),
        ),
        CloudOperation.AUDIO_TRANSCRIPTION to CloudChatAttachment(
          "voice.wav", "AUDIO/WAV; codecs=1", byteArrayOf(1, 2),
        ),
        CloudOperation.DOCUMENT_ANALYSIS to CloudChatAttachment(
          "notes.pdf", "APPLICATION/PDF; version=1.7", byteArrayOf(1, 2),
        ),
      )
      attachments.forEach { (operation, attachment) ->
        source.generate(attachmentRequest(CloudProvider.OPENROUTER, operation, attachment))
        source.stream(
          attachmentRequest(CloudProvider.OPENROUTER, operation, attachment).copy(stream = true),
        ).toList()
      }
      assertEquals(6, capturedBodies.size)
      val normalizedDataUrlTypes = listOf("image/png", "application/pdf")
      val dataUrlBodyIndexes = listOf(0, 4)
      normalizedDataUrlTypes.forEachIndexed { index, mimeType ->
        val dataUrl = "data:$mimeType;base64,AQI="
        val bodyIndex = dataUrlBodyIndexes[index]
        assertTrue(capturedBodies[bodyIndex].contains(dataUrl))
        assertTrue(capturedBodies[bodyIndex + 1].contains(dataUrl))
      }
      // OpenRouter input_audio uses a base64 data field and an explicit format, not a data URL.
      assertTrue(capturedBodies[2].contains("\"data\":\"AQI=\""))
      assertTrue(capturedBodies[3].contains("\"data\":\"AQI=\""))
      assertTrue(capturedBodies[2].contains("\"format\":\"wav\""))
      assertTrue(capturedBodies[3].contains("\"format\":\"wav\""))
    } finally {
      client.close()
    }
  }

  @Test
  fun fluxAndHappyHorseSpecializedCatalogModelsCannotFallBackToChat() = runBlocking {
    val attemptedPaths = mutableListOf<String>()
    val client = HttpClient(MockEngine { request ->
      attemptedPaths += request.url.encodedPath
      respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val cases = listOf(
        "black-forest-labs/flux-3-image" to (CloudOperation.IMAGE_GENERATION to ModelModality.IMAGE),
        "alibaba/happyhorse-1.0" to (CloudOperation.VIDEO_GENERATION to ModelModality.VIDEO),
      )
      cases.forEach { (id, pair) ->
        val (operation, output) = pair
        val base = request(CloudProvider.OPENROUTER, id)
        val specialized = CloudOperationProjection.project(base.model.copy(
          modelType = if (output == ModelModality.IMAGE) CloudModelType.IMAGE else CloudModelType.VIDEO,
          capabilities = CloudModelCapabilities(
            inputModalities = setOf(ModelModality.TEXT, output),
            outputModalities = setOf(output),
          ),
          supportedGenerationMethods = setOf("generateContent"),
          generationMethodsReported = true,
        ))
        val failure = runCatching {
          source.generate(base.copy(model = specialized, operation = operation, stream = false))
        }.exceptionOrNull() as CloudProviderException
        assertEquals(CloudProviderErrorKind.INVALID_REQUEST, failure.normalizedError.kind)
        assertTrue(failure.message.orEmpty().contains("does not establish support for ${operation.label()}"))
      }
      assertTrue("No chat endpoint may receive a specialized generation fallback", attemptedPaths.isEmpty())
    } finally {
      client.close()
    }
  }

  @Test
  fun unsupportedOpenRouterVideoGenerationFailsBeforeHttpDispatch() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val base = request(CloudProvider.OPENROUTER)
      val audioModel = CloudOperationProjection.project(base.model.copy(
        operationEvidenceModelIdentity = null,
        capabilities = CloudModelCapabilities(
          inputModalities = setOf(ModelModality.TEXT, ModelModality.VIDEO),
          outputModalities = setOf(ModelModality.VIDEO),
        ),
      ))
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to "openrouter-test-key")),
      )
      val failure = runCatching {
        source.generate(base.copy(model = audioModel, operation = CloudOperation.VIDEO_GENERATION, stream = false))
      }.exceptionOrNull() as CloudProviderException

      assertEquals(0, attempts)
      assertEquals(CloudProviderErrorKind.INVALID_REQUEST, failure.normalizedError.kind)
      assertTrue(failure.message.orEmpty().contains("does not establish support for video generation"))

      val gemini = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      val imageModel = CloudOperationProjection.project(base.model.copy(
        operationEvidenceModelIdentity = null,
        provider = CloudProvider.GEMINI_DEVELOPER,
        id = "imagen-4.0-generate-001",
        capabilities = CloudModelCapabilities(
          inputModalities = setOf(ModelModality.TEXT), outputModalities = setOf(ModelModality.IMAGE),
        ),
        supportedGenerationMethods = setOf("predict"),
        generationMethodsReported = true,
      ))
      val geminiFailure = runCatching {
        gemini.generate(base.copy(
          model = imageModel, operation = CloudOperation.IMAGE_GENERATION, stream = false,
        ))
      }.exceptionOrNull() as CloudProviderException
      assertTrue(geminiFailure.message.orEmpty(), geminiFailure.message.orEmpty().contains("does not establish support for image generation"))
      assertEquals("Specialized generation rejection must happen before any provider HTTP request", 0, attempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun unknownAndDeniedRuntimeAccountEligibilityBlockStreamingAndNonStreamingBeforeDispatch() = runBlocking {
    var inferenceRequests = 0
    val client = HttpClient(MockEngine {
      inferenceRequests++
      respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      listOf(CloudProvider.GEMINI_DEVELOPER, CloudProvider.OPENROUTER).forEach { provider ->
        listOf(CapabilitySupport.UNKNOWN, CapabilitySupport.UNSUPPORTED).forEach { accountStatus ->
          listOf(true, false).forEach { streaming ->
            var checkedModel: String? = null
            val checker = CloudRuntimeAccountEligibilityChecker { checkedProvider, modelId, key ->
              assertEquals(provider, checkedProvider)
              assertEquals("${provider.name}-test-key", key)
              checkedModel = modelId
              accountStatus
            }
            val store = FakeCloudCredentialStore(mapOf(provider to "${provider.name}-test-key"))
            val source = if (provider == CloudProvider.GEMINI_DEVELOPER) {
              GeminiDeveloperInferenceSource(client, store, checker)
            } else {
              OpenRouterInferenceSource(client, store, checker)
            }
            val failure = runCatching {
              val cloudRequest = request(provider).copy(stream = streaming)
              if (streaming) source.stream(cloudRequest).toList() else source.generate(cloudRequest)
            }.exceptionOrNull() as CloudProviderException
            assertTrue(failure.message.orEmpty().contains("current provider account" ) ||
              failure.message.orEmpty().contains("has not been established"))
            assertEquals(if (provider == CloudProvider.GEMINI_DEVELOPER) "gemini-test" else "openrouter-test", checkedModel)
          }
        }
      }
      assertEquals("Account denial must not dispatch inference", 0, inferenceRequests)
    } finally {
      client.close()
    }
  }

  @Test
  fun validGeminiImageGenerationMethodsAreRejectedUntilGalleryHasAnImageRenderer() = runBlocking {
    var attempts = 0
    val client = HttpClient(MockEngine {
      attempts++
      respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )
      listOf("imagen-4.0-generate-001" to "predict", "gemini-2.5-flash-image" to "generateContent")
        .forEach { (id, method) ->
          val base = request(CloudProvider.GEMINI_DEVELOPER, id)
          val imageModel = CloudOperationProjection.project(base.model.copy(
            operationEvidenceModelIdentity = null,
            capabilities = CloudModelCapabilities(
              inputModalities = setOf(ModelModality.TEXT), outputModalities = setOf(ModelModality.IMAGE),
            ),
            supportedGenerationMethods = setOf(method),
            generationMethodsReported = true,
          ))
          val failure = runCatching {
            source.generate(base.copy(
              model = imageModel, operation = CloudOperation.IMAGE_GENERATION, stream = false,
            ))
          }.exceptionOrNull() as CloudProviderException
          assertEquals(CloudProviderErrorKind.INVALID_REQUEST, failure.normalizedError.kind)
        }
      assertEquals(0, attempts)
    } finally {
      client.close()
    }
  }

  private fun openRouterImageModel(
    base: CloudModel,
    inputModalities: Set<ModelModality>,
    supportedParameters: Set<String>,
    inputImageRole: String? = null,
    imageInputConstraintsJson: String = "{}",
  ): CloudModel {
    val modelId = base.id
    val now = System.currentTimeMillis()
    val inputJson = inputModalities.joinToString(",") { "\"${it.name.lowercase()}\"" }
    val parametersJson = supportedParameters.joinToString(",") { "\"$it\"" }
    val endpoint = buildString {
      append("""{"provider_tag":"verified-provider","input_modalities":[$inputJson],"output_modalities":["image"],"supported_parameters":[$parametersJson],"min_reference_images":1,"max_reference_images":4,"image_input_constraints":$imageInputConstraintsJson""")
      if (inputImageRole != null) append(""","input_image_role":"$inputImageRole"""")
      append("}")
    }
    val imageApi = """{"model_id":"$modelId","endpoint_path":"/api/v1/images/models/$modelId/endpoints","is_stale":false,"input_modalities":[$inputJson],"output_modalities":["image"],"supported_parameters":[$parametersJson],"provider_endpoints":[$endpoint]}"""
    val originalMetadata = requireNotNull(base.registryMetadata)
    val metadata = originalMetadata.copy(
      exactModelId = modelId,
      providerApiCapabilitiesJson = """{"image_api":$imageApi}""",
      fieldEvidence = originalMetadata.fieldEvidence + mapOf(
        "canonical_model_id" to CloudRegistryFieldEvidence("VERIFIED", "HIGH", listOf("https://openrouter.ai/api/v1/images/models"), "Exact image catalog model identity.", now),
        "image_api_input_modalities" to CloudRegistryFieldEvidence("VERIFIED", "HIGH", listOf("https://openrouter.ai/api/v1/images/models"), "Dedicated Images API input modalities.", now),
        "image_api_output_modalities" to CloudRegistryFieldEvidence("VERIFIED", "HIGH", listOf("https://openrouter.ai/api/v1/images/models"), "Dedicated Images API output modalities.", now),
        "image_api_provider_endpoints" to CloudRegistryFieldEvidence("VERIFIED", "HIGH", listOf("https://openrouter.ai/api/v1/images/models/$modelId/endpoints"), "Exact provider endpoint and operation evidence.", now),
        "image_api_supported_parameters" to CloudRegistryFieldEvidence("VERIFIED", "HIGH", listOf("https://openrouter.ai/api/v1/images/models"), "Dedicated Images API supported parameters.", now),
      ),
    )
    return CloudOperationProjection.project(base.copy(
      operationEvidenceModelIdentity = null,
      capabilities = base.capabilities.copy(inputModalities = inputModalities, outputModalities = setOf(ModelModality.IMAGE)),
      modelType = CloudModelType.IMAGE,
      chatCompatibility = CloudChatCompatibility.SPECIALIZED,
      registryMetadata = metadata,
    ))
  }
  private fun geminiSource(client: HttpClient, credentials: CloudCredentialStore) =
    GeminiDeveloperInferenceSource(client, credentials, AllowListedTestAccountEligibility())

  private fun openRouterSource(client: HttpClient, credentials: CloudCredentialStore) =
    OpenRouterInferenceSource(client, credentials, AllowListedTestAccountEligibility())

  private class AllowListedTestAccountEligibility : CloudRuntimeAccountEligibilityChecker {
    override suspend fun check(provider: CloudProvider, exactModelId: String, apiKey: String) =
      CapabilitySupport.SUPPORTED
  }

  private fun request(provider: CloudProvider, modelId: String? = null): CloudInferenceRequest {
    val effectiveModelId = modelId ?: if (provider == CloudProvider.GEMINI_DEVELOPER) "gemini-test" else "openrouter-test"
    val now = System.currentTimeMillis()
    val model = CloudModel(
      provider = provider,
      id = effectiveModelId,
      displayName = "Deterministic test model",
      pricing = CloudModelPricing(PricingClass.FREE, observedAtEpochMillis = now),
      pricingObservedAtEpochMillis = now,
      availability = CloudModelAvailability.AVAILABLE,
      availabilityObservedAtEpochMillis = now,
      capabilities = CloudModelCapabilities(
        inputModalities = if (provider == CloudProvider.GEMINI_DEVELOPER) {
          setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO, ModelModality.FILE)
        } else {
          setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.FILE)
        },
        outputModalities = setOf(ModelModality.TEXT),
      ),
      chatCompatibility = CloudChatCompatibility.CHAT_COMPATIBLE,
      supportedGenerationMethods = setOf("generateContent"),
      generationMethodsReported = true,
      capabilitySourceUrl = if (provider == CloudProvider.GEMINI_DEVELOPER) {
        "https://ai.google.dev/gemini-api/docs/models"
      } else {
        "https://openrouter.ai/api/v1/models"
      },
      registryMetadata = testAccountAccessMetadata(provider, effectiveModelId),
    )
    return CloudInferenceRequest(
    model = CloudOperationProjection.project(model),
    messages = listOf(CloudChatMessage(CloudMessageRole.USER, "Say hello")),
    consentGranted = true,
    stream = true,
    )
  }

  private fun attachmentRequest(
    provider: CloudProvider,
    operation: CloudOperation,
    attachment: CloudChatAttachment,
  ): CloudInferenceRequest {
    val base = request(provider).copy(stream = false)
    val modality = requireNotNull(attachmentModalityForMimeType(attachment.mimeType))
    val model = base.model.copy(capabilities = base.model.capabilities.copy(
      inputModalities = setOf(ModelModality.TEXT, modality),
      outputModalities = setOf(ModelModality.TEXT),
    ))
    return base.copy(
      model = model,
      operation = operation,
      messages = listOf(CloudChatMessage(CloudMessageRole.USER, "Describe this.", attachments = listOf(attachment))),
    )
  }

  private fun testAccountAccessMetadata(provider: CloudProvider, modelId: String) = CloudRegistryPickerMetadata(
    stableRecordId = "transport-test-model",
    exactModelId = modelId,
    confidence = "HIGH",
    reviewStatus = "ACCEPTED",
    catalogListingState = "LISTED",
    providerApiCapabilitiesJson = if (provider == CloudProvider.OPENROUTER) {
      """{"api_methods":["/api/v1/chat/completions"],"supported_parameters":["max_tokens","temperature"]}"""
    } else "{}",

    galleryAdapterSupport = "TEST_ONLY",
    accountAccess = "SUPPORTED",
    observedAtEpochMillis = System.currentTimeMillis(),
    fieldEvidence = mapOf(
      "canonical_model_id" to CloudRegistryFieldEvidence(
        status = if (provider == CloudProvider.OPENROUTER) "EXACT_SNAPSHOT_ID" else "EXACT_MODEL_DOCUMENTATION",
        confidence = "HIGH",
        sources = listOf(if (provider == CloudProvider.OPENROUTER) "https://openrouter.ai/api/v1/models" else "https://ai.google.dev/gemini-api/docs/models"),
        note = "Synthetic exact-model identity for offline transport tests.",
      ),
      "input_modalities" to CloudRegistryFieldEvidence(
        status = "VERIFIED", confidence = "HIGH",
        sources = listOf("https://example.invalid/test-input-modalities"),
        note = "Synthetic exact-model capability proof for an offline transport test.",
      ),
      "output_modalities" to CloudRegistryFieldEvidence(
        status = "VERIFIED", confidence = "HIGH",
        sources = listOf("https://example.invalid/test-output-modalities"),
        note = "Synthetic exact-model capability proof for an offline transport test.",
      ),
      "supported_parameters_and_endpoints" to CloudRegistryFieldEvidence(
        status = if (provider == CloudProvider.OPENROUTER) "OPENROUTER_CURRENT_CATALOG" else "VERIFIED",
        confidence = "HIGH",
        sources = listOf("https://openrouter.ai/api/v1/models"),
        note = "Synthetic exact-model interactive endpoint evidence for offline transport tests.",
      ),
      "account_access" to CloudRegistryFieldEvidence(
        status = "VERIFIED",
        confidence = "HIGH",
        sources = listOf("https://example.invalid/test-account-access"),
        note = "Synthetic access claim for an offline transport test; discovery must not infer current entitlement.",
      ),
    ),
    unresolvedFields = emptySet(),
  )

  private class FakeCloudCredentialStore(
    private val keys: Map<CloudProvider, String>,
  ) : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? = keys[provider]
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }
}
