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

package com.google.ai.edge.gallery.agent.coordinator

import com.google.ai.edge.gallery.data.audio.AudioScribeAttachmentDescriptor
import com.google.ai.edge.gallery.data.audio.AudioScribeOperation
import com.google.ai.edge.gallery.data.audio.AudioScribeTurnRequest
import com.google.ai.edge.gallery.data.cloud.ChatModelSelection
import com.google.ai.edge.gallery.data.cloud.identity
import com.google.ai.edge.gallery.data.cloud.CapabilitySupport
import com.google.ai.edge.gallery.data.cloud.CloudChatMessage
import com.google.ai.edge.gallery.data.cloud.CloudChatAttachment
import com.google.ai.edge.gallery.data.cloud.CloudFinishReason
import com.google.ai.edge.gallery.data.cloud.CloudInferenceRequest
import com.google.ai.edge.gallery.data.cloud.CloudInferenceMetrics
import com.google.ai.edge.gallery.data.cloud.CloudStreamEvent
import com.google.ai.edge.gallery.data.cloud.CloudInferenceSource
import com.google.ai.edge.gallery.data.cloud.CloudMessageRole
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudOperation
import com.google.ai.edge.gallery.data.cloud.CloudToolCall
import com.google.ai.edge.gallery.data.cloud.CloudToolDefinition
import com.google.ai.edge.gallery.data.cloud.PricingClass
import com.google.ai.edge.gallery.data.cloud.supportsGalleryFunctionCallingAdapter
import com.google.ai.edge.gallery.data.cloud.supportsGalleryGenerateContentAdapter
import com.google.ai.edge.gallery.data.cloud.supportsGalleryOperation
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.collect

/** Exposes actual provider usage and client-observed timing for the active user turn. */
interface CloudInferenceMetricsProvider {
  fun currentTurnMetrics(): CloudInferenceMetrics?
}

/** One-turn attachment handoff from the native runtime; the adapter never reads Android URIs. */
interface CloudAttachmentAwareAgentModel {
  fun setPendingAttachments(
    attachments: List<CloudChatAttachment>,
    operation: CloudOperation? = null,
    sessionId: String? = null,
    onRequestSubmitted: suspend () -> Unit = {},
  )
}

/**
 * Adapts a cloud provider to Gallery's existing model-neutral AgentCoordinator contract.
 *
 * This adapter only translates messages and structured tool requests. It never invokes a tool.
 * Every returned call is executed by AgentCoordinator through AgentToolExecutor and the existing
 * authoritative AgentToolRegistry, preserving validation, permissions, approvals, and evidence.
 */
