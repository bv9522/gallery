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
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudInferenceTransportTest {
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
      data: {"candidates":[{"content":{"parts":[{"text":"Hello from Gemini."}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":11,"candidatesTokenCount":4,"totalTokenCount":15,"cachedContentTokenCount":3,"thoughtsTokenCount":5,"toolUsePromptTokenCount":2}}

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
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiTextOperationsCompleteJsonRoundTrip() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"candidates":[{"content":{"parts":[{"text":"Gemini reply."}]},"finishReason":"STOP"}]}""",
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
      }
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterTextOperationsCompleteJsonRoundTrip() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"choices":[{"message":{"content":"OpenRouter reply."},"finish_reason":"stop"}]}""",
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
        CloudOperation.IMAGE_UNDERSTANDING to CloudChatAttachment("photo.png", "image/png", byteArrayOf(1, 2)),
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
  fun openRouterAttachmentOperationsCompleteStreamingRoundTrip() = runBlocking {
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
        CloudOperation.VIDEO_ANALYSIS to CloudChatAttachment("clip.mp4", "video/mp4", byteArrayOf(1, 2)),
        CloudOperation.DOCUMENT_ANALYSIS to CloudChatAttachment("notes.pdf", "application/pdf", byteArrayOf(1, 2)),
      ).forEach { (operation, attachment) ->
        val events = source.stream(attachmentRequest(CloudProvider.OPENROUTER, operation, attachment).copy(stream = true)).toList()
        assertEquals("OpenRouter media reply.", events.filterIsInstance<CloudStreamEvent.Completed>().single().result.text)
      }
      assertEquals(4, capturedBodies.size)
      assertTrue(capturedBodies.any { it.contains("image_url") })
      assertTrue(capturedBodies.any { it.contains("input_audio") })
      assertTrue(capturedBodies.any { it.contains("video_url") })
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
      assertTrue(failure is IllegalArgumentException)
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
      assertTrue(capturedBody.contains("\"data\":\"AQI=\""))
    } finally {
      client.close()
    }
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
  fun geminiVideoAnalysisSerializesAuthenticatedVideoAndReturnsText() = runBlocking {
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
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
      val result = source.generate(attachmentRequest(
        CloudProvider.GEMINI_DEVELOPER, CloudOperation.VIDEO_ANALYSIS,
        CloudChatAttachment("clip.mp4", "video/mp4", byteArrayOf(1, 2)),
      ))
      assertEquals("A person walks into frame.", result.text)
      assertTrue(capturedBody.contains("\"mimeType\":\"video/mp4\""))
      assertTrue(capturedBody.contains("\"data\":\"AQI=\""))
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
  fun openRouterVideoAnalysisSerializesVideoAndParsesText() = runBlocking {
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      respond(
        """{"choices":[{"message":{"content":"A person walks into frame."},"finish_reason":"stop"}]}""",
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
        CloudProvider.OPENROUTER, CloudOperation.VIDEO_ANALYSIS,
        CloudChatAttachment("clip.mp4", "video/mp4", byteArrayOf(1, 2)),
      ))
      assertEquals("A person walks into frame.", result.text)
      assertTrue(capturedBody.contains("\"type\":\"video_url\""))
      assertTrue(capturedBody.contains("data:video/mp4;base64,AQI="))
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
      assertTrue(capturedBody.contains("\"id\":\"file-parser\""))
      assertTrue(capturedBody.contains("\"engine\":\"cloudflare-ai\""))
      assertTrue(capturedBody.contains("\"id\":\"web\",\"enabled\":false"))
      assertTrue(capturedBody.contains("\"id\":\"response-healing\",\"enabled\":false"))
      assertTrue(capturedBody.contains("\"id\":\"alignment\",\"enabled\":false"))
      assertTrue(capturedBody.contains("\"id\":\"armor\",\"enabled\":false"))
      assertTrue(capturedBody.contains("\"id\":\"pareto-router\",\"enabled\":false"))
      assertTrue(capturedBody.contains("\"id\":\"context-compression\",\"enabled\":false"))
      assertTrue(!capturedBody.contains("openrouter:web_search"))
      assertTrue(!capturedBody.contains("\"models\":"))
      assertTrue(!capturedBody.contains("mistral-ocr"))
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
      assertTrue(capturedBody.contains("\"allow_fallbacks\":false"))
      assertTrue(capturedBody.contains("\"max_price\":{\"prompt\":0.0,\"completion\":0.0,\"request\":0.0,\"image\":0.0}"))
      assertTrue(capturedBody.contains("\"id\":\"provider-call-42\""))
      assertTrue(capturedBody.contains("\"tool_call_id\":\"provider-call-42\""))
      assertTrue(!capturedBody.contains("gallery-internal-call"))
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
      assertTrue(capturedBody.contains("\"allow_fallbacks\":false"))
      assertTrue(capturedBody.contains("\"max_price\":{\"prompt\":0.0,\"completion\":0.0,\"request\":0.0,\"image\":0.0}"))
      assertTrue(capturedBody.contains("\"id\":\"web\",\"enabled\":false"))
      assertTrue(capturedBody.contains("\"id\":\"response-healing\",\"enabled\":false"))
      assertTrue(capturedBody.contains("\"id\":\"alignment\",\"enabled\":false"))
      assertTrue(capturedBody.contains("\"id\":\"armor\",\"enabled\":false"))
      assertTrue(capturedBody.contains("\"id\":\"pareto-router\",\"enabled\":false"))
      assertTrue(capturedBody.contains("\"id\":\"context-compression\",\"enabled\":false"))
      assertTrue(capturedBody.contains("\"id\":\"file-parser\",\"enabled\":false"))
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


  @Test
  fun openRouterFreeRouterUsesCanonicalChatRouteAndZeroCostSafeguards() = runBlocking {
    var inferenceAttempts = 0
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      inferenceAttempts++
      assertEquals("/api/v1/chat/completions", request.url.encodedPath)
      capturedBody = (request.body as TextContent).text
      respond(
        """{"choices":[{"message":{"content":"Free router response."},"finish_reason":"stop"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    val apiKey = "openrouter-test-key"
    try {
      val base = request(CloudProvider.OPENROUTER).copy(stream = false)
      val entitlement = CloudAccountEntitlementSnapshot(
        provider = CloudProvider.OPENROUTER,
        verificationStatus = CloudAccountVerificationStatus.VERIFIED,
        freeModelRequestsRemainingToday = 7,
        freeModelDailyRequestLimit = 50,
        freeModelQuotaObservedAtEpochMillis = System.currentTimeMillis(),
        evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
        checkedAtEpochMillis = System.currentTimeMillis(),
        explanation = "fresh quota",
      )
      val router = base.model.copy(
        id = "openrouter/free",
        displayName = "OpenRouter Free Models Router",
        registryMetadata = null,
        operationEvidenceModelIdentity = null,
        operationSupport = emptyMap(),
        modelType = CloudModelType.TEXT,
        capabilities = CloudModelCapabilities(
          inputModalities = setOf(ModelModality.TEXT),
          outputModalities = setOf(ModelModality.TEXT),
          streaming = CapabilitySupport.SUPPORTED,
        ),
        pricing = CloudModelPricing(
          classification = PricingClass.UNKNOWN,
          freeTierEvidence = CloudFreeTierEvidence(
            availability = CloudFreeTierAvailability.AVAILABLE,
            observedAtEpochMillis = System.currentTimeMillis(),
          ),
        ),
        selectedAccountEntitlement = entitlement,
        paidUsageEnabled = false,
        selectedEffectiveTier = CloudEffectiveTier.FREE,
        selectedCredentialFingerprint = cloudCredentialFingerprint(apiKey),
      )
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to apiKey)),
      )
      val result = source.generate(base.copy(model = router))
      assertEquals("Free router response.", result.text)
      assertTrue(capturedBody.contains("\\"model\\":\\"openrouter/free\\""))
      assertTrue(capturedBody.contains("\\"allow_fallbacks\\":false"))
      assertTrue(capturedBody.contains("\\"max_price\\""))
      assertTrue(capturedBody.contains("\\"prompt\\":0.0"))
      assertTrue(capturedBody.contains("\\"completion\\":0.0"))
      assertTrue(capturedBody.contains("\\"request\\":0.0"))
      assertTrue(capturedBody.contains("\\"image\\":0.0"))
      assertTrue(capturedBody.contains("\\"id\\":\\"web\\",\\"enabled\\":false"))
      assertTrue(capturedBody.contains("\\"id\\":\\"alignment\\",\\"enabled\\":false"))
      assertEquals(1, inferenceAttempts)
    } finally {
      client.close()
    }
  }


  @Test
  fun openRouterFreeRouterStreamingUsesCanonicalRouteAndZeroCostSafeguards() = runBlocking {
    var inferenceAttempts = 0
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      inferenceAttempts++
      assertEquals("/api/v1/chat/completions", request.url.encodedPath)
      capturedBody = (request.body as TextContent).text
      respond(
        "data: {\"choices\":[{\"delta\":{\"content\":\"Free stream response.\"},\"finish_reason\":\"stop\"}]}\\n\\ndata: [DONE]\\n",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("text/event-stream")),
      )
    })
    val apiKey = "openrouter-test-key"
    try {
      val base = request(CloudProvider.OPENROUTER)
      val now = System.currentTimeMillis()
      val router = base.model.copy(
        id = "openrouter/free",
        displayName = "OpenRouter Free Models Router",
        registryMetadata = null,
        operationEvidenceModelIdentity = null,
        operationSupport = emptyMap(),
        modelType = CloudModelType.TEXT,
        capabilities = CloudModelCapabilities(
          inputModalities = setOf(ModelModality.TEXT),
          outputModalities = setOf(ModelModality.TEXT),
          streaming = CapabilitySupport.SUPPORTED,
        ),
        pricing = CloudModelPricing(
          classification = PricingClass.UNKNOWN,
          freeTierEvidence = CloudFreeTierEvidence(
            availability = CloudFreeTierAvailability.AVAILABLE,
            observedAtEpochMillis = now,
          ),
        ),
        selectedAccountEntitlement = CloudAccountEntitlementSnapshot(
          provider = CloudProvider.OPENROUTER,
          verificationStatus = CloudAccountVerificationStatus.VERIFIED,
          freeModelRequestsRemainingToday = 7,
          freeModelDailyRequestLimit = 50,
          freeModelQuotaObservedAtEpochMillis = now,
          evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
          checkedAtEpochMillis = now,
          explanation = "fresh quota",
        ),
        paidUsageEnabled = false,
        selectedEffectiveTier = CloudEffectiveTier.FREE,
        selectedCredentialFingerprint = cloudCredentialFingerprint(apiKey),
      )
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to apiKey)),
      )
      val events = source.stream(base.copy(model = router)).toList()
      val completed = events.filterIsInstance<CloudStreamEvent.Completed>().single().result
      assertEquals("Free stream response.", completed.text)
      assertTrue(capturedBody.contains("\\\"model\\\":\\\"openrouter/free\\\""))
      assertTrue(capturedBody.contains("\\\"allow_fallbacks\\\":false"))
      assertTrue(capturedBody.contains("\\\"max_price\\\""))
      assertTrue(capturedBody.contains("\\\"prompt\\\":0.0"))
      assertTrue(capturedBody.contains("\\\"completion\\\":0.0"))
      assertTrue(capturedBody.contains("\\\"request\\\":0.0"))
      assertTrue(capturedBody.contains("\\\"image\\\":0.0"))
      assertTrue(capturedBody.contains("\\\"id\\\":\\\"web\\\",\\\"enabled\\\":false"))
      assertTrue(capturedBody.contains("\\\"id\\\":\\\"alignment\\\",\\\"enabled\\\":false"))
      assertEquals(1, inferenceAttempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun exhaustedOpenRouterFreeRouterQuotaBlocksBeforeInferenceRequest() = runBlocking {
    var inferenceAttempts = 0
    val client = HttpClient(MockEngine {
      inferenceAttempts++
      respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    val apiKey = "openrouter-test-key"
    try {
      val base = request(CloudProvider.OPENROUTER).copy(stream = false)
      val now = System.currentTimeMillis()
      val router = base.model.copy(
        id = "openrouter/free",
        registryMetadata = null,
        operationEvidenceModelIdentity = null,
        operationSupport = emptyMap(),
        selectedAccountEntitlement = CloudAccountEntitlementSnapshot(
          provider = CloudProvider.OPENROUTER,
          verificationStatus = CloudAccountVerificationStatus.VERIFIED,
          freeModelRequestsRemainingToday = 0,
          freeModelDailyRequestLimit = 50,
          freeModelQuotaObservedAtEpochMillis = now,
          evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
          checkedAtEpochMillis = now,
          explanation = "quota exhausted",
        ),
        paidUsageEnabled = false,
        selectedEffectiveTier = CloudEffectiveTier.FREE,
        selectedCredentialFingerprint = cloudCredentialFingerprint(apiKey),
      )
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.OPENROUTER to apiKey)),
      )
      val failure = runCatching { source.generate(base.copy(model = router)) }.exceptionOrNull()
      assertTrue(failure is CloudProviderException)
      assertEquals(0, inferenceAttempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterFreeRouterRuntimeEligibilityDoesNotQueryStaticModelCatalog() = runBlocking {
    var requests = 0
    val client = HttpClient(MockEngine {
      requests++
      respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType to listOf("application/json")))
    })
    try {
      val result = ProviderCloudRuntimeAccountEligibilityChecker(client)
        .check(CloudProvider.OPENROUTER, "openrouter/free", "test-key")
      assertEquals(CapabilitySupport.SUPPORTED, result)
      assertEquals(0, requests)
    } finally {
      client.close()
    }
  }

  private fun geminiSource(client: HttpClient, credentials: CloudCredentialStore) =
    GeminiDeveloperInferenceSource(client, credentials, AllowListedTestAccountEligibility())

  @Test
  fun paidRequestIsBlockedWhenPersistedConsentWasRevokedAfterSelection() = runBlocking {
    var inferenceAttempts = 0
    val client = HttpClient(MockEngine {
      inferenceAttempts++
      respond(
        """{"choices":[{"message":{"content":"Should not be sent."},"finish_reason":"stop"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    val apiKey = "openrouter-test-key"
    try {
      val selectedModel = request(CloudProvider.OPENROUTER).model.copy(
        pricing = CloudModelPricing(
          classification = PricingClass.PAID,
          observedAtEpochMillis = System.currentTimeMillis(),
          freeTierEvidence = CloudFreeTierEvidence(
            availability = CloudFreeTierAvailability.NOT_AVAILABLE,
            observedAtEpochMillis = System.currentTimeMillis(),
          ),
        ),
        selectedAccountEntitlement = CloudAccountEntitlementSnapshot(
          provider = CloudProvider.OPENROUTER,
          verificationStatus = CloudAccountVerificationStatus.VERIFIED,
          paidTierAccess = CloudPaidTierAccess.ENABLED,
          paidUsageReadiness = CloudPaidUsageReadiness.READY,
          keySpendRemainingUsd = 5.0,
          effectiveBudgetRemainingUsd = 5.0,
          evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
          checkedAtEpochMillis = System.currentTimeMillis(),
          explanation = "verified test key",
        ),
        paidUsageEnabled = true,
        selectedEffectiveTier = CloudEffectiveTier.PAID,
        selectedCredentialFingerprint = cloudCredentialFingerprint(apiKey),
      )
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(
          mapOf(CloudProvider.OPENROUTER to apiKey),
          paidUsageEnabled = false,
        ),
      )
      val failure = runCatching {
        source.generate(
          CloudInferenceRequest(
            model = selectedModel,
            messages = listOf(CloudChatMessage(CloudMessageRole.USER, "Hello")),
            paidOrUnknownAcknowledged = true,
          )
        )
      }.exceptionOrNull()
      assertTrue(failure is CloudProviderException)
      assertEquals(0, inferenceAttempts)
    } finally {
      client.close()
    }
  }

  @Test
  fun paidRequestDispatchesOnlyWhenPersistedConsentStillMatchesSelection() = runBlocking {
    var inferenceAttempts = 0
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      inferenceAttempts++
      capturedBody = (request.body as TextContent).text
      respond(
        """{"choices":[{"message":{"content":"Paid route authorized."},"finish_reason":"stop"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    val apiKey = "openrouter-test-key"
    try {
      val selectedModel = request(CloudProvider.OPENROUTER).model.copy(
        pricing = CloudModelPricing(
          classification = PricingClass.PAID,
          observedAtEpochMillis = System.currentTimeMillis(),
          freeTierEvidence = CloudFreeTierEvidence(
            availability = CloudFreeTierAvailability.NOT_AVAILABLE,
            observedAtEpochMillis = System.currentTimeMillis(),
          ),
        ),
        selectedAccountEntitlement = CloudAccountEntitlementSnapshot(
          provider = CloudProvider.OPENROUTER,
          verificationStatus = CloudAccountVerificationStatus.VERIFIED,
          paidTierAccess = CloudPaidTierAccess.ENABLED,
          paidUsageReadiness = CloudPaidUsageReadiness.READY,
          keySpendRemainingUsd = 5.0,
          effectiveBudgetRemainingUsd = 5.0,
          evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
          checkedAtEpochMillis = System.currentTimeMillis(),
          explanation = "verified test key",
        ),
        paidUsageEnabled = true,
        selectedEffectiveTier = CloudEffectiveTier.PAID,
        selectedCredentialFingerprint = cloudCredentialFingerprint(apiKey),
      )
      val source = openRouterSource(
        client,
        FakeCloudCredentialStore(
          mapOf(CloudProvider.OPENROUTER to apiKey),
          paidUsageEnabled = true,
        ),
      )
      val result = source.generate(
        CloudInferenceRequest(
          model = selectedModel,
          messages = listOf(CloudChatMessage(CloudMessageRole.USER, "Hello")),
          paidOrUnknownAcknowledged = true,
        )
      )
      assertEquals("Paid route authorized.", result.text)
      assertTrue(capturedBody.contains("\"allow_fallbacks\":false"))
      assertTrue(capturedBody.contains("\"id\":\"web\",\"enabled\":false"))
      assertTrue(capturedBody.contains("\"id\":\"file-parser\",\"enabled\":false"))
      assertTrue(!capturedBody.contains("\"max_price\""))
      assertEquals(1, inferenceAttempts)
    } finally {
      client.close()
    }
  }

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
      pricing = CloudModelPricing(
        PricingClass.FREE,
        requiresFundedAccount = false,
        observedAtEpochMillis = now,
      ),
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
    private val paidUsageEnabled: Boolean = false,
  ) : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? = keys[provider]
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
    override fun isPaidUsageEnabled(provider: CloudProvider): Boolean = paidUsageEnabled
  }
}
