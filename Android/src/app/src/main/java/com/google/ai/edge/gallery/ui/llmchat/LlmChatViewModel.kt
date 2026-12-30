/*
 * Copyright 2025 Google LLC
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

package com.google.ai.edge.gallery.ui.llmchat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.graphics.asImageBitmap
import com.google.ai.edge.gallery.agent.coordinator.AgentCoordinator
import com.google.ai.edge.gallery.agent.coordinator.AgentToolRegistry
import com.google.ai.edge.gallery.agent.coordinator.IdentityDiagnosticShellTool
import com.google.ai.edge.gallery.agent.coordinator.LiteRtLmAgentModel
import com.google.ai.edge.gallery.agent.AgentEvent
import com.google.ai.edge.gallery.agent.AgentExecutionContext
import com.google.ai.edge.gallery.agent.AgentRequest
import com.google.ai.edge.gallery.agent.AgentPromptComponentSize
import com.google.ai.edge.gallery.agent.AgentExecutionDiagnosticsUi
import com.google.ai.edge.gallery.agent.AgentRuntimeConfig
import com.google.ai.edge.gallery.agent.CloudAgentSessionConfiguration
import com.google.ai.edge.gallery.agent.toProto
import com.google.ai.edge.gallery.agent.toDomain
import com.google.ai.edge.gallery.agent.AgentRuntimeExecutor
import com.google.ai.edge.gallery.agent.AiChatExecutor
import com.google.ai.edge.gallery.agent.CloudChatExecutor
import com.google.ai.edge.gallery.agent.Attachment
import com.google.ai.edge.gallery.agent.sessions.ContextCompactionSource
import com.google.ai.edge.gallery.agent.sessions.LlmSessionManager
import com.google.ai.edge.gallery.agent.sessions.formatAttachedFilePrompt
import com.google.ai.edge.gallery.agent.sessions.generateSessionId
import com.google.ai.edge.gallery.common.SystemPromptHelper
import com.google.ai.edge.gallery.common.metrics.InferenceMetrics
import com.google.ai.edge.gallery.common.metrics.MetricsTracker
import com.google.ai.edge.gallery.data.Config
import com.google.ai.edge.gallery.data.ConfigKeys
import com.google.ai.edge.gallery.data.BuiltInTaskId
import com.google.ai.edge.gallery.data.DataStoreRepository
import com.google.ai.edge.gallery.data.Model
import com.google.ai.edge.gallery.data.cloud.ChatModelIdentity
import com.google.ai.edge.gallery.data.cloud.ChatModelSelection
import com.google.ai.edge.gallery.data.cloud.CloudChatMessage
import com.google.ai.edge.gallery.data.cloud.CloudGeneratedImage
import com.google.ai.edge.gallery.data.cloud.MAX_CLOUD_IMAGE_PIXELS
import com.google.ai.edge.gallery.data.cloud.CloudInferenceMetrics
import com.google.ai.edge.gallery.data.cloud.CloudConversationHistoryMapper
import com.google.ai.edge.gallery.data.cloud.CloudMessageRole
import com.google.ai.edge.gallery.data.cloud.CloudThinkingLevel
import com.google.ai.edge.gallery.data.cloud.identity
import com.google.ai.edge.gallery.data.SystemPromptRepository
import com.google.ai.edge.gallery.data.Task
import com.google.ai.edge.gallery.data.awaitInitialization
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageBackend
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageConversationRequest
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageConversationResponse
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageFailure
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageImageInput
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageMessage
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageMessageRole
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageOperation
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageSessionIdentity
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageSessionLifecycle
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageTurnLifecycle
import com.google.ai.edge.gallery.ui.llmchat.askimage.normalizeLocalAskImageBitmaps
import com.google.ai.edge.gallery.ui.llmchat.askimage.toUserMessage
import com.google.ai.edge.gallery.di.IoDispatcher
import com.google.ai.edge.gallery.proto.ChatSessionProto
import com.google.ai.edge.gallery.tools.ToolAction
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageAudioClip
import com.google.ai.edge.gallery.ui.common.chat.ChatMessage
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageError
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageFile
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageInfo
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageImage
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageLoading
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageMapper
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageText
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageToolResult
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageThinking
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageType
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageWarning
import com.google.ai.edge.gallery.ui.common.chat.ChatSide
import com.google.ai.edge.gallery.ui.common.chat.ChatViewModel
import com.google.ai.edge.gallery.ui.common.chat.ContextCompactionStatus
import com.google.ai.edge.gallery.ui.common.chat.ContextCompactionTriggerType
import com.google.ai.edge.gallery.ui.common.chat.convertToLitertMessage
import com.google.ai.edge.gallery.ui.modelmanager.ModelManagerViewModel
import com.google.ai.edge.gallery.shizuku.ShizukuShellClient
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.Message
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

private const val TAG = "AGLlmChatViewModel"

/**
 * Rehydrates a previously displayed Local Ask Image attachment into LiteRT-LM conversation
 * history. Cloud media is deliberately excluded from this helper and remains turn-scoped.
 */
internal fun ChatMessageImage.toAskImageLitertMessage(): Message? {
  if (bitmaps.isEmpty()) return null
  val imageContents =
    bitmaps.mapIndexed { index, bitmap ->
      val persistedPath = persistedPaths?.getOrNull(index)
      if (persistedPath != null && File(persistedPath).isFile) {
        Content.ImageFile(persistedPath)
      } else {
        val output = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
          "A previous Ask Image attachment could not be encoded for Local history."
        }
        Content.ImageBytes(output.toByteArray())
      }
    }
  val contents = Contents.of(imageContents)
  return when (side) {
    ChatSide.USER -> Message.user(contents)
    ChatSide.AGENT -> Message.model(contents)
    ChatSide.SYSTEM -> null
  }
}

enum class CloudTurnOutcome { COMPLETED, FAILED, UNCERTAIN }

internal class CloudTurnTerminalGate {
  @Volatile private var outcome: CloudTurnOutcome? = null

  val isTerminal: Boolean get() = outcome != null

  fun complete(next: CloudTurnOutcome): Boolean = synchronized(this) {
    if (outcome != null) return@synchronized false
    outcome = next
    true
  }
}

@OptIn(ExperimentalApi::class)
internal suspend fun persistCompletedCloudTurn(persist: suspend () -> Boolean): Boolean = try {
  withContext(NonCancellable) { persist() }
} catch (cancelled: CancellationException) {
  throw cancelled
} catch (_: Exception) {
  false
}

/**
 * Decodes one provider-produced image only after validating its actual container bounds. The
 * returned encoded contract is used by Ask Image response validation; the Bitmap is used by the
 * existing shared chat image renderer and session persistence path.
 */
internal fun decodeCloudGeneratedImage(
  image: CloudGeneratedImage,
  maxPixels: Long = MAX_CLOUD_IMAGE_PIXELS,
): Pair<Bitmap, AskImageImageInput.EncodedBytes> {
  val bytes = image.copyBytes()
  try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val width = bounds.outWidth
    val height = bounds.outHeight
    require(width > 0 && height > 0) { "The provider returned an unreadable image." }
    val pixelCount = width.toLong() * height.toLong()
    require(pixelCount <= minOf(MAX_CLOUD_IMAGE_PIXELS, maxPixels)) {
      "The provider image exceeds Gallery's generated-image pixel budget."
    }
    val decodedMimeType = bounds.outMimeType?.substringBefore(';')?.lowercase()
    require(decodedMimeType == image.mimeType) {
      "The provider image's decoded MIME type does not match its declared MIME type."
    }
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
      ?: error("The provider image could not be decoded.")
    try {
      require(bitmap.width == width && bitmap.height == height) {
        "The provider image dimensions changed during decoding."
      }
      val encoded = AskImageImageInput.EncodedBytes.create(
        bytes = bytes,
        mimeType = image.mimeType,
        width = width,
        height = height,
      )
      return bitmap to encoded
    } catch (failure: Throwable) {
      bitmap.recycle()
      throw failure
    }
  } finally {
    bytes.fill(0)
    image.clear()
  }
}

