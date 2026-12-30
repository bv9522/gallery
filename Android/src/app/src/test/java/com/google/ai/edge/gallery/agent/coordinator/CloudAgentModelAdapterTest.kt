/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.agent.coordinator

import com.google.ai.edge.gallery.data.cloud.CapabilitySupport
import com.google.ai.edge.gallery.data.cloud.CloudFinishReason
import com.google.ai.edge.gallery.data.cloud.CloudChatAttachment
import com.google.ai.edge.gallery.data.cloud.CloudChatMessage
import com.google.ai.edge.gallery.data.cloud.CloudMessageRole
import com.google.ai.edge.gallery.data.cloud.CloudInferenceRequest
import com.google.ai.edge.gallery.data.cloud.CloudInferenceSource
import com.google.ai.edge.gallery.data.cloud.CloudStreamEvent
import com.google.ai.edge.gallery.data.cloud.CloudInferenceResult
import com.google.ai.edge.gallery.data.cloud.CloudGeneratedImage
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelCapabilities
import com.google.ai.edge.gallery.data.cloud.CloudModelPricing
import com.google.ai.edge.gallery.data.cloud.CloudOperation
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.CloudProviderException
import com.google.ai.edge.gallery.data.cloud.CloudRegistryFieldEvidence
import com.google.ai.edge.gallery.data.cloud.CloudRegistryPickerMetadata
import com.google.ai.edge.gallery.data.cloud.CloudToolCall
import com.google.ai.edge.gallery.data.cloud.PricingClass
import com.google.ai.edge.gallery.data.cloud.supportsGalleryFunctionCallingAdapter
import com.google.ai.edge.gallery.data.cloud.supportsGalleryOperation
import com.google.ai.edge.gallery.data.cloud.supportsGalleryGenerateContentAdapter
import com.google.ai.edge.gallery.data.cloud.geminiFunctionCallingSupport
import com.google.gson.JsonObject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.google.ai.edge.gallery.data.cloud.GalleryAdapterTestCase
import com.google.ai.edge.gallery.data.cloud.GalleryAdapterValidationEvidence
import org.junit.After
import org.junit.Before
import org.junit.Test

class CloudAgentModelAdapterTest {
  @Before
  fun installPassingValidationEvidence() {
    com.google.ai.edge.gallery.data.cloud.GalleryAdapterValidationEvidence.installForTest(
      com.google.ai.edge.gallery.data.cloud.GalleryAdapterValidationEvidence.validForTest(
        "0123456789abcdef0123456789abcdef01234567",
        com.google.ai.edge.gallery.data.cloud.GalleryAdapterTestCase.entries.map { it.name }.toSet(),
      ),
    )
  }

  @After
  fun clearValidationEvidence() {
    com.google.ai.edge.gallery.data.cloud.GalleryAdapterValidationEvidence.installForTest(null)
  }

  @Before
  fun installPassingValidationEvidenceForTests() {
    GalleryAdapterValidationEvidence.installForTest(
      GalleryAdapterValidationEvidence.validForTest(
        "0123456789abcdef0123456789abcdef01234567",
        GalleryAdapterTestCase.entries.map { it.name }.toSet(),
      ),
    )
  }

  @After
  fun clearValidationEvidenceAfterTests() {
    GalleryAdapterValidationEvidence.installForTest(null)
  }

  @Test
  fun structuredCloudToolCallBecomesCoordinatorRequestWithoutExecutingTool() = runBlocking {
    var capturedRequest: CloudInferenceRequest? = null
    var executions = 0
    val tool = object : AgentTool {
      override val name = "read_device_status"
      override val description = "Read device status."
      override val parametersSchema = JsonObject().apply {
        addProperty("type", "object")
      }
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        executions++
        return AgentToolResult("""{"status":"ok"}""")
      }
    }
    val registry = AgentToolRegistry(listOf(tool))
    val source = FakeCloudInferenceSource { request ->
      capturedRequest = request
      CloudInferenceResult(
        text = "",
        toolCalls = listOf(CloudToolCall("call-1", "read_device_status", """{"detail":true}""")),
        finishReason = CloudFinishReason.TOOL_CALLS,
      )
    }
    val adapter = CloudAgentModelAdapter(
      model = freeToolModel(),
      inferenceSource = source,
      visibleTools = { registry },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
      systemInstruction = "Use registered tools only.",
    )

    val response = adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Read device status.")))