class CloudAgentModelAdapter(
  private val model: CloudModel,
  private val inferenceSource: CloudInferenceSource,
  private val visibleTools: () -> AgentToolRegistry,
  private val paidOrUnknownAcknowledged: Boolean,
  private val cloudDataConsentGranted: Boolean = false,
  private val systemInstruction: String? = null,
  private val initialCloudMessages: List<CloudChatMessage> = emptyList(),
  private val maxOutputTokens: Int? = null,
  private val temperature: Double? = null,
  private val thinkingLevel: com.google.ai.edge.gallery.data.cloud.CloudThinkingLevel? = null,
  private val selectGroupHandler: (String) -> Boolean = { false },
) : OptionalAgentModelSession, StreamingAgentModel, AgentConversationHistoryObserver, AgentToolExecutionMetricsObserver, CloudInferenceMetricsProvider, CloudAttachmentAwareAgentModel {
  private val turnSequence = AtomicLong(0)
  private var budgetUserTurnCount = -1
  private var toolCallsInCurrentTurn = 0
  @Volatile private var turnStartedAtNanos: Long? = null
  @Volatile private var latestConversationHistory: List<CloudChatMessage> = initialCloudMessages.toList()
  @Volatile private var latestInputTokenCount: Int? = null
  @Volatile private var turnMetrics: CloudInferenceMetrics? = null
  @Volatile private var pendingAttachments: List<CloudChatAttachment> = emptyList()
  @Volatile private var activeTurnAttachments: List<CloudChatAttachment> = emptyList()
  @Volatile private var pendingOperation: CloudOperation? = null
  @Volatile private var activeTurnOperation: CloudOperation? = null
  @Volatile private var pendingSessionId: String? = null
  @Volatile private var activeTurnSessionId: String? = null
  @Volatile private var requestSubmissionCallback: (suspend () -> Unit)? = null
  @Volatile private var requestSubmissionNotified = false

  override fun setPendingAttachments(
    attachments: List<CloudChatAttachment>,
    operation: CloudOperation?,
    sessionId: String?,
    onRequestSubmitted: suspend () -> Unit,
  ) {
    // Replacing an unconsumed handoff must not leave its raw media buffers reachable.
    clearAudioAttachmentBytes(pendingAttachments)
    pendingAttachments = attachments.toList()
    pendingOperation = operation
    pendingSessionId = sessionId
    requestSubmissionCallback = onRequestSubmitted
    requestSubmissionNotified = false
  }

  override fun currentTurnMetrics(): CloudInferenceMetrics? = turnMetrics

  override fun onToolExecutionElapsed(elapsedMillis: Long) {
    val current = turnMetrics ?: return
    val now = System.nanoTime()
    val startedAt = turnStartedAtNanos
    turnMetrics = current.copy(
      turnElapsedMillis = startedAt?.let { ((now - it) / NANOS_PER_MILLISECOND).coerceAtLeast(0L) }
        ?: current.turnElapsedMillis,
      toolExecutionMillis = current.toolExecutionMillis + elapsedMillis.coerceAtLeast(0L),
    )
  }

  override fun conversationHistory(): List<CloudChatMessage> = latestConversationHistory.toList()

  override fun onToolResult(message: AgentMessage) {
    require(message.role == AgentMessage.Role.TOOL) {
      "Only completed tool messages can be appended to cloud conversation history."
    }
    latestConversationHistory = latestConversationHistory + CloudChatMessage(
      role = CloudMessageRole.TOOL,
      content = message.content,
      toolCallId = message.toolCallId,
      toolName = message.toolName,
      providerToolCallId = message.providerToolCallId,
      providerCallPartJson = message.providerCallPartJson,
    )
  }

  override fun visibleToolNames(): Set<String> =
    if (!model.supportsGalleryFunctionCallingAdapter()) emptySet()
    else visibleTools().names()

  /** Returns the latest provider-reported prompt size; never substitutes a character estimate. */
  override suspend fun currentTokenCount(): Int =
    latestInputTokenCount
      ?: throw UnsupportedOperationException(
        "The cloud provider has not reported prompt-token usage for this session yet."
      )

  override suspend fun selectGroup(groupId: String): Boolean = selectGroupHandler(groupId)

  override fun lastGroupSwitchFailureReason(): String? = null

  override fun interrupt() {
    // The owning executor cancels the active coroutine; Ktor propagates cancellation to the request.
  }

  override fun close() {
    // Drop per-session media buffers promptly; application-scoped transport and credentials survive.
    clearAudioAttachmentBytes(pendingAttachments)
    clearAudioAttachmentBytes(activeTurnAttachments)
    pendingAttachments = emptyList()
    activeTurnAttachments = emptyList()
    pendingOperation = null
    activeTurnOperation = null
    pendingSessionId = null
    activeTurnSessionId = null
    requestSubmissionCallback = null
    requestSubmissionNotified = false
    latestConversationHistory = emptyList()
    latestInputTokenCount = null
    turnMetrics = null
  }

  override suspend fun generate(messages: List<AgentMessage>): AgentModelResponse =
    generate(messages) {}

  override suspend fun generate(
    messages: List<AgentMessage>,
    onTextDelta: suspend (String) -> Unit,
  ): AgentModelResponse {
    var responseImageArtifacts =
      emptyList<com.google.ai.edge.gallery.data.cloud.CloudGeneratedImage>()
    try {
      // Promote the one-turn attachment/operation handoff before checking adapter eligibility.
      // Otherwise the first media turn is incorrectly checked as ordinary text conversation.
      val userTurnCount = messages.count { it.role == AgentMessage.Role.USER }
      if (userTurnCount != budgetUserTurnCount) {
        // A previous turn may have returned a tool call and kept its media alive for the
        // coordinator round-trip. A new user turn is the hard lifetime boundary.
        clearAudioAttachmentBytes(activeTurnAttachments)
        budgetUserTurnCount = userTurnCount
        toolCallsInCurrentTurn = 0
        turnMetrics = null
        turnStartedAtNanos = System.nanoTime()
        activeTurnAttachments = pendingAttachments
        activeTurnOperation = pendingOperation
        activeTurnSessionId = pendingSessionId
        pendingAttachments = emptyList()
        pendingOperation = null
        pendingSessionId = null
        requestSubmissionNotified = false
      }
      // Validate Audio Scribe's request envelope before checking model eligibility. These
      // checks are local and never dispatch media; they ensure malformed requests fail with
      // actionable contract errors instead of being masked by an unrelated model capability error.
      if (activeTurnOperation == CloudOperation.AUDIO_TRANSCRIPTION) {
        require(activeTurnSessionId?.isNotBlank() == true) {
          "Audio Scribe Cloud request is missing its active session identity. No request was sent."
        }
        require(activeTurnAttachments.size == 1) {
          "Audio Scribe accepts exactly one audio clip per turn. No request was sent."
        }
      }
      val hasOperationAdapter =
        if (activeTurnOperation == CloudOperation.AUDIO_TRANSCRIPTION ||
          activeTurnOperation == CloudOperation.IMAGE_EDITING ||
          activeTurnOperation == CloudOperation.IMAGE_GENERATION
        ) {
          model.supportsGalleryOperation(checkNotNull(activeTurnOperation))
        } else {
          model.supportsGalleryGenerateContentAdapter()
        }
      require(hasOperationAdapter) {
        "${model.displayName} has no complete Gallery adapter for the selected operation."
      }
      val requestStartedAt = System.nanoTime() / NANOS_PER_MILLISECOND
      var firstTextDeltaAt: Long? = null
      // Models without function-calling support can still provide ordinary chat responses. They
      // receive no tool schemas and the coordinator exposes an empty dispatch allowlist.
      // AgentCoordinator retains its complete in-memory conversation across turns. Restored
      // history is supplied separately because the coordinator starts empty after session restore.
      val audioScribeTurn = if (activeTurnOperation == CloudOperation.AUDIO_TRANSCRIPTION) {
        val attachment = activeTurnAttachments.single()
        AudioScribeTurnRequest(
          sessionId = checkNotNull(activeTurnSessionId),
          turnId = "cloud-turn-$userTurnCount",
          modelIdentity = ChatModelSelection.Cloud(model).identity,
          prompt = messages.lastOrNull { it.role == AgentMessage.Role.USER }?.content.orEmpty(),
          operation = AudioScribeOperation.TRANSCRIPTION,
          attachments = listOf(
            AudioScribeAttachmentDescriptor(
              displayName = attachment.displayName,
              mimeType = attachment.mimeType,
              encodedByteCount = attachment.bytes.size.toLong(),
              durationMillis = attachment.durationMillis,
            ),
          ),
          mediaTransmissionConsentGranted = cloudDataConsentGranted,
          paidOrUnknownCostAcknowledged =
            paidOrUnknownAcknowledged || model.pricing.classification == PricingClass.FREE,
        )
      } else {
        null
      }
      val transcript = initialCloudMessages + toCloudMessages(messages, activeTurnAttachments)
      val cloudMessages = buildList {
        systemInstruction?.takeIf { it.isNotBlank() }?.let {
          add(CloudChatMessage(CloudMessageRole.SYSTEM, it))
        }
        addAll(transcript)
      }
      val toolDefinitions =
        if (!model.supportsGalleryFunctionCallingAdapter()) emptyList()
        else visibleTools().all().map { tool ->
        CloudToolDefinition(
          name = tool.name,
          description = tool.description,
          jsonSchema = tool.parametersSchema.toString(),
        )
      }
      var completed: com.google.ai.edge.gallery.data.cloud.CloudInferenceResult? = null
      var retryCount = 0
      val streamedToolCalls = mutableListOf<com.google.ai.edge.gallery.data.cloud.CloudToolCall>()
      val streamedText = StringBuilder()
      val inferenceRequest = CloudInferenceRequest(
        model = model,
        messages = cloudMessages,
        tools = toolDefinitions,
        temperature = temperature,
        thinkingLevel = thinkingLevel?.takeIf { it in model.capabilities.thinkingLevels },
        maxOutputTokens = maxOutputTokens?.let { requested ->
          model.capabilities.maxOutputTokens
            ?.coerceAtMost(Int.MAX_VALUE.toLong())
            ?.toInt()
            ?.coerceAtMost(requested)
            ?: requested
        } ?: model.capabilities.maxOutputTokens
          ?.coerceAtMost(Int.MAX_VALUE.toLong())
          ?.toInt(),
        stream = model.capabilities.streaming == CapabilitySupport.SUPPORTED &&
          activeTurnOperation != CloudOperation.IMAGE_EDITING &&
          activeTurnOperation != CloudOperation.IMAGE_GENERATION,
        consentGranted = audioScribeTurn?.mediaTransmissionConsentGranted ?: cloudDataConsentGranted,
        paidOrUnknownAcknowledged = audioScribeTurn?.paidOrUnknownCostAcknowledged
          ?: (paidOrUnknownAcknowledged || model.pricing.classification == PricingClass.FREE),
        operation = audioScribeTurn?.operation?.cloudOperation ?: activeTurnOperation ?: if (activeTurnAttachments.isEmpty()) {
          CloudOperation.TEXT_CONVERSATION
        } else {
          throw IllegalArgumentException(
            "Select an explicit supported operation for the attached media before sending."
          )
        },
      )
      if (!requestSubmissionNotified) {
        requestSubmissionNotified = true
        requestSubmissionCallback?.invoke()
      }
      if (inferenceRequest.stream) {
        val eventFlow =
          if (audioScribeTurn != null) {
            // Audio transcription may be billable. Never replay it after an ambiguous provider
            // failure, even when the stream has not emitted a visible token yet.
            inferenceSource.stream(inferenceRequest)
          } else {
            inferenceSource.streamWithBoundedRetry(inferenceRequest)
          }
        eventFlow.collect { event ->
          require(completed == null) {
            "Cloud provider emitted an event after its terminal completion event."
          }
          when (event) {
            is CloudStreamEvent.TextDelta -> {
              if (firstTextDeltaAt == null && event.text.isNotEmpty()) firstTextDeltaAt = System.nanoTime() / NANOS_PER_MILLISECOND
              streamedText.append(event.text)
              onTextDelta(event.text)
            }
            is CloudStreamEvent.ToolCallDelta -> streamedToolCalls += event.call
            is CloudStreamEvent.Retried -> retryCount = maxOf(retryCount, event.retryCount)
            is CloudStreamEvent.Completed -> {
              retryCount = maxOf(retryCount, event.result.retryCount)
              completed = event.result
            }
          }
        }
      } else {
        // Do not call a provider's streaming endpoint when the catalog says streaming is unsupported
        // or unknown. Use the normalized non-streaming adapter and deliver its complete text once.
        val result = if (
          activeTurnOperation == CloudOperation.IMAGE_EDITING ||
          activeTurnOperation == CloudOperation.IMAGE_GENERATION ||
          audioScribeTurn != null
        ) {
          // Image generation/editing and audio transcription may be billable and non-idempotent;
          // never replay them after an ambiguous transport failure, even before response bytes arrive.
          inferenceSource.generate(inferenceRequest.copy(stream = false))
        } else {
          inferenceSource.generateWithBoundedRetry(inferenceRequest.copy(stream = false))
        }
        retryCount = result.retryCount
        if (result.text.isNotEmpty()) {
          // The complete response becomes visible at this point; record that client-observed time.
          firstTextDeltaAt = System.nanoTime() / NANOS_PER_MILLISECOND
          streamedText.append(result.text)
          onTextDelta(result.text)
        }
        streamedToolCalls += result.toolCalls
        completed = result
      }
      val terminal = completed
        ?: error("Cloud provider stream ended without a completed inference result.")
      // Usage is provider-authoritative. Keep the most recent prompt count available to Gallery's
      // context-aware Agent surfaces; leave it unavailable when a provider omits usage metadata.
      latestInputTokenCount = terminal.usage.inputTokens
        ?.takeIf { it in 0..Int.MAX_VALUE.toLong() }
        ?.toInt()
      val requestMetrics = CloudInferenceMetrics(
        requestCount = 1,
        inputTokens = terminal.usage.inputTokens,
        outputTokens = terminal.usage.outputTokens,
        totalTokens = terminal.usage.totalTokens,
        latestPromptTokens = terminal.usage.inputTokens,
        elapsedMillis = ((System.nanoTime() / NANOS_PER_MILLISECOND) - requestStartedAt).coerceAtLeast(0L),
        timeToFirstTokenMillis = firstTextDeltaAt?.let { (it - requestStartedAt).coerceAtLeast(0L) },
        cachedInputTokens = terminal.usage.cachedInputTokens,
        thoughtTokens = terminal.usage.thoughtTokens,
        reasoningTokens = terminal.usage.reasoningTokens,
        toolUsePromptTokens = terminal.usage.toolUsePromptTokens,
        retryCount = retryCount,
        turnElapsedMillis = ((System.nanoTime() - (turnStartedAtNanos ?: requestStartedAt * NANOS_PER_MILLISECOND)) /
          1_000_000L).coerceAtLeast(0L),
        toolExecutionMillis = 0L,
      )
      val previousMetrics = turnMetrics
      turnMetrics = if (previousMetrics == null) requestMetrics else CloudInferenceMetrics(
        requestCount = previousMetrics.requestCount + requestMetrics.requestCount,
        inputTokens = addReportedUsage(previousMetrics.inputTokens, requestMetrics.inputTokens),
        outputTokens = addReportedUsage(previousMetrics.outputTokens, requestMetrics.outputTokens),
        totalTokens = addReportedUsage(previousMetrics.totalTokens, requestMetrics.totalTokens),
        latestPromptTokens = requestMetrics.latestPromptTokens,
        elapsedMillis = previousMetrics.elapsedMillis + requestMetrics.elapsedMillis,
        timeToFirstTokenMillis = previousMetrics.timeToFirstTokenMillis
          ?: requestMetrics.timeToFirstTokenMillis,
        cachedInputTokens = addReportedUsage(previousMetrics.cachedInputTokens, requestMetrics.cachedInputTokens),
        thoughtTokens = addReportedUsage(previousMetrics.thoughtTokens, requestMetrics.thoughtTokens),
        reasoningTokens = addReportedUsage(previousMetrics.reasoningTokens, requestMetrics.reasoningTokens),
        toolUsePromptTokens = addReportedUsage(previousMetrics.toolUsePromptTokens, requestMetrics.toolUsePromptTokens),
        retryCount = previousMetrics.retryCount + requestMetrics.retryCount,
        turnElapsedMillis = requestMetrics.turnElapsedMillis,
        toolExecutionMillis = previousMetrics.toolExecutionMillis,
      )
      val response = terminal.copy(
        text = terminal.text.ifEmpty { streamedText.toString() },
        toolCalls = terminal.toolCalls.ifEmpty { streamedToolCalls },
      )
      responseImageArtifacts = response.images
      require(response.finishReason != CloudFinishReason.CONTENT_FILTER) {
        "Cloud provider blocked this response under its content policy."
      }
      require(response.finishReason != CloudFinishReason.PROVIDER_ERROR) {
        "Cloud provider reported an inference failure."
      }

      require(
        response.finishReason != CloudFinishReason.CONTENT_FILTER &&
          response.finishReason != CloudFinishReason.PROVIDER_ERROR &&
          response.finishReason != CloudFinishReason.LENGTH || response.toolCalls.isEmpty()
      ) {
        "Cloud provider returned an incomplete or policy-blocked response; structured tool calls were not dispatched."
      }
      if (response.images.isNotEmpty() && response.toolCalls.isNotEmpty()) {
        response.images.forEach { it.clear() }
        error("Cloud provider returned image artifacts and tool calls in one response; Gallery cannot safely deliver both.")
      }
      if (response.images.isNotEmpty() &&
        activeTurnOperation != CloudOperation.IMAGE_GENERATION &&
        activeTurnOperation != CloudOperation.IMAGE_EDITING
      ) {
        response.images.forEach { it.clear() }
        error("Cloud provider returned image artifacts for an operation that does not produce images.")
      }
      if (
        activeTurnOperation == CloudOperation.IMAGE_GENERATION ||
          activeTurnOperation == CloudOperation.IMAGE_EDITING
      ) {
        require(response.images.isNotEmpty()) {
          "The selected image operation completed without returning an image artifact."
        }
      }
      if (response.toolCalls.isNotEmpty()) {
        require(toolCallsInCurrentTurn + response.toolCalls.size <= MAX_TOOL_CALLS_PER_USER_TURN) {
          "Cloud agent stopped after reaching the limit of $MAX_TOOL_CALLS_PER_USER_TURN tool calls in one user turn."
        }
        toolCallsInCurrentTurn += response.toolCalls.size
        val turnId = turnSequence.incrementAndGet()
        val calls = response.toolCalls.mapIndexed { index, call ->
          val arguments = parseArguments(call)
          // Gemini does not return provider call IDs, and some providers may reuse IDs across
          // separate generations. Namespace every ID by adapter turn so the coordinator's
          // duplicate-call guard never mistakes a later legitimate call for a replay.
          val providerId = call.id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(48)
          AgentModelResponse.ToolCall(
            name = call.name,
            arguments = arguments,
            callId = "cloud-$turnId-$index-${providerId.ifBlank { "call" }}",
            precedingText = response.text,
            providerToolCallId = call.providerToolCallId
              ?: call.id.takeIf { model.provider == com.google.ai.edge.gallery.data.cloud.CloudProvider.OPENROUTER },
            providerCallPartJson = call.providerCallPartJson,
          )
        }
        // Persist the exact IDs returned to AgentCoordinator. The next coordinator turn adds
        // tool results with those same IDs, preserving provider-neutral transcript correlation.
        latestConversationHistory =
          transcript + CloudChatMessage(
            role = CloudMessageRole.ASSISTANT,
            content = response.text,
            toolCalls = calls.mapIndexed { index, call ->
              val providerCall = response.toolCalls[index]
              CloudToolCall(
                id = call.callId,
                name = call.name,
                argumentsJson = call.arguments.toString(),
                providerToolCallId = providerCall.providerToolCallId
                  ?: providerCall.id.takeIf {
                    model.provider == com.google.ai.edge.gallery.data.cloud.CloudProvider.OPENROUTER
                  },
                providerCallPartJson = providerCall.providerCallPartJson,
              )
            },
          )
        return if (calls.size == 1) {
          val call = calls.single()
          AgentModelResponse.ToolCall(
            call.name,
            call.arguments,
            call.callId,
            response.text,
            providerToolCallId = call.providerToolCallId,
            providerCallPartJson = call.providerCallPartJson,
          )
        } else {
          AgentModelResponse.ToolCalls(calls, response.text)
        }
      }

      if (response.finishReason == CloudFinishReason.TOOL_CALLS) {
        error("Provider reported tool calls but returned no structured tool-call payload.")
      }
      // Once the user turn is complete, retain only text/tool transcript data. Media bytes are
      // needed across tool round-trips, but must not linger in the session history after the answer.
      val completedTranscript = transcript.map { message ->
        if (message.attachments.isEmpty()) message else message.copy(attachments = emptyList())
      }
      latestConversationHistory =
        if (response.text.isNotEmpty()) completedTranscript + CloudChatMessage(CloudMessageRole.ASSISTANT, response.text)
        else completedTranscript
      clearAudioAttachmentBytes(activeTurnAttachments)
      activeTurnAttachments = emptyList()
      activeTurnSessionId = null
      return AgentModelResponse.FinalAnswer(response.text, response.images)
    } catch (failure: Throwable) {
      responseImageArtifacts.forEach { it.clear() }
      // A failed or cancelled turn must not retain potentially sensitive media bytes until
      // another turn or session close. Successful tool-call returns keep the buffers alive.
      clearAudioAttachmentBytes(pendingAttachments)
      clearAudioAttachmentBytes(activeTurnAttachments)
      pendingAttachments = emptyList()
      activeTurnAttachments = emptyList()
      pendingSessionId = null
      activeTurnSessionId = null
      throw failure
    }
  }

  private fun toCloudMessages(
    messages: List<AgentMessage>,
    attachmentsForTurn: List<CloudChatAttachment>,
  ): List<CloudChatMessage> {
    val output = mutableListOf<CloudChatMessage>()
    var index = 0
    while (index < messages.size) {
      val message = messages[index]
      when (message.role) {
        AgentMessage.Role.USER -> {
          require(message.extraContext.isEmpty()) {
            "This cloud adapter cannot safely serialize the runtime's extra context."
          }
          val messageAttachments =
            if (index == messages.indexOfLast { it.role == AgentMessage.Role.USER }) attachmentsForTurn
            else emptyList()
          messageAttachments.forEach { attachment ->
            val modality = com.google.ai.edge.gallery.data.cloud.attachmentModalityForMimeType(
              attachment.mimeType,
            ) ?: error("Unsupported cloud attachment MIME type: ${attachment.mimeType}")
            val requiredOperation = when (modality) {
              com.google.ai.edge.gallery.data.cloud.ModelModality.IMAGE -> CloudOperation.IMAGE_UNDERSTANDING
              com.google.ai.edge.gallery.data.cloud.ModelModality.AUDIO -> CloudOperation.AUDIO_TRANSCRIPTION
              com.google.ai.edge.gallery.data.cloud.ModelModality.VIDEO -> CloudOperation.VIDEO_ANALYSIS
              com.google.ai.edge.gallery.data.cloud.ModelModality.FILE -> CloudOperation.DOCUMENT_ANALYSIS
              else -> error("Unsupported cloud attachment modality: ${modality.name.lowercase()}.")
            }
            require(requiredOperation == activeTurnOperation && model.supportsGalleryOperation(requiredOperation)) {
              "Select an explicit supported operation; ${model.displayName} has no verified Gallery adapter for ${modality.name.lowercase()} input."
            }
          }
          output += CloudChatMessage(
            CloudMessageRole.USER,
            message.content,
            attachments = messageAttachments,
          )
          index++
        }
        AgentMessage.Role.ASSISTANT -> {
          if (message.toolCallId != null) {
            val calls = mutableListOf<CloudToolCall>()
            while (index < messages.size) {
              val pending = messages[index]
              if (pending.role != AgentMessage.Role.ASSISTANT || pending.toolCallId == null) break
              val name = pending.toolName
                ?: error("Assistant tool-call message is missing its tool name.")
              val arguments = pending.toolArguments
                ?: error("Assistant tool-call message is missing structured arguments.")
              calls += CloudToolCall(
                id = pending.providerToolCallId ?: pending.toolCallId,
                name = name,
                argumentsJson = arguments.toString(),
                providerToolCallId = pending.providerToolCallId,
                providerCallPartJson = pending.providerCallPartJson,
              )
              index++
            }
            output += CloudChatMessage(
              role = CloudMessageRole.ASSISTANT,
              content = "",
              toolCalls = calls,
            )
          } else {
            val assistantText = message.content
            index++
            val followingCalls = mutableListOf<CloudToolCall>()
            while (index < messages.size) {
              val pending = messages[index]
              if (pending.role != AgentMessage.Role.ASSISTANT || pending.toolCallId == null) break
              val name = pending.toolName
                ?: error("Assistant tool-call message is missing its tool name.")
              val arguments = pending.toolArguments
                ?: error("Assistant tool-call message is missing structured arguments.")
              followingCalls += CloudToolCall(
                id = pending.providerToolCallId ?: pending.toolCallId,
                name = name,
                argumentsJson = arguments.toString(),
                providerToolCallId = pending.providerToolCallId,
                providerCallPartJson = pending.providerCallPartJson,
              )
              index++
            }
            output += CloudChatMessage(
              role = CloudMessageRole.ASSISTANT,
              content = assistantText,
              toolCalls = followingCalls,
            )
          }
        }
        AgentMessage.Role.TOOL -> {
          output += CloudChatMessage(
            role = CloudMessageRole.TOOL,
            content = message.content,
            toolCallId = message.toolCallId,
            toolName = message.toolName,
            providerToolCallId = message.providerToolCallId,
            providerCallPartJson = message.providerCallPartJson,
          )
          index++
        }
      }
    }
    return output
  }

  /**
   * Audio payloads are owned by this adapter after handoff. Erase them at the end of the
   * successful turn, on failure/cancellation, on replacement, or when the session closes.
   * Image/video attachment lifetimes remain unchanged by this Audio Scribe-specific policy.
   */
  private fun clearAudioAttachmentBytes(attachments: List<CloudChatAttachment>) {
    attachments.forEach { attachment ->
      if (com.google.ai.edge.gallery.data.cloud.attachmentModalityForMimeType(
          attachment.mimeType,
        ) == com.google.ai.edge.gallery.data.cloud.ModelModality.AUDIO
      ) {
        attachment.bytes.fill(0)
      }
    }
  }

  private fun parseArguments(call: CloudToolCall): JsonObject {
    val parsed = try {
      JsonParser.parseString(call.argumentsJson)
    } catch (error: Exception) {
      throw IllegalArgumentException("Cloud tool '${call.name}' returned malformed JSON arguments.", error)
    }
    require(parsed.isJsonObject) {
      "Cloud tool '${call.name}' arguments must be a JSON object."
    }
    return parsed.asJsonObject.deepCopy()
  }

  companion object {
    /** Coordinator still enforces its model-turn limit; this bounds provider call batches per turn. */
    const val MAX_TOOL_CALLS_PER_USER_TURN = 24
  }
}


/** Sums only when both provider reports exist; missing usage never becomes a false zero. */
private fun addReportedUsage(previous: Long?, current: Long?): Long? =
  if (previous == null || current == null) null else previous + current

private const val NANOS_PER_MILLISECOND = 1_000_000L