open class LlmChatViewModelBase(
  private val systemPromptRepository: SystemPromptRepository? = null,
  private val modelFeedbackRepository: Any? = null,
  override val runtimeExecutor: AgentRuntimeExecutor,
  llmSessionManager: LlmSessionManager,
  dataStoreRepository: DataStoreRepository? = null,
  ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ChatViewModel(runtimeExecutor, llmSessionManager, dataStoreRepository, ioDispatcher) {
  private val _uiSystemPrompt = MutableStateFlow("")
  val uiSystemPrompt: StateFlow<String> = _uiSystemPrompt.asStateFlow()
  private val _liveMetrics = MutableStateFlow<InferenceMetrics?>(null)
  override val liveMetrics: StateFlow<InferenceMetrics?> = _liveMetrics.asStateFlow()
  private val _cloudInferenceMetrics = MutableStateFlow<CloudInferenceMetrics?>(null)
  val cloudInferenceMetrics: StateFlow<CloudInferenceMetrics?> = _cloudInferenceMetrics.asStateFlow()

  fun clearCloudInferenceMetrics() {
    _cloudInferenceMetrics.value = null
  }

  /** Narrow override point for exercising the completion persistence boundary without disk I/O. */
  protected open suspend fun persistCloudTurnSession(identity: ChatModelIdentity, taskId: String): Boolean =
    persistCurrentSession(identity, taskId)
  private var liveMetricsJob: Job? = null
  private var observedLiveMetricsModel: Model? = null
  // Map to track if the session was stopped by the model for a given model name.
  private val sessionStoppedByModel = mutableMapOf<String, Boolean>()
  // Active session transition job to ensure transitions (restore, new session, reset) do not race.
  private var sessionTransitionJob: Job? = null
  private val cloudAskImageSessionLifecycle = AskImageSessionLifecycle()

  protected open fun isLocalAskImageSessionActive(identity: AskImageSessionIdentity): Boolean = true

  /**
   * Called when a Local session transition fails or is cancelled. Subclasses may retire
   * backend-specific lifecycle state after the runtime has finished cancellation cleanup.
   */
  protected open suspend fun onAskImageSessionTransitionAborted() = Unit

  @Synchronized
  private fun requestCloudAskImageSessionRetirement() {
    val snapshot = cloudAskImageSessionLifecycle.snapshot()
    if (snapshot.phase == AskImageSessionLifecycle.Phase.ACTIVE) {
      snapshot.identity?.let(cloudAskImageSessionLifecycle::requestCancellation)
    }
  }

  @Synchronized
  private fun completeCloudAskImageSessionRetirement() {
    val snapshot = cloudAskImageSessionLifecycle.snapshot()
    if (snapshot.phase == AskImageSessionLifecycle.Phase.CANCELLING) {
      val previousIdentity = checkNotNull(snapshot.identity)
      check(cloudAskImageSessionLifecycle.completeCancellation(previousIdentity)) {
        "Ask Image could not complete cleanup of the previous Cloud session."
      }
    }
  }

  @Synchronized
  private fun completeCloudAskImageSessionTransition(
    taskId: String,
    identity: ChatModelIdentity,
    sessionId: String,
  ) {
    completeCloudAskImageSessionRetirement()
    if (taskId == BuiltInTaskId.LLM_ASK_IMAGE) {
      check(cloudAskImageSessionLifecycle.snapshot().phase == AskImageSessionLifecycle.Phase.IDLE) {
        "Ask Image cannot activate a new Cloud session before the previous session is retired."
      }
      cloudAskImageSessionLifecycle.start(
        AskImageSessionIdentity(
          backend = AskImageBackend.CLOUD,
          providerId = identity.provider,
          modelId = identity.modelId,
          sessionId = sessionId,
        ),
      )
    }
  }

  private fun promptComponentSizesForMessages(
    messages: List<ChatMessage>,
  ): List<AgentPromptComponentSize> =
    messages.mapIndexedNotNull { index, message ->
      val content = when (message) {
        is ChatMessageText -> message.content
        is ChatMessageFile -> message.content
        else -> null
      }
      content?.let { AgentPromptComponentSize.from("initial_message_${index + 1}", it) }
    }

  private fun Model.InitializationStatus.llmMetricsTracker(): MetricsTracker? =
    ((this as? Model.InitializationStatus.Initialized)?.instance as? LlmModelInstance)
      ?.metricsTracker

  /**
   * Reactively observes the live [InferenceMetrics] stream of [model] across its initialization and
   * session lifecycle, updating [liveMetrics] as snapshots are emitted.
   */
  override fun observeLiveMetrics(model: Model) {
    if (model.isAiCore) {
      observedLiveMetricsModel = model
      liveMetricsJob?.cancel()
      _liveMetrics.value = null
      return
    }
    if (observedLiveMetricsModel === model && liveMetricsJob?.isActive == true) {
      if (currentTaskId.isNotEmpty()) {
        syncLiveMetricsVisibility(model = model, enabled = uiState.value.showLiveMetrics)
      }
      return
    }
    observedLiveMetricsModel = model
    liveMetricsJob?.cancel()
    _liveMetrics.value = null
    liveMetricsJob = viewModelScope.launch {
      model.initStatusFlow
        .onEach { status ->
          if (currentTaskId.isNotEmpty()) {
            status.llmMetricsTracker()?.updateLiveMetrics(enabled = uiState.value.showLiveMetrics)
          }
        }
        .flatMapLatest { status -> status.llmMetricsTracker()?.liveMetrics ?: flowOf(null) }
        .collect { metrics -> _liveMetrics.value = metrics }
    }
  }

  override fun syncLiveMetricsVisibility(model: Model?, enabled: Boolean) {
    val targetModel = model ?: observedLiveMetricsModel ?: return
    targetModel.initStatusFlow.value.llmMetricsTracker()?.updateLiveMetrics(enabled = enabled)
  }

  /**
   * Sets the system prompt in the UI.
   *
   * This method updates the UI system prompt without saving it to the repository or resetting the
   * session. It is primarily used for initializing the UI system prompt.
   *
   * @param systemPrompt The new system prompt to set in the UI.
   */
  fun setUISystemPrompt(systemPrompt: String) {
    _uiSystemPrompt.value = systemPrompt
  }

  /**
   * Runs a real LiteRT-LM structured tool-call test against the loaded model.
   *
   * The temporary tool is intentionally restricted to the harmless "id" command; this is a
   * diagnostic, not the unrestricted shell-agent experience or its future approval policy.
   */
  fun runGemmaToolCallingDiagnostic(
    context: Context,
    model: Model,
    onResult: (String) -> Unit,
  ) {
    viewModelScope.launch(Dispatchers.Main) {
      val client = ShizukuShellClient(context)
      var agentModel: LiteRtLmAgentModel? = null
      try {
        check(!uiState.value.inProgress && !uiState.value.isResettingSession) {
          "Wait for the current chat response or session reset to finish before running the diagnostic."
        }
        check(model.instance != null) { "Load a model before running the diagnostic." }
        val registry = AgentToolRegistry(listOf(IdentityDiagnosticShellTool(client)))
        agentModel = LlmChatModelHelper.createAgentModel(
          model = model,
          tools = registry,
          systemInstruction =
            "You are running a controlled Android shell tool-calling diagnostic. " +
              "You MUST call android_shell exactly once with the argument command set to id. " +
              "Do not write a command as plain text. Do not request any other command. " +
              "After receiving the tool result, explain the reported shell identity.",
        )
        val result = AgentCoordinator(agentModel, registry).run(
          "Run the required Android shell identity diagnostic now."
        )
        val toolResult = result.messages.lastOrNull {
          it.role == com.google.ai.edge.gallery.agent.coordinator.AgentMessage.Role.TOOL
        }
        onResult(buildString {
          appendLine("Agent status: ${result.status}")
          appendLine("Model turns: ${result.modelTurns}")
          appendLine("Structured tool calls: ${result.toolCalls}")
          appendLine("Tool succeeded: ${toolResult?.toolSucceeded == true}")
          appendLine()
          appendLine("Gemma's final answer:")
          appendLine(result.finalText)
          if (result.toolCalls == 0) {
            appendLine()
            appendLine("DIAGNOSTIC: The model did not emit a structured tool call.")
          }
        })
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        onResult("Gemma tool-calling diagnostic failed: " +
          (error.message ?: error.javaClass.simpleName))
      } finally {
        agentModel?.close()
        runCatching { client.close() }
      }
    }
  }

  /**
   * Initializes a provider-native cloud conversation without creating or initializing a local
   * Gallery Model. When restoring, the structured provider transcript is preferred; legacy UI text
   * history is used as a best-effort fallback for older sessions that predate transcript storage.
   *
   * Media attachments are serialized only when the selected provider/model reports the matching
   * input modality; the runtime enforces bounded payload size before provider dispatch.
   */
  fun initializeCloudSession(
    context: Context,
    selection: ChatModelSelection.Cloud,
    task: Task,
    session: ChatSessionProto? = null,
    systemInstruction: String? = _uiSystemPrompt.value.ifEmpty { null },
    paidOrUnknownCostAcknowledged: Boolean = false,
    cloudAgentSessionConfiguration: CloudAgentSessionConfiguration? = null,
    cloudTemperature: Double? = null,
    cloudMaxOutputTokens: Int? = null,
    cloudThinkingLevel: CloudThinkingLevel? = null,
    onDone: () -> Unit = {},
    onError: (String) -> Unit = {},
  ) {
    val identity = selection.identity
    requestCloudAskImageSessionRetirement()
    currentTaskId = task.id
    currentCloudAgentSessionConfiguration =
      session?.takeIf { it.hasCloudAgentSessionConfiguration() }
        ?.cloudAgentSessionConfiguration
        ?: cloudAgentSessionConfiguration?.toProto()
    loadAutoCompact(task.id)
    sessionTransitionJob?.cancel()
    sessionTransitionJob = viewModelScope.launch(Dispatchers.Default) {
      setIsResettingSession(true)
      setInProgress(false)
      try {
        runtimeExecutor.interrupt()
        // Cloud initialization mutates executor configuration. Wait for the prior stream to finish
        // cancellation before replacing provider/model/session state.
        runtimeExecutor.awaitIdle()
        val sessionId = session?.sessionId?.takeIf { it.isNotBlank() } ?: generateSessionId()
        currentSessionId = sessionId

        val restoredMessages =
          session?.let { ChatMessageMapper.deserializeProtoMessages(it.messagesList) }.orEmpty()
        if (session == null) {
          clearMessages(identity)
        } else {
          setRestoredMessages(identity, restoredMessages)
        }

        val persistedTranscript =
          session?.cloudConversationMessagesList
            ?.takeIf { it.isNotEmpty() }
            ?.let(CloudConversationHistoryMapper::fromProto)
        val initialCloudMessages =
          persistedTranscript ?: restoredMessages.mapNotNull { message ->
            when (message) {
              is ChatMessageText ->
                CloudChatMessage(
                  role =
                    if (message.side == ChatSide.USER) CloudMessageRole.USER
                    else CloudMessageRole.ASSISTANT,
                  content = message.content,
                )
              is ChatMessageFile ->
                CloudChatMessage(
                  role =
                    if (message.side == ChatSide.USER) CloudMessageRole.USER
                    else CloudMessageRole.ASSISTANT,
                  content = message.content,
                )
              else -> null
            }
          }

        val config =
          AgentRuntimeConfig(
            cloudModel = selection.model,
            taskId = task.id,
            sessionId = sessionId,
            supportImage = task.id == BuiltInTaskId.LLM_ASK_IMAGE,
            supportAudio = false,
            systemInstruction = systemInstruction,
            initialCloudMessages = initialCloudMessages,
            paidOrUnknownCloudCostAcknowledged = paidOrUnknownCostAcknowledged,
            cloudAgentSessionConfiguration = currentCloudAgentSessionConfiguration?.toDomain(),
            cloudTemperature = cloudTemperature,
            cloudMaxOutputTokens = cloudMaxOutputTokens,
            cloudThinkingLevel = cloudThinkingLevel,
          )
        var initializationError = ""
        runtimeExecutor.initialize(context, config) { error ->
          initializationError = error
        }
        check(initializationError.isEmpty()) {
          initializationError.ifEmpty { "Cloud runtime initialization failed." }
        }
        runtimeExecutor.resetSession(config)
        completeCloudAskImageSessionTransition(
          taskId = task.id,
          identity = identity,
          sessionId = sessionId,
        )
        setIsResettingSession(false)
        onDone()
      } catch (cancelled: CancellationException) {
        withContext(NonCancellable) {
          runtimeExecutor.awaitIdle()
          completeCloudAskImageSessionRetirement()
          setIsResettingSession(false)
        }
        throw cancelled
      } catch (error: Exception) {
        withContext(NonCancellable) {
          runtimeExecutor.awaitIdle()
          completeCloudAskImageSessionRetirement()
          setIsResettingSession(false)
        }
        Log.e(TAG, "Failed to initialize cloud conversation: ${error.message}", error)
        val errorMessage =
          if (task.id == BuiltInTaskId.LLM_ASK_IMAGE) {
            AskImageFailure.BackendUnavailable(
              AskImageBackend.CLOUD,
              error.message ?: error.javaClass.simpleName,
            ).toUserMessage()
          } else {
            error.message ?: error.javaClass.simpleName
          }
        onError(errorMessage)
      }
    }
  }

  /**
   * Runs one cloud turn, optionally with capability-gated media attachments, through the same
   * native AgentRuntimeExecutor used by local models. Tool calls still pass through AgentCoordinator
   * and the authoritative native registry.
   * The selected provider/model identity owns the UI transcript bucket; no local Model is created.
   */
  fun generateCloudResponse(
    selection: ChatModelSelection.Cloud,
    input: String,
    attachments: List<Attachment> = emptyList(),
    operation: com.google.ai.edge.gallery.data.cloud.CloudOperation =
      com.google.ai.edge.gallery.data.cloud.CloudOperation.TEXT_CONVERSATION,
    onFirstToken: () -> Unit = {},
    onSubmitted: () -> Unit = {},
    onDone: () -> Unit = {},
    onError: (String) -> Unit,
    onTerminal: (CloudTurnOutcome) -> Unit = {},
  ) {
    val identity = selection.identity
    val askImageRequest =
      if (currentTaskId == BuiltInTaskId.LLM_ASK_IMAGE) {
        val askImageOperation =
          when (operation) {
            com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_UNDERSTANDING ->
              AskImageOperation.UNDERSTANDING
            com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_EDITING ->
              AskImageOperation.EDITING
            com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_GENERATION ->
              AskImageOperation.GENERATION
            else -> {
              onError("Ask Image does not support the requested Cloud operation.")
              return
            }
          }
        try {
          AskImageConversationRequest(
            identity = AskImageSessionIdentity(
              backend = AskImageBackend.CLOUD,
              providerId = identity.provider,
              modelId = identity.modelId,
              sessionId = currentSessionId,
            ),
            operation = askImageOperation,
            systemInstruction = _uiSystemPrompt.value.ifEmpty { null },
            history = runtimeExecutor.cloudConversationHistory().orEmpty().mapNotNull { message ->
              val role = when (message.role) {
                CloudMessageRole.USER -> AskImageMessageRole.USER
                CloudMessageRole.ASSISTANT -> AskImageMessageRole.ASSISTANT
                else -> null
              } ?: return@mapNotNull null
              message.content.takeIf(String::isNotBlank)?.let {
                AskImageMessage(role = role, text = it)
              }
            },
            prompt = input,
            // The existing Cloud adapter owns media serialization and consent-gated attachment
            // transport. Keep those payloads in AgentRequest rather than copying bytes here.
            images = emptyList(),
            externalImageAttachmentCount = attachments.count { attachment ->
              attachment is Attachment.ImageBitmap || attachment is Attachment.ImageUri
            },
          )
        } catch (error: IllegalArgumentException) {
          onError(
            AskImageFailure.InvalidRequest(
              error.message ?: "The Cloud Ask Image request is invalid.",
            ).toUserMessage(),
          )
          return
        }
      } else {
        null
      }
    if (
      askImageRequest != null &&
        attachments.any { attachment ->
          attachment !is Attachment.ImageBitmap && attachment !is Attachment.ImageUri
        }
    ) {
      onError(
        AskImageFailure.InvalidAttachment(
          "Ask Image accepts image attachments only.",
        ).toUserMessage(),
      )
      return
    }
    if (askImageRequest != null) {
      val snapshot = cloudAskImageSessionLifecycle.snapshot()
      if (
        snapshot.phase != AskImageSessionLifecycle.Phase.ACTIVE ||
          snapshot.identity != askImageRequest.identity
      ) {
        onError(
          AskImageFailure.InvalidRequest(
            "The active Cloud Ask Image session does not match this request. " +
              "Reinitialize the session before sending.",
          ).toUserMessage(),
        )
        return
      }
    }
    val accelerator = "cloud"
    _cloudInferenceMetrics.value = null
    viewModelScope.launch(Dispatchers.Default) {
      setInProgress(true)
      setPreparing(true)
      addMessage(identity, ChatMessageLoading(accelerator = accelerator))
      var firstRun = true
      var requestSubmitted = false
      val askImageTurnLifecycle = askImageRequest?.let { AskImageTurnLifecycle() }
      val terminalGate = CloudTurnTerminalGate()
      val startTime = System.currentTimeMillis()
      try {
        val request =
          AgentRequest(
            query = askImageRequest?.prompt ?: input,
            attachments = attachments,
            metadata = buildMap {
              put(AgentRequest.SESSION_ID, currentSessionId)
              put(AgentRequest.CLOUD_OPERATION, operation.name)
              askImageRequest?.let { askImage ->
                put(AgentRequest.ASK_IMAGE_BACKEND, askImage.identity.backend.name)
                put(AgentRequest.ASK_IMAGE_PROVIDER, askImage.identity.providerId.orEmpty())
                put(AgentRequest.ASK_IMAGE_MODEL, askImage.identity.modelId)
                put(AgentRequest.ASK_IMAGE_SESSION, askImage.identity.sessionId)
                put(AgentRequest.ASK_IMAGE_OPERATION, askImage.operation.name)
              }
            },
          )
        runtimeExecutor.executeStream(AgentExecutionContext(), request).collect { event ->
          if (terminalGate.isTerminal) return@collect
          when (event) {
            is AgentEvent.LoopInitiated -> Unit
            AgentEvent.RequestSubmitted -> {
              if (!requestSubmitted) {
                requestSubmitted = true
                askImageTurnLifecycle?.markSubmitted()
                onSubmitted()
              }
            }
            is AgentEvent.CloudMetrics -> {
              _cloudInferenceMetrics.value = event.metrics
            }
            is AgentEvent.ToolResult -> {
              if (getLastMessage(identity)?.type == ChatMessageType.LOADING) {
                removeLastMessage(identity)
              }
              addMessage(identity, ChatMessageToolResult(event.result))
              withContext(NonCancellable) {
                persistCurrentSession(identity, currentTaskId)
              }
            }
            is AgentEvent.StreamToken -> {
              val lastMessage = getLastMessage(identity)
              val wasLoading = lastMessage?.type == ChatMessageType.LOADING
              if (wasLoading) removeLastMessage(identity)
              val thinkingText = event.thinking
              if (!thinkingText.isNullOrEmpty()) {
                if (getLastMessage(identity)?.type != ChatMessageType.THINKING) {
                  addMessage(
                    identity,
                    ChatMessageThinking(
                      content = "",
                      inProgress = true,
                      side = ChatSide.AGENT,
                      accelerator = accelerator,
                    ),
                  )
                }
                updateLastThinkingMessageContentIncrementally(identity, thinkingText)
              } else {
                val currentLast = getLastMessage(identity)
                if (currentLast is ChatMessageThinking && currentLast.inProgress) {
                  replaceLastMessage(
                    identity,
                    ChatMessageThinking(
                      content = currentLast.content,
                      inProgress = false,
                      side = currentLast.side,
                      accelerator = currentLast.accelerator,
                      hideSenderLabel = currentLast.hideSenderLabel,
                    ),
                    ChatMessageType.THINKING,
                  )
                }
                if (
                  getLastMessage(identity)?.let {
                    it.type != ChatMessageType.TEXT || it.side != ChatSide.AGENT
                  } != false
                ) {
                  addMessage(
                    identity,
                    ChatMessageText(
                      content = "",
                      side = ChatSide.AGENT,
                      accelerator = accelerator,
                    ),
                  )
                }
                val latency =
                  if (event.done) (System.currentTimeMillis() - startTime).toFloat() else -1f
                if (event.token.isNotEmpty() || wasLoading || event.done) {
                  updateLastTextMessageContentIncrementally(identity, event.token, latency)
                }
              }
              if (firstRun) {
                firstRun = false
                setPreparing(false)
                onFirstToken()
              }
            }
            is AgentEvent.LoopTerminated -> {
              val generatedImages = mutableListOf<Pair<Bitmap, AskImageImageInput.EncodedBytes>>()
              var remainingImagePixels =
                com.google.ai.edge.gallery.data.cloud.MAX_CLOUD_GENERATED_IMAGE_TOTAL_PIXELS
              try {
                event.images.forEach { image ->
                  val decoded = decodeCloudGeneratedImage(image, remainingImagePixels)
                  remainingImagePixels -= decoded.first.width.toLong() * decoded.first.height.toLong()
                  generatedImages += decoded
                }
              } catch (error: Exception) {
                event.images.forEach(CloudGeneratedImage::clear)
                generatedImages.forEach { it.first.recycle() }
                throw error
              }
              val normalizedAskImageResponse =
                askImageRequest?.let {
                  if (event.finalResponse.isNotBlank() || generatedImages.isNotEmpty()) {
                    AskImageConversationResponse(
                      text = event.finalResponse,
                      images = generatedImages.map { it.second },
                    )
                  } else null
                }
              val hasVisibleAssistantResponse =
                generatedImages.isNotEmpty() || getLastMessage(identity)?.let {
                  it is ChatMessageText && it.side == ChatSide.AGENT && it.content.isNotBlank()
                } == true
              val emptyAskImageResult =
                askImageRequest != null &&
                  normalizedAskImageResponse == null &&
                  !hasVisibleAssistantResponse
              val outcome =
                if (emptyAskImageResult) CloudTurnOutcome.FAILED else CloudTurnOutcome.COMPLETED
              if (!terminalGate.complete(outcome)) {
                generatedImages.forEach {
                  it.first.recycle()
                  it.second.clear()
                }
                return@collect
              }
              if (emptyAskImageResult) {
                if (askImageTurnLifecycle != null && !askImageTurnLifecycle.rejectResponse()) {
                  return@collect
                }
              } else if (askImageTurnLifecycle != null && !askImageTurnLifecycle.complete()) {
                generatedImages.forEach {
                  it.first.recycle()
                  it.second.clear()
                }
                return@collect
              }
              onTerminal(outcome)
              if (firstRun) {
                firstRun = false
                setPreparing(false)
                onFirstToken()
              }
              if (getLastMessage(identity)?.type == ChatMessageType.LOADING) {
                removeLastMessage(identity)
              }
              if (emptyAskImageResult) {
                val errorMessage =
                  AskImageFailure.ExecutionFailed(
                    "The selected model completed without returning a usable response.",
                    retryable = false,
                  ).toUserMessage()
                addMessage(identity, ChatMessageError(errorMessage))
                setPreparing(false)
                setInProgress(false)
                persistCurrentSession(identity, currentTaskId)
                onError(errorMessage)
                return@collect
              }
              normalizedAskImageResponse?.images?.forEach { image ->
                (image as? AskImageImageInput.EncodedBytes)?.clear()
              }
              if (generatedImages.isNotEmpty()) {
                val bitmaps = generatedImages.map { it.first }
                addMessage(
                  identity,
                  ChatMessageImage(
                    bitmaps = bitmaps,
                    imageBitMaps = bitmaps.map { it.asImageBitmap() },
                    side = ChatSide.AGENT,
                    accelerator = accelerator,
                  ),
                )
              }
              val finalResponse = normalizedAskImageResponse?.text ?: event.finalResponse
              if (
                finalResponse.isNotBlank() &&
                  getLastMessage(identity)?.let {
                    it is ChatMessageText && it.side == ChatSide.AGENT
                  } != true
              ) {
                addMessage(
                  identity,
                  ChatMessageText(
                    content = finalResponse,
                    side = ChatSide.AGENT,
                    accelerator = accelerator,
                  ),
                )
              }
              try {
                val persisted = persistCompletedCloudTurn {
                  persistCloudTurnSession(identity, currentTaskId)
                }
                if (!persisted) {
                  addMessage(
                    identity,
                    ChatMessageWarning(
                      "The response completed, but this conversation could not be saved. " +
                        "The response is still available in this chat; do not resend the request.",
                    ),
                  )
                }
              } finally {
                setPreparing(false)
                setInProgress(false)
                onDone()
              }
            }
            is AgentEvent.Error -> {
              val outcome = if (event.outcome == AgentEvent.FailureOutcome.UNCERTAIN) {
                CloudTurnOutcome.UNCERTAIN
              } else CloudTurnOutcome.FAILED
              if (!terminalGate.complete(outcome)) return@collect
              if (event.outcome == AgentEvent.FailureOutcome.UNCERTAIN) {
                askImageTurnLifecycle?.markUncertain()
              } else {
                askImageTurnLifecycle?.fail()
              }
              onTerminal(outcome)
              if (getLastMessage(identity)?.type == ChatMessageType.LOADING) {
                removeLastMessage(identity)
              }
              val errorMessage =
                if (askImageRequest != null) {
                  val uncertain =
                    askImageTurnLifecycle?.snapshot() == AskImageTurnLifecycle.Phase.UNCERTAIN
                  AskImageFailure.ExecutionFailed(
                    if (uncertain) {
                      "The image request may have reached the provider, but no reliable final result was received. " +
                        "Gallery will not resend it automatically. ${event.errorMessage}"
                    } else event.errorMessage,
                    retryable = false,
                  ).toUserMessage()
                } else {
                  event.errorMessage
                }
              addMessage(identity, ChatMessageError(errorMessage))
              setInProgress(false)
              setPreparing(false)
              persistCurrentSession(identity, currentTaskId)
              onError(errorMessage)
            }
            is AgentEvent.LoopCancelled -> {
              val outcome = if (requestSubmitted) CloudTurnOutcome.UNCERTAIN else CloudTurnOutcome.FAILED
              if (!terminalGate.complete(outcome)) return@collect
              askImageTurnLifecycle?.cancel()
              onTerminal(outcome)
              if (getLastMessage(identity)?.type == ChatMessageType.LOADING) {
                removeLastMessage(identity)
              }
              setInProgress(false)
              setPreparing(false)
              val message = if (requestSubmitted) {
                "The request may have reached the provider before it was stopped. " +
                "Gallery will not resend it automatically."
              } else {
                "The request was stopped before submission."
              }
              val displayMessage =
                if (askImageRequest != null) AskImageFailure.Cancelled.toUserMessage(message)
                else message
              addMessage(identity, ChatMessageError(displayMessage))
              withContext(NonCancellable) {
                persistCurrentSession(identity, currentTaskId)
              }
              onError(displayMessage)
            }
          }
        }
        if (!terminalGate.isTerminal) {
          val outcome = if (requestSubmitted) CloudTurnOutcome.UNCERTAIN else CloudTurnOutcome.FAILED
          askImageTurnLifecycle?.fail()
          if (terminalGate.complete(outcome)) {
            onTerminal(outcome)
            setInProgress(false)
            setPreparing(false)
            if (getLastMessage(identity)?.type == ChatMessageType.LOADING) {
              removeLastMessage(identity)
            }
            val message = if (requestSubmitted) {
              "The request may have reached the provider, but no final result was received. " +
                "Gallery will not resend it automatically."
            } else {
              "The request ended before it was submitted."
            }
            val displayMessage =
              if (askImageRequest != null) {
                AskImageFailure.ExecutionFailed(
                  message,
                  retryable = !requestSubmitted,
                ).toUserMessage()
              } else {
                message
              }
            addMessage(identity, ChatMessageError(displayMessage))
            persistCurrentSession(identity, currentTaskId)
            onError(displayMessage)
          }
        }
      } catch (cancelled: CancellationException) {
        val outcome = if (requestSubmitted) CloudTurnOutcome.UNCERTAIN else CloudTurnOutcome.FAILED
        askImageTurnLifecycle?.cancel()
        if (terminalGate.complete(outcome)) {
          withContext(NonCancellable) {
            onTerminal(outcome)
            if (getLastMessage(identity)?.type == ChatMessageType.LOADING) {
              removeLastMessage(identity)
            }
            setInProgress(false)
            setPreparing(false)
            val message = if (requestSubmitted) {
              "The request may have reached the provider before it was stopped."
            } else {
              "The request was stopped before submission."
            }
            val displayMessage =
              if (askImageRequest != null) AskImageFailure.Cancelled.toUserMessage(message)
              else message
            addMessage(identity, ChatMessageError(displayMessage))
            persistCurrentSession(identity, currentTaskId)
            onError(displayMessage)
          }
        }
        throw cancelled
      } catch (error: Exception) {
        val outcome = if (requestSubmitted) CloudTurnOutcome.UNCERTAIN else CloudTurnOutcome.FAILED
        askImageTurnLifecycle?.fail()
        if (terminalGate.complete(outcome)) {
          onTerminal(outcome)
          setInProgress(false)
          setPreparing(false)
          if (getLastMessage(identity)?.type == ChatMessageType.LOADING) {
            removeLastMessage(identity)
          }
          val errorMessage = error.message ?: error.javaClass.simpleName
          val displayMessage =
            if (askImageRequest != null) {
              val uncertain =
                askImageTurnLifecycle?.snapshot() == AskImageTurnLifecycle.Phase.UNCERTAIN
              AskImageFailure.ExecutionFailed(
                if (uncertain) {
                  "The image request may have reached the provider, but its final result is unknown. " +
                    "Gallery will not resend it automatically. $errorMessage"
                } else errorMessage,
                retryable = false,
              ).toUserMessage()
            } else {
              errorMessage
            }
          addMessage(identity, ChatMessageError(displayMessage))
          persistCurrentSession(identity, currentTaskId)
          onError(displayMessage)
        } else {
          setInProgress(false)
          setPreparing(false)
        }
      }
    }
  }

  /** Stops a cloud turn and persists any completed native tool evidence and provider transcript. */
  fun stopCloudResponse(selection: ChatModelSelection.Cloud) {
    val identity = selection.identity
    setInProgress(false)
    setPreparing(false)
    runtimeExecutor.interrupt()
    val sessionIdToPersist = currentSessionId
    val taskIdToPersist = currentTaskId
    viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
      persistCurrentSession(identity, taskIdToPersist, sessionIdToPersist)
    }
  }

  /**
   * Loads the system prompt for the given [task] from the repository.
   *
   * @param task The task to load the system prompt for.
   */
  fun loadSystemPrompt(task: Task) {
    currentTaskId = task.id
    loadAutoCompact(task.id)
    viewModelScope.launch {
      val effectivePrompt =
        SystemPromptHelper.getEffectiveSystemPrompt(systemPromptRepository, task)
      _uiSystemPrompt.value = effectivePrompt
    }
  }

  /**
   * Applies a system prompt change to the given [task] and [model].
   *
   * This method updates the UI system prompt, saves the new prompt to the repository, and resets
   * the session with the new prompt.
   *
   * @param task The task to apply the system prompt change to.
   * @param model The model to apply the system prompt change to.
   * @param newPrompt The new system prompt to apply.
   * @param systemPromptUpdatedMessage The message to add to the chat after the system prompt is
   *   updated.
   */
  fun applySystemPromptChange(
    task: Task,
    model: Model,
    newPrompt: String,
    systemPromptUpdatedMessage: String,
  ) {
    _uiSystemPrompt.value = newPrompt
    viewModelScope.launch {
      systemPromptRepository?.updateSystemPrompt(task.id, newPrompt)
      resetSession(
        task = task,
        model = model,
        systemInstruction = newPrompt,
        supportImage = model.supportImage,
        supportAudio = model.supportAudio,
        onDone = { addMessage(model, ChatMessageInfo(content = systemPromptUpdatedMessage)) },
      )
    }
  }

  open fun generateResponse(
    model: Model,
    input: String,
    images: List<Bitmap> = listOf(),
    audioMessages: List<ChatMessageAudioClip> = listOf(),
    files: List<ChatMessageFile> = listOf(),
    onFirstToken: (Model) -> Unit = {},
    onDone: () -> Unit = {},
    onError: (String) -> Unit,
    allowThinking: Boolean = false,
  ) {
    observeLiveMetrics(model)
    val accelerator = model.currentAccelerator?.name ?: ""
    val askImageRequest =
      if (currentTaskId == BuiltInTaskId.LLM_ASK_IMAGE) {
        val normalizedImages =
          try {
            normalizeLocalAskImageBitmaps(images)
          } catch (error: IllegalArgumentException) {
            onError(
              AskImageFailure.InvalidAttachment(
                error.message ?: "The selected image cannot be used by Ask Image.",
              ).toUserMessage(),
            )
            return
          }
        try {
          AskImageConversationRequest(
            identity =
              AskImageSessionIdentity(
                backend = AskImageBackend.LOCAL,
                providerId = null,
                modelId = model.modelId.ifBlank { model.name },
                sessionId = currentSessionId,
              ),
            operation = AskImageOperation.UNDERSTANDING,
            systemInstruction = _uiSystemPrompt.value.ifEmpty { null },
            history =
              uiState.value.messagesByModel[model.name]
                .orEmpty()
                .dropLast(
                  (if (images.isNotEmpty()) 1 else 0) +
                    (if (input.isNotEmpty()) 1 else 0),
                )
                .mapNotNull { message ->
                  val role =
                    if (message.side == ChatSide.USER) AskImageMessageRole.USER
                    else AskImageMessageRole.ASSISTANT
                  when (message) {
                    is ChatMessageText ->
                      message.content.takeIf(String::isNotBlank)?.let {
                        AskImageMessage(role = role, text = it)
                      }
                    is ChatMessageImage ->
                      normalizeLocalAskImageBitmaps(message.bitmaps)
                        .takeIf { it.isNotEmpty() }
                        ?.let { AskImageMessage(role = role, images = it) }
                    else -> null
                  }
                },
            prompt = input,
            images = normalizedImages,
          )
        } catch (error: IllegalArgumentException) {
          onError(
            AskImageFailure.InvalidRequest(
              error.message ?: "The Local Ask Image request is invalid.",
            ).toUserMessage(),
          )
          return
        }
      } else {
        null
      }
    if (askImageRequest != null && (audioMessages.isNotEmpty() || files.isNotEmpty())) {
      onError(
        AskImageFailure.InvalidAttachment(
          "Ask Image accepts image attachments only.",
        ).toUserMessage(),
      )
      return
    }
    if (askImageRequest != null && !isLocalAskImageSessionActive(askImageRequest.identity)) {
      onError(
        AskImageFailure.InvalidRequest(
          "The active Local Ask Image session does not match this request. " +
            "Reinitialize the session before sending.",
        ).toUserMessage(),
      )
      return
    }
    viewModelScope.launch(Dispatchers.Default) {
      setInProgress(true)
      setPreparing(true)
      // Snapshot the conversation boundary before adding this turn's loading/progress messages.
      // A prior assistant response must never satisfy the current Ask Image turn's completion.
      val askImageMessageCountAtStart = if (askImageRequest != null) {
        uiState.value.messagesByModel[model.name]?.size ?: 0
      } else {
        0
      }

      if (sessionStoppedByModel[model.name] == true) {
        sessionStoppedByModel[model.name] = false
        // The current turn's image, file, and text messages are already in the UI, but their
        // attachments are sent with this request rather than seeded into the rebuilt history.
        val currentTurnMessageCount =
          files.size +
            (if (input.isNotEmpty()) 1 else 0) +
            (if (askImageRequest != null && images.isNotEmpty()) 1 else 0)
        val seedMessages =
          (uiState.value.messagesByModel[model.name] ?: emptyList())
            .filter {
              it is ChatMessageText ||
                it is ChatMessageFile ||
                (askImageRequest != null && it is ChatMessageImage)
            }
            .dropLast(currentTurnMessageCount)
        val initialMessages =
          seedMessages.mapNotNull { message ->
            if (askImageRequest != null && message is ChatMessageImage) {
              message.toAskImageLitertMessage()
            } else {
              convertToLitertMessage(message)
            }
          }
        val promptComponentSizes = promptComponentSizesForMessages(seedMessages)
        val config =
          AgentRuntimeConfig(
            model = model,
            taskId = currentTaskId,
            supportImage = model.supportImage,
            supportAudio = model.supportAudio,
            systemInstruction = _uiSystemPrompt.value.ifEmpty { null },
            initialMessages = initialMessages,
            promptComponentSizes = promptComponentSizes,
          )
        runtimeExecutor.resetSession(config = config)
        if (initialMessages.isNotEmpty()) {
          // The stopped turn was never persisted, so persist the in-memory history first. Runs
          // before the loading message is added so that a compaction divider does not follow it.
          persistCurrentSession(model = model, taskId = currentTaskId)
          compactSeededHistoryIfNeeded(model = model, taskId = currentTaskId)
        }
      }

      // Loading.
      addMessage(model = model, message = ChatMessageLoading(accelerator = accelerator))

      val attachments = mutableListOf<Attachment>()
      val requestImages =
        askImageRequest?.images?.map { (it as AskImageImageInput.LocalBitmap).bitmap } ?: images
      for (image in requestImages) {
        attachments.add(Attachment.ImageBitmap(image))
      }
      for (audioMessage in audioMessages) {
        attachments.add(Attachment.AudioBytes(audioMessage.genByteArrayForWav()))
      }

      val fileAttachmentsContext =
        files.joinToString("\n\n") { file -> formatAttachedFilePrompt(file.name, file.content) }
      val finalQuery =
        when {
          fileAttachmentsContext.isNotEmpty() && input.isNotBlank() ->
            "$input\n\n$fileAttachmentsContext"
          fileAttachmentsContext.isNotEmpty() -> fileAttachmentsContext
          else -> input
        }

      val enableThinking =
        allowThinking &&
          model.getBooleanConfigValue(key = ConfigKeys.ENABLE_THINKING, defaultValue = false)
      val extraContext = if (enableThinking) mapOf("enable_thinking" to "true") else emptyMap()
      val metadata =
        buildMap<String, Any> {
          put(AgentRequest.SESSION_ID, currentSessionId)
          askImageRequest?.let { askImage ->
            put(AgentRequest.ASK_IMAGE_BACKEND, askImage.identity.backend.name)
            put(AgentRequest.ASK_IMAGE_PROVIDER, "")
            put(AgentRequest.ASK_IMAGE_MODEL, askImage.identity.modelId)
            put(AgentRequest.ASK_IMAGE_SESSION, askImage.identity.sessionId)
            put(AgentRequest.ASK_IMAGE_OPERATION, askImage.operation.name)
          }
          if (extraContext.isNotEmpty()) {
            put(AgentRequest.LITERTLM_EXTRA_CONTEXT, extraContext)
          }
        }

      val request = AgentRequest(query = finalQuery, attachments = attachments, metadata = metadata)

      val executionContext = AgentExecutionContext()

      var firstRun = true
      var terminalEventReceived = false
      val askImageTurnLifecycle = askImageRequest?.let { AskImageTurnLifecycle() }
      val start = System.currentTimeMillis()

      // Handing the request to the Local runtime is the submission boundary. Unlike Cloud,
      // Local execution does not emit a provider RequestSubmitted event.
      askImageTurnLifecycle?.markSubmitted()
      // Run inference.
      runtimeExecutor.executeStream(context = executionContext, request = request).collect { event
        ->
        when (event) {
          is AgentEvent.LoopInitiated -> {}
          AgentEvent.RequestSubmitted -> {
            askImageTurnLifecycle?.markSubmitted()
          }
          is AgentEvent.CloudMetrics -> {
            _cloudInferenceMetrics.value = event.metrics
          }
          is AgentEvent.ToolResult -> {
            if (getLastMessage(model = model)?.type == ChatMessageType.LOADING) {
              removeLastMessage(model = model)
            }
            addMessage(model = model, message = ChatMessageToolResult(event.result))
            // Persist authoritative evidence immediately, before optional model commentary or the
            // rest of the turn can fail/cancel. Terminal/error/cancellation paths still save the
            // complete final snapshot; this intermediate write narrows the evidence-loss window.
            withContext(NonCancellable) {
              persistCurrentSession(model = model, taskId = currentTaskId)
            }
          }
          is AgentEvent.StreamToken -> {
            val lastMessage = getLastMessage(model = model)
            val wasLoading = lastMessage?.type == ChatMessageType.LOADING
            // Remove the last message if it is a "loading" message.
            // This will only be done once.
            if (wasLoading) {
              removeLastMessage(model = model)
            }

            val thinkingText = event.thinking
            val isThinking = !thinkingText.isNullOrEmpty()
            var currentLastMessage = getLastMessage(model = model)

            // If thinking is enabled, add a thinking message.
            if (isThinking) {
              if (currentLastMessage?.type != ChatMessageType.THINKING) {
                addMessage(
                  model = model,
                  message =
                    ChatMessageThinking(
                      content = "",
                      inProgress = true,
                      side = ChatSide.AGENT,
                      accelerator = accelerator,
                      hideSenderLabel =
                        currentLastMessage?.type == ChatMessageType.COLLAPSABLE_PROGRESS_PANEL,
                    ),
                )
              }
              updateLastThinkingMessageContentIncrementally(
                model = model,
                partialContent = thinkingText,
              )
            } else {
              if (currentLastMessage?.type == ChatMessageType.THINKING) {
                val thinkingMsg = currentLastMessage as ChatMessageThinking
                if (thinkingMsg.inProgress) {
                  replaceLastMessage(
                    model = model,
                    message =
                      ChatMessageThinking(
                        content = thinkingMsg.content,
                        inProgress = false,
                        side = thinkingMsg.side,
                        accelerator = thinkingMsg.accelerator,
                        hideSenderLabel = thinkingMsg.hideSenderLabel,
                      ),
                    type = ChatMessageType.THINKING,
                  )
                }
              }
              currentLastMessage = getLastMessage(model = model)
              if (
                currentLastMessage?.type != ChatMessageType.TEXT ||
                  currentLastMessage.side != ChatSide.AGENT
              ) {
                // Add an empty message that will receive streaming results.
                addMessage(
                  model = model,
                  message =
                    ChatMessageText(
                      content = "",
                      side = ChatSide.AGENT,
                      accelerator = accelerator,
                      hideSenderLabel =
                        currentLastMessage?.type == ChatMessageType.COLLAPSABLE_PROGRESS_PANEL ||
                          currentLastMessage?.type == ChatMessageType.THINKING,
                    ),
                )
              }

              // Incrementally update the streamed partial results.
              val latencyMs: Long = if (event.done) System.currentTimeMillis() - start else -1
              if (event.token.isNotEmpty() || wasLoading || event.done) {
                updateLastTextMessageContentIncrementally(
                  model = model,
                  partialContent = event.token,
                  latencyMs = latencyMs.toFloat(),
                )
              }
            }

            if (firstRun) {
              firstRun = false
              setPreparing(false)
              onFirstToken(model)
            }
          }
          is AgentEvent.LoopTerminated -> {
            if (askImageTurnLifecycle?.isTerminal() == true) return@collect
            terminalEventReceived = true
            if (firstRun) {
              firstRun = false
              setPreparing(false)
              onFirstToken(model)
            }
            if (getLastMessage(model = model)?.type == ChatMessageType.LOADING) {
              removeLastMessage(model = model)
            }
            val finalLastMessage = getLastMessage(model = model)
            if (finalLastMessage?.type == ChatMessageType.THINKING) {
              val thinkingMsg = finalLastMessage as ChatMessageThinking
              if (thinkingMsg.inProgress) {
                replaceLastMessage(
                  model = model,
                  message =
                    ChatMessageThinking(
                      content = thinkingMsg.content,
                      inProgress = false,
                      side = thinkingMsg.side,
                      accelerator = thinkingMsg.accelerator,
                      hideSenderLabel = thinkingMsg.hideSenderLabel,
                    ),
                  type = ChatMessageType.THINKING,
                )
              }
            }
            val normalizedAskImageResponse =
              askImageRequest?.let { AskImageConversationResponse.fromText(event.finalResponse) }
            val hasVisibleAssistantResponse = if (askImageRequest != null) {
              (uiState.value.messagesByModel[model.name] ?: emptyList())
                .drop(askImageMessageCountAtStart)
                .any { message ->
                  message is ChatMessageText &&
                    message.side == ChatSide.AGENT &&
                    message.content.isNotBlank()
                }
            } else {
              getLastMessage(model = model)?.let {
                it is ChatMessageText && it.side == ChatSide.AGENT && it.content.isNotBlank()
              } == true
            }
            if (
              askImageRequest != null &&
                normalizedAskImageResponse == null &&
                !hasVisibleAssistantResponse
            ) {
              askImageTurnLifecycle?.rejectResponse()
              val errorMessage =
                AskImageFailure.ExecutionFailed(
                  "The selected model completed without returning a usable response.",
                  retryable = false,
                ).toUserMessage()
              addMessage(model = model, message = ChatMessageError(errorMessage))
              setPreparing(false)
              setInProgress(false)
              persistCurrentSession(model = model, taskId = currentTaskId)
              onError(errorMessage)
              return@collect
            }
            if (askImageTurnLifecycle != null && !askImageTurnLifecycle.complete()) {
              return@collect
            }
            if (
              normalizedAskImageResponse != null &&
                !hasVisibleAssistantResponse
            ) {
              addMessage(
                model = model,
                message =
                  ChatMessageText(
                    content = normalizedAskImageResponse.text,
                    side = ChatSide.AGENT,
                    accelerator = accelerator,
                  ),
              )
            }
            setPreparing(false)
            try {
              persistCurrentSession(model = model, taskId = currentTaskId)
              val isLimitReached = llmSessionManager.isTokenLimitReached(currentSessionId, model)
              if (
                isLimitReached &&
                  isAutoCompactEnabled(currentTaskId) &&
                  Config.isContextCompactEnabled()
              ) {
                executeCompactContext(
                  model = model,
                  taskId = currentTaskId,
                  triggerType = ContextCompactionTriggerType.AUTO,
                )
              } else if (isLimitReached) {
                setContextCompactionStatus(model, ContextCompactionStatus.TOKEN_LIMIT_REACHED)
              }
            } finally {
              setInProgress(false)
            }
            // Agent chat appends diagnostics after its generated artifacts and progress
            // completion callback so the panel remains at the end of the assistant post.
            onDone()
          }
          is AgentEvent.Error -> {
            if (askImageTurnLifecycle != null && !askImageTurnLifecycle.fail()) {
              return@collect
            }
            terminalEventReceived = true
            val errorMessage =
              if (askImageRequest != null) {
                val uncertain =
                  askImageTurnLifecycle?.snapshot() == AskImageTurnLifecycle.Phase.UNCERTAIN
                AskImageFailure.ExecutionFailed(
                  if (uncertain) {
                    "The image request may have reached the model, but no final result was received. " +
                      "Gallery will not resend it automatically. ${event.errorMessage}"
                  } else event.errorMessage,
                  retryable = false,
                ).toUserMessage()
              } else {
                event.errorMessage
              }
            Log.e(TAG, "Error occurred while running inference: $errorMessage")
            if (getContextCompactionStatus(model) == ContextCompactionStatus.COMPACTING) {
              setContextCompactionStatus(model, ContextCompactionStatus.IDLE)
            }
            setInProgress(false)
            setPreparing(false)
            AgentExecutionDiagnosticsUi.appendIfAvailable(this@LlmChatViewModelBase, model)
            // Tool evidence is durable even when the model fails after execution.
            persistCurrentSession(model = model, taskId = currentTaskId)
            onError(errorMessage)
          }
          is AgentEvent.LoopCancelled -> {
            if (askImageTurnLifecycle != null && !askImageTurnLifecycle.cancel()) {
              return@collect
            }
            terminalEventReceived = true
            if (getContextCompactionStatus(model) == ContextCompactionStatus.COMPACTING) {
              setContextCompactionStatus(model, ContextCompactionStatus.IDLE)
            }
            setInProgress(false)
            setPreparing(false)
            AgentExecutionDiagnosticsUi.appendIfAvailable(this@LlmChatViewModelBase, model)
            // Preserve completed tool results when the model turn is cancelled afterwards.
            if (askImageRequest != null) {
              addMessage(
                model = model,
                message =
                  ChatMessageError(
                    AskImageFailure.Cancelled.toUserMessage(
                      if (
                        askImageTurnLifecycle?.snapshot() == AskImageTurnLifecycle.Phase.UNCERTAIN
                      ) {
                        "The image request may have reached the model before it was stopped. " +
                          "Gallery will not resend it automatically."
                      } else {
                        "The request was stopped before submission."
                      },
                    ),
                  ),
              )
            }
            persistCurrentSession(model = model, taskId = currentTaskId)
          }
        }
      }
      if (askImageRequest != null && !terminalEventReceived) {
        askImageTurnLifecycle?.fail()
        val errorMessage =
          AskImageFailure.ExecutionFailed(
            if (askImageTurnLifecycle?.snapshot() == AskImageTurnLifecycle.Phase.UNCERTAIN) {
              "The image request may have completed, but Gallery did not receive " +
                "its final result. " +
                "It was not automatically resent; review the conversation before trying again."
            } else {
              "The request ended before submission and did not return a final response."
            },
            retryable = false,
          ).toUserMessage()
        addMessage(model = model, message = ChatMessageError(errorMessage))
        setPreparing(false)
        setInProgress(false)
        persistCurrentSession(model = model, taskId = currentTaskId)
        onError(errorMessage)
      }
    }
  }

  fun stopResponse(model: Model) {
    Log.d(TAG, "Stopping response for model ${model.name}...")
    cancelCompaction()
    if (getContextCompactionStatus(model) == ContextCompactionStatus.COMPACTING) {
      setContextCompactionStatus(model, ContextCompactionStatus.IDLE)
    }
    if (getLastMessage(model = model) is ChatMessageLoading) {
      removeLastMessage(model = model)
    }
    sessionStoppedByModel[model.name] = true
    setInProgress(false)
    val sessionIdToPersist = currentSessionId
    val taskIdToPersist = currentTaskId
    // Snapshot completed tool evidence before interrupting the model turn.
    viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
      persistCurrentSession(
        model = model,
        taskId = taskIdToPersist,
        sessionId = sessionIdToPersist,
      )
    }
    runtimeExecutor.interrupt()
    Log.d(TAG, "Done stopping response")
  }

  open fun resetSession(
    task: Task,
    model: Model,
    systemInstruction: String? = null,
    actionChannel: SendChannel<ToolAction>? = null,
    supportImage: Boolean = false,
    supportAudio: Boolean = false,
    onDone: () -> Unit = {},
    enableConversationConstrainedDecoding: Boolean = false,
    initialMessages: List<Message> = listOf(),
    promptComponentSizes: List<AgentPromptComponentSize> = emptyList(),
    clearHistory: Boolean = true,
  ) {
    currentTaskId = task.id
    loadAutoCompact(task.id)
    sessionTransitionJob?.cancel()
    sessionTransitionJob =
      viewModelScope.launch(Dispatchers.Default) {
        executeResetSession(
          task = task,
          model = model,
          systemInstruction = systemInstruction,
          actionChannel = actionChannel,
          supportImage = supportImage,
          supportAudio = supportAudio,
          onDone = onDone,
          enableConversationConstrainedDecoding = enableConversationConstrainedDecoding,
          initialMessages = initialMessages,
          promptComponentSizes = promptComponentSizes,
          clearHistory = clearHistory,
        )
      }
  }

  private suspend fun executeResetSession(
    task: Task,
    model: Model,
    systemInstruction: String? = null,
    actionChannel: SendChannel<ToolAction>? = null,
    supportImage: Boolean = false,
    supportAudio: Boolean = false,
    onDone: () -> Unit = {},
    enableConversationConstrainedDecoding: Boolean = false,
    initialMessages: List<Message> = listOf(),
    promptComponentSizes: List<AgentPromptComponentSize> = emptyList(),
    clearHistory: Boolean = true,
  ) {
    setIsResettingSession(true)
    try {
      if (clearHistory) {
        currentSessionId = generateSessionId()
        clearAllMessages(model = model)
      }
      stopResponse(model = model)
      sessionStoppedByModel[model.name] = false

      val config =
        AgentRuntimeConfig(
          sessionId = currentSessionId,
          model = model,
          taskId = task.id,
          actionChannel = actionChannel,
          supportImage = supportImage,
          supportAudio = supportAudio,
          enableConversationConstrainedDecoding = enableConversationConstrainedDecoding,
          systemInstruction = systemInstruction,
          initialMessages = initialMessages,
          promptComponentSizes = promptComponentSizes,
        )
      runtimeExecutor.resetSession(config = config)
      if (!clearHistory && initialMessages.isNotEmpty()) {
        // The seeded history comes from the persisted session (e.g. a restored session), so it is
        // not persisted again here; that would only bump the session's timestamp.
        compactSeededHistoryIfNeeded(model = model, taskId = task.id)
      }

      setIsResettingSession(false)
      onDone()
    } catch (e: CancellationException) {
      withContext(NonCancellable) { onAskImageSessionTransitionAborted() }
      throw e
    } catch (e: Exception) {
      withContext(NonCancellable) { onAskImageSessionTransitionAborted() }
      Log.e(TAG, "Failed to reset session: ${e.message}", e)
      setIsResettingSession(false)
    }
  }

  /**
   * Truncates the history that the conversation of [model] was just reset with if it no longer fits
   * the context window, appending the context compressed divider if it does.
   *
   * The reset conversation is only prefilled with its history together with the next turn, so the
   * compactor estimates the token usage from the persisted session; any history that is not
   * persisted yet must be persisted before calling this.
   */
  private suspend fun compactSeededHistoryIfNeeded(model: Model, taskId: String) {
    executeCompactContext(
      model = model,
      taskId = taskId,
      triggerType = ContextCompactionTriggerType.AUTO,
      source = ContextCompactionSource.CHAT_HISTORY,
    )
  }

  /**
   * Restores a saved chat session from persistent storage into the UI state and model runtime.
   *
   * @param session The protobuf representation of the session to restore.
   * @param task The task associated with this session.
   * @param model The active model to restore into.
   * @param systemInstruction Optional system instruction prompt to apply.
   * @param supportImage Whether image input is supported.
   * @param supportAudio Whether audio input is supported.
   * @param onDone Callback invoked when restoration is complete.
   */
  open fun restoreSession(
    session: ChatSessionProto,
    task: Task,
    model: Model,
    systemInstruction: String? = null,
    supportImage: Boolean = false,
    supportAudio: Boolean = false,
    onDone: () -> Unit = {},
  ) {
    currentTaskId = task.id
    loadAutoCompact(task.id)
    sessionTransitionJob?.cancel()
    sessionTransitionJob =
      viewModelScope.launch(Dispatchers.Default) {
        setIsResettingSession(true)
        stopResponse(model = model)

        try {
          val messages = ChatMessageMapper.deserializeProtoMessages(session.messagesList)
          ensureActive()

          currentSessionId = session.sessionId
          setRestoredMessages(model = model, messages = messages)

          val litertMessages =
            messages.mapNotNull { message ->
              if (task.id == BuiltInTaskId.LLM_ASK_IMAGE && message is ChatMessageImage) {
                message.toAskImageLitertMessage()
              } else {
                convertToLitertMessage(message)
              }
            }
          executeResetSession(
            task = task,
            model = model,
            systemInstruction = systemInstruction ?: _uiSystemPrompt.value.ifEmpty { null },
            supportImage = supportImage,
            supportAudio = supportAudio,
            initialMessages = litertMessages,
            promptComponentSizes = promptComponentSizesForMessages(messages),
            clearHistory = false,
            onDone = onDone,
          )
        } catch (e: CancellationException) {
          withContext(NonCancellable) { onAskImageSessionTransitionAborted() }
          throw e
        } catch (e: Exception) {
          withContext(NonCancellable) { onAskImageSessionTransitionAborted() }
          Log.e(TAG, "Failed to restore session: ${e.message}", e)
          setIsResettingSession(false)
        }
      }
  }

  /**
   * Starts a new empty chat session, resetting both UI state and model runtime.
   *
   * @param task The task associated with the new session.
   * @param model The active model for the new session.
   * @param systemInstruction Optional system instruction prompt to apply.
   * @param supportImage Whether image input is supported.
   * @param supportAudio Whether audio input is supported.
   * @param onDone Callback invoked when creation is complete.
   */
  open fun startNewSession(
    task: Task,
    model: Model,
    systemInstruction: String? = null,
    supportImage: Boolean = false,
    supportAudio: Boolean = false,
    onDone: () -> Unit = {},
  ) {
    currentTaskId = task.id
    resetSession(
      task = task,
      model = model,
      systemInstruction = systemInstruction ?: _uiSystemPrompt.value.ifEmpty { null },
      supportImage = supportImage,
      supportAudio = supportAudio,
      initialMessages = emptyList(),
      clearHistory = true,
      onDone = onDone,
    )
  }

  fun runAgain(
    model: Model,
    message: ChatMessageText,
    onError: (String) -> Unit,
    allowThinking: Boolean = false,
  ) {
    viewModelScope.launch(Dispatchers.Default) {
      // Wait for model to be initialized.
      if (model.instance == null) {
        try {
          model.awaitInitialization()
        } catch (e: Exception) {
          onError("Model initialization failed: ${e.message}")
          return@launch
        }
      }
      if (model.instance == null) {
        onError("Model not initialized.")
        return@launch
      }

      // Clone the clicked message and add it.
      addMessage(model = model, message = message.clone())

      // Run inference.
      generateResponse(
        model = model,
        input = message.content,
        onError = onError,
        allowThinking = allowThinking,
      )
    }
  }

  fun handleError(
    context: Context,
    task: Task,
    model: Model,
    modelManagerViewModel: ModelManagerViewModel,
    errorMessage: String,
  ) {
    // Remove the "loading" message.
    if (getLastMessage(model = model) is ChatMessageLoading) {
      removeLastMessage(model = model)
    }

    // Show error message.
    addMessage(model = model, message = ChatMessageError(content = errorMessage))

    // Clean up and re-initialize.
    viewModelScope.launch(Dispatchers.Default) {
      modelManagerViewModel.cleanupModel(
        context = context,
        task = task,
        model = model,
        onDone = {
          modelManagerViewModel.initializeModel(
            context = context,
            task = task,
            model = model,
            onDone = {
              // Add a warning message for re-initializing the session.
              addMessage(
                model = model,
                message = ChatMessageWarning(content = "Session re-initialized"),
              )
            },
            onError = {
              addMessage(
                model = model,
                message =
                  ChatMessageError(
                    content = "Failed to re-initialize session, please restart the app"
                  ),
              )
            },
          )
        },
      )
    }
  }
}