    assertTrue(response is AgentModelResponse.ToolCall)
    assertEquals("read_device_status", (response as AgentModelResponse.ToolCall).name)
    assertEquals(0, executions)
    assertEquals("read_device_status", capturedRequest!!.tools.single().name)
    assertEquals("Use registered tools only.", capturedRequest!!.messages.first().content)
    assertEquals(CloudOperation.TEXT_CONVERSATION, capturedRequest!!.operation)
  }

  @Test
  fun providerCorrelationAndSignedPartSurviveCoordinatorToolRoundTrip() = runBlocking {
    val rawPart = """{"functionCall":{"name":"read_device_status","id":"provider-id","args":{}},"thoughtSignature":"opaque-signature"}"""
    val requests = mutableListOf<CloudInferenceRequest>()
    val registry = AgentToolRegistry(listOf(object : AgentTool {
      override val name = "read_device_status"
      override val description = "Read status."
      override val parametersSchema = JsonObject().apply { addProperty("type", "object") }
      override suspend fun execute(arguments: JsonObject) = AgentToolResult("ready")
    }))
    val adapter = CloudAgentModelAdapter(
      model = freeToolModel(),
      inferenceSource = FakeCloudInferenceSource { request ->
        requests += request
        if (requests.size == 1) CloudInferenceResult(
          text = "",
          toolCalls = listOf(CloudToolCall(
            id = "provider-id",
            name = "read_device_status",
            argumentsJson = "{}",
            providerToolCallId = "provider-id",
            providerCallPartJson = rawPart,
          )),
          finishReason = CloudFinishReason.TOOL_CALLS,
        ) else CloudInferenceResult(text = "ready")
      },
      visibleTools = { registry },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )

    AgentCoordinator(adapter, registry).run("Read status.")

    val nextMessages = requests[1].messages
    assertEquals("provider-id", nextMessages[1].toolCalls.single().providerToolCallId)
    assertEquals(rawPart, nextMessages[1].toolCalls.single().providerCallPartJson)
    assertEquals("provider-id", nextMessages[2].providerToolCallId)
    assertEquals("cloud-1-0-provider-id", nextMessages[2].toolCallId)
  }

  @Test
  fun unknownFunctionCallingDoesNotExposeToolSchemasOrDispatchAllowance() = runBlocking {
    var capturedRequest: CloudInferenceRequest? = null
    val registry = AgentToolRegistry(listOf(object : AgentTool {
      override val name = "read_device_status"
      override val description = "Read device status."
      override val parametersSchema = JsonObject().apply { addProperty("type", "object") }
      override suspend fun execute(arguments: JsonObject) = AgentToolResult("ready")
    }))
    val model = freeToolModel().copy(
      capabilities = freeToolModel().capabilities.copy(functionCalling = CapabilitySupport.UNKNOWN),
    )
    val adapter = CloudAgentModelAdapter(
      model = model,
      inferenceSource = FakeCloudInferenceSource { request ->
        capturedRequest = request
        CloudInferenceResult(text = "No tool needed.")
      },
      visibleTools = { registry },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )

    adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Hello.")))

    assertTrue(capturedRequest!!.tools.isEmpty())
    assertTrue(adapter.visibleToolNames().isEmpty())
  }

  @Test
  fun priorToolCallAndAuthoritativeResultAreReturnedToProviderWithSameCallId() = runBlocking {
    var capturedRequest: CloudInferenceRequest? = null
    val source = FakeCloudInferenceSource { request ->
      capturedRequest = request
      CloudInferenceResult(text = "The device is ready.")
    }
    val adapter = CloudAgentModelAdapter(
      model = freeToolModel(),
      inferenceSource = source,
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    val arguments = JsonObject().apply { addProperty("detail", true) }

    val response = adapter.generate(
      listOf(
        AgentMessage(AgentMessage.Role.USER, "Check the device."),
        AgentMessage(
          role = AgentMessage.Role.ASSISTANT,
          toolCallId = "call-42",
          toolName = "read_device_status",
          toolArguments = arguments,
        ),
        AgentMessage(
          role = AgentMessage.Role.TOOL,
          content = """{"tool":"read_device_status","success":true,"result":{"status":"ready"}}""",
          toolCallId = "call-42",
          toolName = "read_device_status",
          toolSucceeded = true,
        ),
      )
    )

    assertEquals("The device is ready.", (response as AgentModelResponse.FinalAnswer).text)
    val history = capturedRequest!!.messages
    assertEquals("call-42", history[1].toolCalls.single().id)
    assertEquals("read_device_status", history[2].toolName)
    assertEquals("call-42", history[2].toolCallId)
  }

  @Test
  fun restoredCloudHistoryIsPrependedAndSnapshotIncludesFinalAssistantAnswer() = runBlocking {
    var capturedRequest: CloudInferenceRequest? = null
    val restoredHistory = listOf(
      CloudChatMessage(CloudMessageRole.USER, "My name is Brian."),
      CloudChatMessage(CloudMessageRole.ASSISTANT, "Hello, Brian."),
    )
    val adapter = CloudAgentModelAdapter(
      model = freeToolModel(),
      inferenceSource = FakeCloudInferenceSource { request ->
        capturedRequest = request
        CloudInferenceResult(text = "I remember our conversation.")
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
      initialCloudMessages = restoredHistory,
    )

    adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "What did I tell you?")))

    assertEquals("My name is Brian.", capturedRequest!!.messages[0].content)
    assertEquals("Hello, Brian.", capturedRequest!!.messages[1].content)
    assertEquals("What did I tell you?", capturedRequest!!.messages[2].content)
    assertEquals(restoredHistory, adapter.conversationHistory().take(2))
    assertEquals("I remember our conversation.", adapter.conversationHistory().last().content)
  }

  @Test
  fun completedCloudTurnIsIncludedInTheNextTurnWithoutDuplicatingToolIterations() = runBlocking {
    val requests = mutableListOf<CloudInferenceRequest>()
    val adapter = CloudAgentModelAdapter(
      model = freeToolModel(),
      inferenceSource = FakeCloudInferenceSource { request ->
        requests += request
        CloudInferenceResult(text = if (requests.size == 1) "First answer." else "Second answer.")
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )

    adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "First question.")))
    // AgentCoordinator passes the accumulated in-memory transcript on the next turn.
    adapter.generate(
      listOf(
        AgentMessage(AgentMessage.Role.USER, "First question."),
        AgentMessage(AgentMessage.Role.ASSISTANT, "First answer."),
        AgentMessage(AgentMessage.Role.USER, "Second question."),
      )
    )

    assertEquals("First question.", requests[1].messages[0].content)
    assertEquals("First answer.", requests[1].messages[1].content)
    assertEquals("Second question.", requests[1].messages[2].content)
    assertEquals(4, adapter.conversationHistory().size)
  }

  @Test
  fun coordinatorExecutesCloudRequestedToolAndFeedsAuthoritativeResultBack() = runBlocking {
    var executions = 0
    val providerRequests = mutableListOf<CloudInferenceRequest>()
    val tool = object : AgentTool {
      override val name = "read_device_status"
      override val description = "Read device status."
      override val parametersSchema = JsonObject().apply { addProperty("type", "object") }
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        executions++
        return AgentToolResult("""{"status":"ready","battery_percent":80}""")
      }
    }
    val registry = AgentToolRegistry(listOf(tool))
    val source = FakeCloudInferenceSource { request ->
      providerRequests += request
      if (providerRequests.size == 1) {
        CloudInferenceResult(
          text = "",
          toolCalls = listOf(CloudToolCall("native-call-1", "read_device_status", "{}")),
          finishReason = CloudFinishReason.TOOL_CALLS,
        )
      } else {
        CloudInferenceResult(text = "The device is ready.")
      }
    }
    val model = CloudAgentModelAdapter(
      model = freeToolModel(),
      inferenceSource = source,
      visibleTools = { registry },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )

    val result = AgentCoordinator(model, registry).run("Check device status.")

    assertTrue(result.isSuccessful)
    assertEquals(1, executions)
    assertEquals(1, result.toolCalls)
    // The adapter namespaces provider call IDs before handing them to the coordinator.
    // Verify that the authoritative tool result reuses the exact ID returned to the coordinator,
    // rather than incorrectly expecting the provider's original, un-namespaced ID.
    val coordinatorCallId = result.messages.single {
      it.role == AgentMessage.Role.ASSISTANT && it.toolCallId != null
    }.toolCallId
    assertTrue(providerRequests[1].messages.any {
      it.role == com.google.ai.edge.gallery.data.cloud.CloudMessageRole.TOOL &&
        it.toolCallId == coordinatorCallId &&
        it.content.contains("battery_percent")
    })
    assertEquals("The device is ready.", result.finalText)
  }

  @Test
  fun modelsWithoutReportedStreamingUseNonStreamingInference() = runBlocking {
    var generateCalls = 0
    var streamCalls = 0
    var receivedStreamFlag: Boolean? = null
    val source = object : CloudInferenceSource {
      override suspend fun generate(request: CloudInferenceRequest): CloudInferenceResult {
        generateCalls++
        receivedStreamFlag = request.stream
        return CloudInferenceResult(text = "Non-streaming answer.")
      }

      override fun stream(request: CloudInferenceRequest): Flow<CloudStreamEvent> {
        streamCalls++
        return flow { emit(CloudStreamEvent.Completed(CloudInferenceResult(text = "Wrong path."))) }
      }
    }
    val model = freeToolModel().copy(
      capabilities = freeToolModel().capabilities.copy(streaming = CapabilitySupport.UNKNOWN)
    )
    val adapter = CloudAgentModelAdapter(
      model = model,
      inferenceSource = source,
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )

    val response = adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Hello."))) {}

    assertEquals(1, generateCalls)
    assertEquals(0, streamCalls)
    assertFalse(receivedStreamFlag == true)
    assertTrue(response is AgentModelResponse.FinalAnswer)
    assertEquals("Non-streaming answer.", (response as AgentModelResponse.FinalAnswer).text)
  }

  @Test
  fun mediaAttachmentRequiresExplicitOperationBeforeSourceDispatch() = runBlocking {
    var dispatched = false
    val adapter = CloudAgentModelAdapter(
      model = freeToolModel(),
      inferenceSource = FakeCloudInferenceSource {
        dispatched = true
        CloudInferenceResult(text = "unused")
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    adapter.setPendingAttachments(listOf(
      CloudChatAttachment("photo.jpg", "image/jpeg", byteArrayOf(1, 2, 3)),
    ))

    val failure = runCatching {
      adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Describe this.")))
    }.exceptionOrNull()

    assertTrue(failure is IllegalArgumentException)
    assertTrue(failure?.message.orEmpty().contains("Select an explicit supported operation"))
    assertFalse(dispatched)
  }

  @Test
  fun videoAnalysisRejectsModelsWithoutVerifiedGalleryAdapterBeforeDispatch() = runBlocking {
    var dispatched = false
    // Adding VIDEO to a generic OpenRouter model's modality list is not evidence of a
    // Gallery-executable video route. OpenRouter's current Chat Completions adapter does not
    // implement native video input; the Gemini video adapter is a separate provider route.
    val model = freeToolModel().copy(
      capabilities = freeToolModel().capabilities.copy(
        inputModalities = freeToolModel().capabilities.inputModalities +
          com.google.ai.edge.gallery.data.cloud.ModelModality.VIDEO,
        functionCalling = CapabilitySupport.UNSUPPORTED,
      ),
    )
    val adapter = CloudAgentModelAdapter(
      model = model,
      inferenceSource = FakeCloudInferenceSource {
        dispatched = true
        CloudInferenceResult(text = "Unexpected video response.")
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    adapter.setPendingAttachments(
      attachments = listOf(CloudChatAttachment("clip.mp4", "video/mp4", byteArrayOf(1, 2, 3))),
      operation = CloudOperation.VIDEO_ANALYSIS,
    )

    val failure = runCatching {
      adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Find the key moment.")))
    }.exceptionOrNull()

    assertTrue(failure is IllegalArgumentException)
    assertTrue(failure?.message.orEmpty().contains("no verified Gallery adapter"))
    assertFalse(dispatched)
    assertTrue(adapter.visibleToolNames().isEmpty())
  }

  @Test
  fun geminiLiveFunctionCallingCapabilityDoesNotEnableGenerateContentTools() = runBlocking {
    var capturedRequest: CloudInferenceRequest? = null
    val registry = AgentToolRegistry(listOf(object : AgentTool {
      override val name = "read_device_status"
      override val description = "Read device status."
      override val parametersSchema = JsonObject().apply { addProperty("type", "object") }
      override suspend fun execute(arguments: JsonObject) = AgentToolResult("ready")
    }))
    val liveModel = freeToolModel().copy(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-3.8-live",
      capabilities = freeToolModel().capabilities.copy(functionCalling = CapabilitySupport.SUPPORTED),
      capabilitySourceUrl = "https://ai.google.dev/gemini-api/docs/models",
      supportedGenerationMethods = setOf("bidiGenerateContent"),
      registryMetadata = requireNotNull(freeToolModel().registryMetadata).copy(
        exactModelId = "gemini-3.8-live",
      ),
      generationMethodsReported = true,
    )
    listOf(
      "gemini-3.1-flash-live-preview",
      "gemini-3.8-live",
      "gemini-3.8-live-extended-thinking",
      "gemini-4-live",
    ).forEach { liveId ->
      assertEquals(CapabilitySupport.SUPPORTED, geminiFunctionCallingSupport(liveId))
      assertFalse(
        liveModel.copy(id = liveId).supportsGalleryGenerateContentAdapter()
      )
    }
    assertFalse(liveModel.supportsGalleryGenerateContentAdapter())
    assertFalse(liveModel.supportsGalleryFunctionCallingAdapter())
    val adapter = CloudAgentModelAdapter(
      model = liveModel,
      inferenceSource = FakeCloudInferenceSource { request ->
        capturedRequest = request
        CloudInferenceResult(text = "Should never be dispatched.")
      },
      visibleTools = { registry },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )

    val failure = runCatching {
      adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Hello.")))
    }.exceptionOrNull()

    assertTrue(failure is IllegalArgumentException)
    assertTrue(failure?.message.orEmpty().contains("has no complete Gallery adapter"))
    assertEquals(null, capturedRequest)
    assertTrue(adapter.visibleToolNames().isEmpty())
  }

  private class FakeCloudInferenceSource(
    private val handler: suspend (CloudInferenceRequest) -> CloudInferenceResult,
  ) : com.google.ai.edge.gallery.data.cloud.CloudInferenceSource {
    override suspend fun generate(request: CloudInferenceRequest): CloudInferenceResult =
      handler(request)
  }

  @Test
  fun mediaAttachmentsSurviveToolRoundTripsAndAreReleasedAfterFinalAnswer() = runBlocking {
    val attachment = CloudChatAttachment(
      displayName = "private-photo.jpg",
      mimeType = "image/jpeg",
      bytes = byteArrayOf(4, 8, 15, 16, 23, 42),
    )
    val requests = mutableListOf<CloudInferenceRequest>()
    val source = FakeCloudInferenceSource { request ->
      requests += request
      if (requests.size == 1) {
        CloudInferenceResult(
          text = "",
          toolCalls = listOf(CloudToolCall("call-media", "inspect_photo", """{"detail":"full"}""")),
          finishReason = CloudFinishReason.TOOL_CALLS,
        )
      } else {
        CloudInferenceResult(text = "The photo has been inspected.")
      }
    }
    val adapter = CloudAgentModelAdapter(
      model = freeToolModel(),
      inferenceSource = source,
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    adapter.setPendingAttachments(listOf(attachment), CloudOperation.IMAGE_UNDERSTANDING)
    val userMessage = AgentMessage(AgentMessage.Role.USER, "Inspect this photo.")
    val firstResponse = adapter.generate(listOf(userMessage)) as AgentModelResponse.ToolCall
    val toolArguments = JsonObject().apply { addProperty("detail", "full") }

    adapter.generate(
      listOf(
        userMessage,
        AgentMessage(
          role = AgentMessage.Role.ASSISTANT,
          toolCallId = firstResponse.callId,
          toolName = firstResponse.name,
          toolArguments = toolArguments,
        ),
        AgentMessage(
          role = AgentMessage.Role.TOOL,
          content = """{"inspected":true}""",
          toolCallId = firstResponse.callId,
          toolName = firstResponse.name,
          toolSucceeded = true,
        ),
      )
    )

    val firstTurnAttachment = requests[0].messages.single { it.role == CloudMessageRole.USER }
      .attachments.single()
    val toolRoundTripAttachment = requests[1].messages.single { it.role == CloudMessageRole.USER }
      .attachments.single()
    assertArrayEquals(attachment.bytes, firstTurnAttachment.bytes)
    assertArrayEquals(attachment.bytes, toolRoundTripAttachment.bytes)
    assertEquals(CloudOperation.IMAGE_UNDERSTANDING, requests[0].operation)
    assertEquals(CloudOperation.IMAGE_UNDERSTANDING, requests[1].operation)
    assertTrue(adapter.conversationHistory().flatMap { it.attachments }.isEmpty())
  }

  @Test
  fun pdfAttachmentIsAcceptedOnlyWhenModelReportsFileInput() = runBlocking {
    val pdf = CloudChatAttachment("brief.pdf", "application/pdf", byteArrayOf(37, 80, 68, 70))
    var capturedRequest: CloudInferenceRequest? = null
    val model = freeToolModel().copy(
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT,
          com.google.ai.edge.gallery.data.cloud.ModelModality.FILE),
        outputModalities = setOf(com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT),
      ),
    )
    val adapter = CloudAgentModelAdapter(
      model = model,
      inferenceSource = FakeCloudInferenceSource { request ->
        capturedRequest = request
        CloudInferenceResult(text = "PDF received.")
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    adapter.setPendingAttachments(listOf(pdf), CloudOperation.DOCUMENT_ANALYSIS)

    adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Read this PDF.")))

    assertEquals("brief.pdf", capturedRequest!!.messages.single().attachments.single().displayName)
    assertArrayEquals(pdf.bytes, capturedRequest!!.messages.single().attachments.single().bytes)
    assertEquals(CloudOperation.DOCUMENT_ANALYSIS, capturedRequest!!.operation)

    val unsupported = CloudAgentModelAdapter(
      model = model.copy(capabilities = CloudModelCapabilities(
        inputModalities = setOf(com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT),
        outputModalities = setOf(com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT),
      )),
      inferenceSource = FakeCloudInferenceSource { CloudInferenceResult(text = "unused") },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    unsupported.setPendingAttachments(listOf(pdf), CloudOperation.DOCUMENT_ANALYSIS)
    val failure = runCatching {
      unsupported.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Read this PDF.")))
    }.exceptionOrNull()
    assertTrue(failure is IllegalArgumentException)
    assertTrue(failure?.message.orEmpty().contains("no verified Gallery adapter for file input"))
  }

  @Test
  fun failedMediaTurnDoesNotRetainAttachmentsForTheNextAttempt() = runBlocking {
    val attachment = CloudChatAttachment(
      displayName = "private-photo.jpg",
      mimeType = "image/jpeg",
      bytes = byteArrayOf(1, 2, 3),
    )
    var calls = 0
    var retryRequest: CloudInferenceRequest? = null
    val adapter = CloudAgentModelAdapter(
      model = freeToolModel(),
      inferenceSource = FakeCloudInferenceSource { request ->
        calls++
        if (calls == 1) error("simulated provider failure")
        retryRequest = request
        CloudInferenceResult(text = "Retry succeeded.")
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    adapter.setPendingAttachments(listOf(attachment), CloudOperation.IMAGE_UNDERSTANDING)
    val userMessage = AgentMessage(AgentMessage.Role.USER, "Inspect this photo.")

    try {
      adapter.generate(listOf(userMessage))
      throw AssertionError("Expected the simulated provider failure.")
    } catch (failure: IllegalStateException) {
      assertEquals("simulated provider failure", failure.message)
    }

    adapter.generate(listOf(userMessage))
    assertTrue(
      retryRequest!!.messages.flatMap { it.attachments }.isEmpty()
    )
  }

  @Test
  fun liveAdapterAppliesBoundedRetriesToStreamingAndNonStreamingRequests() = runBlocking {
    for (streaming in listOf(CapabilitySupport.SUPPORTED, CapabilitySupport.UNSUPPORTED)) {
      var attempts = 0
      val model = freeToolModel().copy(
        capabilities = freeToolModel().capabilities.copy(streaming = streaming),
      )
      val adapter = CloudAgentModelAdapter(
        model = model,
        inferenceSource = FakeCloudInferenceSource {
          attempts++
          if (attempts == 1) {
            throw CloudProviderException(CloudProvider.OPENROUTER, 429, "Rate limited.")
          }
          CloudInferenceResult(text = "Recovered after one safe retry.")
        },
        visibleTools = { AgentToolRegistry(emptyList()) },
        paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
      )

      val response = adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Hello.")))

      assertEquals(2, attempts)
      assertTrue(response is AgentModelResponse.FinalAnswer)
      assertEquals("Recovered after one safe retry.", (response as AgentModelResponse.FinalAnswer).text)
    }
  }

  @Test
  fun imageGenerationUsesNonStreamingGenerateEvenWhenModelSupportsStreaming() = runBlocking {
    val png = byteArrayOf(
      0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
      0x00, 0x00, 0x00, 0x00,
    )
    var generateCalls = 0
    var streamCalls = 0
    var requestStream: Boolean? = null
    val source = object : CloudInferenceSource {
      override suspend fun generate(request: CloudInferenceRequest): CloudInferenceResult {
        generateCalls++
        requestStream = request.stream
        return CloudInferenceResult(
          text = "",
          images = listOf(CloudGeneratedImage.create(png, "image/png")),
        )
      }

      override fun stream(request: CloudInferenceRequest): Flow<CloudStreamEvent> {
        streamCalls++
        return flow {
          emit(CloudStreamEvent.Completed(CloudInferenceResult(text = "Wrong streaming path.")))
        }
      }
    }
    val base = geminiImageModel()
    val adapter = CloudAgentModelAdapter(
      model = base.copy(
        capabilities = base.capabilities.copy(streaming = CapabilitySupport.SUPPORTED),
      ),
      inferenceSource = source,
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    adapter.setPendingAttachments(emptyList(), CloudOperation.IMAGE_GENERATION)

    val response = adapter.generate(
      listOf(AgentMessage(AgentMessage.Role.USER, "Create an image.")),
    ) as AgentModelResponse.FinalAnswer

    assertEquals(1, generateCalls)
    assertEquals(0, streamCalls)
    assertEquals(false, requestStream)
    assertEquals(1, response.images.size)
    response.images.forEach { it.clear() }
  }

  @Test
  fun geminiImageGenerationDoesNotRetryAmbiguousProviderFailure() = runBlocking {
    var attempts = 0
    val adapter = CloudAgentModelAdapter(
      model = geminiImageModel(),
      inferenceSource = FakeCloudInferenceSource {
        attempts++
        throw CloudProviderException(CloudProvider.GEMINI_DEVELOPER, 429, "Rate limited.")
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    adapter.setPendingAttachments(emptyList(), CloudOperation.IMAGE_GENERATION)

    val failure = runCatching {
      adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Generate an image.")))
    }.exceptionOrNull()

    assertTrue(failure is CloudProviderException)
    assertEquals(1, attempts)
  }

  @Test
  fun imageGenerationReturnsValidatedImageArtifactsWithFinalAnswer() = runBlocking {
    val png = byteArrayOf(
      0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
      0x00, 0x00, 0x00, 0x00,
    )
    val generated = CloudGeneratedImage.create(png, "image/png")
    val adapter = CloudAgentModelAdapter(
      model = geminiImageModel(),
      inferenceSource = FakeCloudInferenceSource { request ->
        assertEquals(CloudOperation.IMAGE_GENERATION, request.operation)
        CloudInferenceResult(text = "", images = listOf(generated))
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    adapter.setPendingAttachments(emptyList(), CloudOperation.IMAGE_GENERATION)

    val response = adapter.generate(
      listOf(AgentMessage(AgentMessage.Role.USER, "Create a simple blue square.")),
    ) as AgentModelResponse.FinalAnswer

    assertEquals("", response.text)
    assertEquals(1, response.images.size)
    assertArrayEquals(png, response.images.single().copyBytes())
  }

  @Test
  fun imageArtifactsAreRejectedForNonImageOperations() = runBlocking {
    val generated = CloudGeneratedImage.create(
      byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
      "image/png",
    )
    val adapter = CloudAgentModelAdapter(
      model = freeToolModel(),
      inferenceSource = FakeCloudInferenceSource {
        CloudInferenceResult(text = "", images = listOf(generated))
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )

    val failure = runCatching {
      adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Describe this image.")))
    }.exceptionOrNull()

    assertTrue(failure is IllegalStateException)
    assertTrue(generated.copyBytes().all { it == 0.toByte() })
  }

  @Test
  fun imageGenerationRequiresAnImageArtifact() = runBlocking {
    val adapter = CloudAgentModelAdapter(
      model = geminiImageModel(),
      inferenceSource = FakeCloudInferenceSource { CloudInferenceResult(text = "Here is your image.") },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    adapter.setPendingAttachments(emptyList(), CloudOperation.IMAGE_GENERATION)

    val failure = runCatching {
      adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Generate an image.")))
    }.exceptionOrNull()

    assertTrue(failure is IllegalArgumentException)
  }

  private fun geminiImageModel(): CloudModel {
    val base = freeToolModel()
    val modelId = "gemini-3.1-flash-image"
    return base.copy(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = modelId,
      displayName = "Gemini 3.1 Flash Image",
      capabilities = base.capabilities.copy(
        inputModalities = setOf(
          com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT,
          com.google.ai.edge.gallery.data.cloud.ModelModality.IMAGE,
        ),
        outputModalities = setOf(com.google.ai.edge.gallery.data.cloud.ModelModality.IMAGE),
        functionCalling = CapabilitySupport.UNSUPPORTED,
      ),
      capabilitySourceUrl = com.google.ai.edge.gallery.data.cloud.CloudCapabilityDiscoveryEngine.GEMINI_IMAGE_MODEL_CAPABILITY_DOC,
      supportedGenerationMethods = emptySet(),
      generationMethodsReported = false,
      registryMetadata = base.registryMetadata!!.copy(
        exactModelId = modelId,
        providerApiCapabilitiesJson = """{"api_methods":["/v1beta/interactions"]}""",
      ),
    )
  }

  @Test
  fun audioScribeRejectsMultipleClipsBeforeProviderDispatch() = runBlocking {
    var providerCalls = 0
    val adapter = CloudAgentModelAdapter(
      model = freeToolModel(),
      inferenceSource = FakeCloudInferenceSource {
        providerCalls++
        CloudInferenceResult(text = "unexpected")
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    val clips = listOf(
      CloudChatAttachment("one.wav", "audio/wav", byteArrayOf(1, 2)),
      CloudChatAttachment("two.wav", "audio/wav", byteArrayOf(3, 4)),
    )
    adapter.setPendingAttachments(clips, CloudOperation.AUDIO_TRANSCRIPTION, "audio-session")

    val failure = runCatching {
      adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Transcribe.")))
    }.exceptionOrNull()

    assertTrue(failure is IllegalArgumentException)
    assertTrue(failure?.message.orEmpty().contains("exactly one audio clip"))
    assertEquals(0, providerCalls)
  }

  @Test
  fun audioScribeContractProjectsIntoProviderNeutralCloudInferenceRequest() = runBlocking {
    val base = freeToolModel()
    val audioModel = base.copy(
      capabilities = base.capabilities.copy(
        inputModalities = setOf(
          com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT,
          com.google.ai.edge.gallery.data.cloud.ModelModality.AUDIO,
        ),
        outputModalities = setOf(com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT),
      ),
    )
    var capturedRequest: CloudInferenceRequest? = null
    val adapter = CloudAgentModelAdapter(
      model = audioModel,
      inferenceSource = FakeCloudInferenceSource { request ->
        capturedRequest = request
        CloudInferenceResult(text = "Recognized words.")
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    adapter.setPendingAttachments(
      listOf(
        CloudChatAttachment(
          displayName = "voice.wav",
          mimeType = "audio/wav",
          bytes = byteArrayOf(1, 2, 3),
          durationMillis = 30_000,
        ),
      ),
      CloudOperation.AUDIO_TRANSCRIPTION,
      "audio-session",
    )

    val response = adapter.generate(
      listOf(AgentMessage(AgentMessage.Role.USER, "Transcribe this clip."))
    )

    assertTrue(response is AgentModelResponse.FinalAnswer)
    assertEquals(CloudOperation.AUDIO_TRANSCRIPTION, capturedRequest?.operation)
    assertTrue(capturedRequest?.consentGranted == true)
    assertEquals(30_000L, capturedRequest?.messages?.last()?.attachments?.single()?.durationMillis)
    assertEquals("voice.wav", capturedRequest?.messages?.last()?.attachments?.single()?.displayName)
  }

  @Test
  fun audioScribeUsesVerifiedTranscriptionRouteAndDoesNotRetryAmbiguousFailures() = runBlocking {
    val audioModel = freeToolModel().copy(
      capabilities = freeToolModel().capabilities.copy(
        inputModalities = setOf(
          com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT,
          com.google.ai.edge.gallery.data.cloud.ModelModality.AUDIO,
        ),
        outputModalities = setOf(com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT),
        streaming = CapabilitySupport.SUPPORTED,
      ),
    )
    assertTrue(audioModel.supportsGalleryOperation(CloudOperation.AUDIO_TRANSCRIPTION))
    var providerCalls = 0
    val adapter = CloudAgentModelAdapter(
      model = audioModel,
      inferenceSource = FakeCloudInferenceSource {
        providerCalls++
        throw CloudProviderException(
          provider = CloudProvider.OPENROUTER,
          statusCode = 500,
          message = "Ambiguous provider failure.",
        )
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    val ownedBytes = byteArrayOf(1, 2, 3)
    adapter.setPendingAttachments(
      listOf(
        CloudChatAttachment(
          displayName = "voice.wav",
          mimeType = "audio/wav",
          bytes = ownedBytes,
          durationMillis = 30_000,
        ),
      ),
      CloudOperation.AUDIO_TRANSCRIPTION,
      "audio-session",
    )

    val failure = runCatching {
      adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Transcribe this clip.")))
    }.exceptionOrNull()

    assertTrue(failure is CloudProviderException)
    assertEquals(1, providerCalls)
    assertArrayEquals(byteArrayOf(0, 0, 0), ownedBytes)
  }

  @Test
  fun audioScribeErasesPendingAudioWhenHandoffIsReplacedOrSessionCloses() {
    val adapter = CloudAgentModelAdapter(
      model = freeToolModel(),
      inferenceSource = FakeCloudInferenceSource { CloudInferenceResult(text = "unused") },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    val replacedBytes = byteArrayOf(1, 2, 3)
    val retainedBytes = byteArrayOf(4, 5, 6)

    adapter.setPendingAttachments(
      listOf(CloudChatAttachment("old.wav", "audio/wav", replacedBytes)),
      CloudOperation.AUDIO_TRANSCRIPTION,
      "audio-session",
    )
    adapter.setPendingAttachments(
      listOf(CloudChatAttachment("new.wav", "audio/wav", retainedBytes)),
      CloudOperation.AUDIO_TRANSCRIPTION,
      "audio-session",
    )

    assertArrayEquals(byteArrayOf(0, 0, 0), replacedBytes)
    adapter.close()
    assertArrayEquals(byteArrayOf(0, 0, 0), retainedBytes)
  }

  @Test
  fun audioScribeErasesOwnedPayloadAfterSuccessfulTranscription() = runBlocking {
    val audioModel = freeToolModel().copy(
      capabilities = freeToolModel().capabilities.copy(
        inputModalities = setOf(
          com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT,
          com.google.ai.edge.gallery.data.cloud.ModelModality.AUDIO,
        ),
        outputModalities = setOf(com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT),
      ),
    )
    val ownedBytes = byteArrayOf(7, 8, 9)
    val adapter = CloudAgentModelAdapter(
      model = audioModel,
      inferenceSource = FakeCloudInferenceSource { CloudInferenceResult(text = "Transcript.") },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    adapter.setPendingAttachments(
      listOf(CloudChatAttachment("voice.wav", "audio/wav", ownedBytes, durationMillis = 1_000)),
      CloudOperation.AUDIO_TRANSCRIPTION,
      "audio-session",
    )

    val response = adapter.generate(
      listOf(AgentMessage(AgentMessage.Role.USER, "Transcribe this clip."))
    )

    assertTrue(response is AgentModelResponse.FinalAnswer)
    assertArrayEquals(byteArrayOf(0, 0, 0), ownedBytes)
    assertTrue(adapter.conversationHistory().none { it.attachments.isNotEmpty() })
  }

  @Test
  fun audioScribeRequiresSessionIdentityBeforeProviderDispatch() = runBlocking {
    var providerCalls = 0
    val adapter = CloudAgentModelAdapter(
      model = freeToolModel(),
      inferenceSource = FakeCloudInferenceSource {
        providerCalls++
        CloudInferenceResult(text = "unexpected")
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    adapter.setPendingAttachments(
      listOf(CloudChatAttachment("voice.wav", "audio/wav", byteArrayOf(1, 2))),
      CloudOperation.AUDIO_TRANSCRIPTION,
    )

    val failure = runCatching {
      adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Transcribe.")))
    }.exceptionOrNull()

    assertTrue(failure is IllegalArgumentException)
    assertTrue(failure?.message.orEmpty().contains("missing its active session identity"))
    assertEquals(0, providerCalls)
  }

  @Test
  fun audioScribeDoesNotRetryAmbiguousNonStreamingFailure() = runBlocking {
    val audioModel = freeToolModel().copy(
      capabilities = freeToolModel().capabilities.copy(
        inputModalities = setOf(
          com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT,
          com.google.ai.edge.gallery.data.cloud.ModelModality.AUDIO,
        ),
        outputModalities = setOf(com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT),
        streaming = CapabilitySupport.UNSUPPORTED,
      ),
    )
    var providerCalls = 0
    val adapter = CloudAgentModelAdapter(
      model = audioModel,
      inferenceSource = FakeCloudInferenceSource {
        providerCalls++
        throw CloudProviderException(
          provider = CloudProvider.OPENROUTER,
          statusCode = 500,
          message = "Ambiguous non-streaming failure.",
        )
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    val ownedBytes = byteArrayOf(9, 8, 7)
    adapter.setPendingAttachments(
      listOf(
        CloudChatAttachment(
          displayName = "voice.wav",
          mimeType = "audio/wav",
          bytes = ownedBytes,
          durationMillis = 1_000,
        ),
      ),
      CloudOperation.AUDIO_TRANSCRIPTION,
      "audio-session",
    )

    val failure = runCatching {
      adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Transcribe this clip.")))
    }.exceptionOrNull()

    assertTrue(failure is CloudProviderException)
    assertEquals(1, providerCalls)
    assertArrayEquals(byteArrayOf(0, 0, 0), ownedBytes)
  }

  @Test
  fun audioScribeCancellationErasesAdapterOwnedPayload() = runBlocking {
    val audioModel = freeToolModel().copy(
      capabilities = freeToolModel().capabilities.copy(
        inputModalities = setOf(
          com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT,
          com.google.ai.edge.gallery.data.cloud.ModelModality.AUDIO,
        ),
        outputModalities = setOf(com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT),
        streaming = CapabilitySupport.UNSUPPORTED,
      ),
    )
    val providerEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
    val adapter = CloudAgentModelAdapter(
      model = audioModel,
      inferenceSource = object : CloudInferenceSource {
        override suspend fun generate(request: CloudInferenceRequest): CloudInferenceResult {
          providerEntered.complete(Unit)
          kotlinx.coroutines.awaitCancellation()
        }

        override fun stream(request: CloudInferenceRequest): Flow<CloudStreamEvent> = flow {
          providerEntered.complete(Unit)
          kotlinx.coroutines.awaitCancellation()
        }
      },
      visibleTools = { AgentToolRegistry(emptyList()) },
      paidOrUnknownAcknowledged = false,
      cloudDataConsentGranted = true,
    )
    val ownedBytes = byteArrayOf(4, 5, 6)
    adapter.setPendingAttachments(
      listOf(
        CloudChatAttachment(
          displayName = "private.wav",
          mimeType = "audio/wav",
          bytes = ownedBytes,
          durationMillis = 1_000,
        ),
      ),
      CloudOperation.AUDIO_TRANSCRIPTION,
      "audio-session",
    )

    val request = kotlinx.coroutines.CoroutineScope(kotlin.coroutines.coroutineContext).launch {
      adapter.generate(listOf(AgentMessage(AgentMessage.Role.USER, "Transcribe.")))
    }
    providerEntered.await()
    request.cancel()
    request.join()

    assertArrayEquals(byteArrayOf(0, 0, 0), ownedBytes)
    assertTrue(adapter.conversationHistory().flatMap { it.attachments }.isEmpty())
  }

  private fun freeToolModel() = CloudModel(
    provider = CloudProvider.OPENROUTER,
    id = "test-model:free",
    displayName = "Test model",
    pricing = CloudModelPricing(PricingClass.FREE),
    capabilities = CloudModelCapabilities(
      inputModalities = setOf(
        com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT,
        com.google.ai.edge.gallery.data.cloud.ModelModality.IMAGE,
      ),
      outputModalities = setOf(com.google.ai.edge.gallery.data.cloud.ModelModality.TEXT),
      functionCalling = CapabilitySupport.SUPPORTED,
    ),
    capabilitySourceUrl = "https://openrouter.ai/api/v1/models",
    chatCompatibility = com.google.ai.edge.gallery.data.cloud.CloudChatCompatibility.CHAT_COMPATIBLE,
    modelType = com.google.ai.edge.gallery.data.cloud.CloudModelType.TEXT,
    registryMetadata = CloudRegistryPickerMetadata(
      stableRecordId = "cloud-agent-adapter-test",
      exactModelId = "test-model:free",
      confidence = "HIGH",
      reviewStatus = "ACCEPTED",
      catalogListingState = "LISTED",
      providerApiCapabilitiesJson = """{"api_methods":["/api/v1/chat/completions"],"supported_parameters":["max_tokens"]}""",

      galleryAdapterSupport = "TEST_ONLY",
      accountAccess = "UNKNOWN",
      observedAtEpochMillis = System.currentTimeMillis(),
      fieldEvidence = mapOf(
        "canonical_model_id" to CloudRegistryFieldEvidence(
          status = "EXACT_SNAPSHOT_ID", confidence = "HIGH",
          sources = listOf("https://example.invalid/test-model"), note = "Exact-model identity evidence.",
          observedAtEpochMillis = System.currentTimeMillis(),
        ),
        "supported_parameters_and_endpoints" to CloudRegistryFieldEvidence(
          status = "OPENROUTER_CURRENT_CATALOG", confidence = "HIGH",
          sources = listOf("https://openrouter.ai/api/v1/models"), note = "Exact-model interactive endpoint.",
          observedAtEpochMillis = System.currentTimeMillis(),
        ),
        "input_modalities" to CloudRegistryFieldEvidence(
          status = "VERIFIED", confidence = "HIGH",
          sources = listOf("https://example.invalid/test-input"), note = "Exact-model test evidence.",
          observedAtEpochMillis = System.currentTimeMillis(),
        ),
        "output_modalities" to CloudRegistryFieldEvidence(
          status = "VERIFIED", confidence = "HIGH",
          sources = listOf("https://example.invalid/test-output"), note = "Exact-model test evidence.",
          observedAtEpochMillis = System.currentTimeMillis(),
        ),
        "function_calling_support" to CloudRegistryFieldEvidence(
          status = "VERIFIED", confidence = "HIGH",
          sources = listOf("https://example.invalid/test-function-calling"), note = "Exact-model test evidence.",
          observedAtEpochMillis = System.currentTimeMillis(),
        ),
      ),
      unresolvedFields = emptySet(),
    ),
  )
}