@HiltViewModel
class CloudStandardChatViewModel @Inject constructor(
  systemPromptRepository: SystemPromptRepository,
  @CloudChatExecutor runtimeExecutor: AgentRuntimeExecutor,
  llmSessionManager: LlmSessionManager,
  dataStoreRepository: DataStoreRepository,
) : LlmChatViewModelBase(
  systemPromptRepository = systemPromptRepository,
  runtimeExecutor = runtimeExecutor,
  llmSessionManager = llmSessionManager,
  dataStoreRepository = dataStoreRepository,
)

@HiltViewModel
open class LlmChatViewModel
@Inject
constructor(
  systemPromptRepository: SystemPromptRepository,
  @AiChatExecutor runtimeExecutor: AgentRuntimeExecutor,
  llmSessionManager: LlmSessionManager,
  dataStoreRepository: DataStoreRepository? = null,
  @IoDispatcher ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) :
LlmChatViewModelBase(systemPromptRepository, null, runtimeExecutor,
llmSessionManager, dataStoreRepository, ioDispatcher)

@HiltViewModel
class LlmAskImageViewModel
@Inject
constructor(
  systemPromptRepository: SystemPromptRepository,
  @AiChatExecutor runtimeExecutor: AgentRuntimeExecutor,
  llmSessionManager: LlmSessionManager,
  dataStoreRepository: DataStoreRepository? = null,
  @IoDispatcher ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) :
LlmChatViewModelBase(systemPromptRepository, null, runtimeExecutor,
llmSessionManager, dataStoreRepository, ioDispatcher) {
  private val askImageSessionLifecycle = AskImageSessionLifecycle()

  override fun isLocalAskImageSessionActive(identity: AskImageSessionIdentity): Boolean {
    val snapshot = askImageSessionLifecycle.snapshot()
    return snapshot.phase == AskImageSessionLifecycle.Phase.ACTIVE && snapshot.identity == identity
  }

  override suspend fun onAskImageSessionTransitionAborted() {
    runtimeExecutor.awaitIdle()
    completePreviousSessionRetirement()
  }

  @Synchronized
  private fun requestPreviousSessionRetirement() {
    val snapshot = askImageSessionLifecycle.snapshot()
    if (snapshot.phase == AskImageSessionLifecycle.Phase.ACTIVE) {
      snapshot.identity?.let(askImageSessionLifecycle::requestCancellation)
    }
  }

  @Synchronized
  private fun completePreviousSessionRetirement() {
    val snapshot = askImageSessionLifecycle.snapshot()
    if (snapshot.phase == AskImageSessionLifecycle.Phase.CANCELLING) {
      val previousIdentity = checkNotNull(snapshot.identity)
      askImageSessionLifecycle.completeCancellation(previousIdentity)
    }
  }

  @Synchronized
  private fun completeSessionTransition(model: Model, onDone: () -> Unit) {
    completePreviousSessionRetirement()
    check(askImageSessionLifecycle.snapshot().phase == AskImageSessionLifecycle.Phase.IDLE) {
      "Ask Image cannot activate a new Local session before the previous session is retired."
    }
    askImageSessionLifecycle.start(
      AskImageSessionIdentity(
        backend = AskImageBackend.LOCAL,
        providerId = null,
        modelId = model.modelId.ifBlank { model.name },
        sessionId = currentSessionId,
      ),
    )
    onDone()
  }

  override fun resetSession(
    task: Task,
    model: Model,
    systemInstruction: String?,
    actionChannel: SendChannel<ToolAction>?,
    supportImage: Boolean,
    supportAudio: Boolean,
    onDone: () -> Unit,
    enableConversationConstrainedDecoding: Boolean,
    initialMessages: List<Message>,
    promptComponentSizes: List<AgentPromptComponentSize>,
    clearHistory: Boolean,
  ) {
    requestPreviousSessionRetirement()
    super.resetSession(
      task = task,
      model = model,
      systemInstruction = systemInstruction,
      actionChannel = actionChannel,
      supportImage = supportImage,
      supportAudio = supportAudio,
      onDone = { completeSessionTransition(model, onDone) },
      enableConversationConstrainedDecoding = enableConversationConstrainedDecoding,
      initialMessages = initialMessages,
      promptComponentSizes = promptComponentSizes,
      clearHistory = clearHistory,
    )
  }

  override fun restoreSession(
    session: ChatSessionProto,
    task: Task,
    model: Model,
    systemInstruction: String?,
    supportImage: Boolean,
    supportAudio: Boolean,
    onDone: () -> Unit,
  ) {
    requestPreviousSessionRetirement()
    super.restoreSession(
      session = session,
      task = task,
      model = model,
      systemInstruction = systemInstruction,
      supportImage = supportImage,
      supportAudio = supportAudio,
      onDone = { completeSessionTransition(model, onDone) },
    )
  }
}

@HiltViewModel
class LlmAskAudioViewModel
@Inject
constructor(
  systemPromptRepository: SystemPromptRepository,
  @AiChatExecutor runtimeExecutor: AgentRuntimeExecutor,
  llmSessionManager: LlmSessionManager,
  dataStoreRepository: DataStoreRepository? = null,
  @IoDispatcher ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) :
LlmChatViewModelBase(systemPromptRepository, null, runtimeExecutor,
llmSessionManager, dataStoreRepository, ioDispatcher)
