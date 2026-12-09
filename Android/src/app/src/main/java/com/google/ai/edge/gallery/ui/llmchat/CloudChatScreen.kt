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

package com.google.ai.edge.gallery.ui.llmchat

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Button
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Icon
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.google.ai.edge.gallery.customtasks.agentchat.AgentTools
import com.google.ai.edge.gallery.customtasks.agentchat.SkillManagerViewModel
import com.google.ai.edge.gallery.customtasks.agentchat.SkillManagerBottomSheet
import com.google.ai.edge.gallery.customtasks.agentchat.getTryOutChips
import com.google.ai.edge.gallery.customtasks.agentchat.decodeBase64ToBitmap
import com.google.ai.edge.gallery.customtasks.agentchat.getEffectiveBaseSystemPrompt
import com.google.ai.edge.gallery.agent.PromptExpander
import com.google.ai.edge.gallery.agent.CloudAgentSessionConfiguration
import com.google.ai.edge.gallery.agent.CloudAgentMcpToolSelection
import com.google.ai.edge.gallery.agent.toDomain
import com.google.ai.edge.gallery.customtasks.agentchat.McpManagerViewModel
import com.google.ai.edge.gallery.customtasks.agentchat.McpManagerBottomSheet
import com.google.ai.edge.gallery.customtasks.agentchat.CloudAgentApprovalHost
import com.google.ai.edge.gallery.ui.modelmanager.ModelManagerViewModel
import com.google.ai.edge.gallery.ui.common.chat.NativeCommandSuggestions
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import com.google.ai.edge.gallery.R
import com.google.ai.edge.gallery.data.Task
import com.google.ai.edge.gallery.agent.Attachment
import com.google.ai.edge.gallery.data.ConfigKeys
import com.google.ai.edge.gallery.data.DropdownConfig
import com.google.ai.edge.gallery.data.NumberSliderConfig
import com.google.ai.edge.gallery.data.ValueType
import com.google.ai.edge.gallery.ui.common.ConfigDialog
import com.google.ai.edge.gallery.data.BuiltInTaskId
import com.google.ai.edge.gallery.data.cloud.ChatModelSelection
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.identity
import com.google.ai.edge.gallery.data.cloud.restoreCloudModelSettings
import com.google.ai.edge.gallery.proto.ChatSessionProto
import com.google.ai.edge.gallery.ui.common.chat.ChatHistorySideSheetContent
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageText
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageImage
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageFile
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageWebView
import com.google.ai.edge.gallery.ui.common.chat.ChatSide
import com.google.ai.edge.gallery.ui.common.chat.SharedChatMessageBody
import com.google.ai.edge.gallery.ui.common.chat.SharedChatTimeline
import com.google.ai.edge.gallery.ui.common.chat.SharedChatScreenShell
import com.google.ai.edge.gallery.ui.common.chat.SharedChatTopBar
import com.google.ai.edge.gallery.ui.common.chat.SharedChatEmptyState
import com.google.ai.edge.gallery.ui.common.chat.SharedChatErrorState
import com.google.ai.edge.gallery.ui.common.chat.SharedChatLoadingState
import com.google.ai.edge.gallery.ui.common.chat.SharedChatMessageHeader
import com.google.ai.edge.gallery.ui.common.chat.SharedChatMessageBubble
import com.google.ai.edge.gallery.data.cloud.attachmentMimeTypes
import com.google.ai.edge.gallery.data.cloud.CloudThinkingLevel
import com.google.ai.edge.gallery.ui.common.chat.SharedChatComposerTextField
import com.google.ai.edge.gallery.ui.common.chat.SharedChatComposerSurface
import com.google.ai.edge.gallery.ui.common.chat.SharedChatComposerActionRow
import com.google.ai.edge.gallery.ui.common.chat.SharedChatComposerPrimaryAction
import com.google.ai.edge.gallery.ui.common.chat.LatencyText
import com.google.ai.edge.gallery.ui.theme.customColors
import com.google.ai.edge.gallery.ui.common.tts.rememberChatTtsController
import com.google.ai.edge.gallery.ui.common.asr.ChatAsrDictationPanel
import com.google.ai.edge.gallery.ui.common.asr.rememberChatAsrDictationActions
import com.google.ai.edge.gallery.ui.common.asr.rememberChatAsrDictationViewModel
import com.google.ai.edge.gallery.ui.common.getTaskIconColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

internal fun isCloudNativeCommandsEnabled(
  initialized: Boolean,
  inProgress: Boolean,
  isResettingSession: Boolean,
): Boolean = initialized && !inProgress && !isResettingSession

/**
 * Cloud sessions use the same message-body renderers and history drawer as local Gemma sessions.
 * Runtime/model ownership remains provider-native: this screen never creates a local Model or
 * invokes LiteRT. Unsupported local-only controls are not represented as working cloud features.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun CloudChatScreen(
  task: Task,
  selection: ChatModelSelection.Cloud,
  viewModel: LlmChatViewModelBase,
  paidOrUnknownCostAcknowledged: Boolean,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  agentTools: AgentTools? = null,
  modelManagerViewModel: ModelManagerViewModel? = null,
) {
  val context = LocalContext.current
  val screenWidthDp = LocalConfiguration.current.screenWidthDp
  val skillManagerViewModel = if (agentTools != null) hiltViewModel<SkillManagerViewModel>() else null
  val mcpManagerViewModel = if (agentTools != null) hiltViewModel<McpManagerViewModel>() else null
  val mcpUiState = mcpManagerViewModel?.uiState?.collectAsState()?.value
  val skillUiState = skillManagerViewModel?.uiState?.collectAsState()?.value
  var showSkillManagerSheet by remember { mutableStateOf(false) }
  var showAlertForDisabledSkill by remember { mutableStateOf(false) }
  var disabledSkillName by remember { mutableStateOf("") }
  var showNativeCommandsSheet by remember { mutableStateOf(false) }
  var showCloudAttachmentMenu by remember { mutableStateOf(false) }
  var showMcpManagerSheet by remember { mutableStateOf(false) }
  var showCloudSettingsDialog by remember { mutableStateOf(false) }
  val identity = selection.identity
  val providerLabel = when (selection.model.provider) {
    CloudProvider.GEMINI_DEVELOPER -> "Gemini"
    CloudProvider.OPENROUTER -> "OpenRouter"
  }
  val dataStoreRepository = checkNotNull(viewModel.dataStoreRepository)
  val attachmentMimeTypes = selection.model.capabilities.attachmentMimeTypes()
  var cloudTemperature by remember(selection) { mutableStateOf<Float?>(null) }
  val cloudOutputTokenLimit = (selection.model.capabilities.maxOutputTokens ?: 8192L)
    .coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
  val cloudThinkingOptions = selection.model.capabilities.thinkingLevels
  val cloudThinkingProviderDefault = stringResource(R.string.cloud_thinking_level_provider_default)
  var cloudThinkingLevel by remember(selection) { mutableStateOf<CloudThinkingLevel?>(null) }
  val cloudAgentToolsSupported =
    selection.model.capabilities.functionCalling == com.google.ai.edge.gallery.data.cloud.CapabilitySupport.SUPPORTED
  var cloudMaxOutputTokens by remember(selection) { mutableStateOf(cloudOutputTokenLimit) }
  var cloudSettingsLoaded by remember(selection) { mutableStateOf(false) }
  var cloudSettingsError by remember(selection) { mutableStateOf<String?>(null) }
  LaunchedEffect(identity.storageKey, cloudOutputTokenLimit) {
    cloudSettingsLoaded = false
    cloudSettingsError = null
    val saved = try {
      dataStoreRepository.readCloudModelSettings(identity.storageKey)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      cloudSettingsError = "Saved model settings could not be read. Current session defaults are in use."
      null
    }
    val restoredSettings = restoreCloudModelSettings(
      saved, cloudOutputTokenLimit, cloudThinkingOptions,
    )
    cloudTemperature = restoredSettings.temperature
    cloudMaxOutputTokens = restoredSettings.maxOutputTokens
    cloudThinkingLevel = restoredSettings.thinkingLevel
    cloudSettingsLoaded = true
  }
  val uiState by viewModel.uiState.collectAsState()
  val cloudInferenceMetrics by viewModel.cloudInferenceMetrics.collectAsState()
  val messages = uiState.messagesByModel[identity.storageKey].orEmpty()
  val cloudMessageFeedback = remember(identity.storageKey) { mutableStateMapOf<String, String>() }
  var cloudFeedbackError by remember(identity.storageKey) { mutableStateOf<String?>(null) }
  LaunchedEffect(identity.storageKey, messages) {
    messages.filterIsInstance<ChatMessageText>()
      .filter { it.side == ChatSide.AGENT }
      .forEach { message ->
        if (!cloudMessageFeedback.containsKey(message.id)) {
          try {
            val rating = dataStoreRepository.readCloudMessageFeedback(identity.storageKey, message.id)
            if (rating != null) cloudMessageFeedback[message.id] = rating
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (error: Exception) {
            cloudFeedbackError = "Saved message feedback could not be loaded."
          }
        }
      }
  }
  val allHistorySessions by viewModel.historySessions.collectAsState()
  val historySessions =
    remember(allHistorySessions, task.id, identity) {
      allHistorySessions.filter {
        it.taskId == task.id &&
          it.modelProvider == identity.provider &&
          it.modelId == identity.modelId
      }
    }
  var input by remember(selection, task.id) { mutableStateOf("") }
  var initializationError by remember { mutableStateOf<String?>(null) }
  var initialized by remember(selection, task.id) { mutableStateOf(false) }
  val listState = rememberScrollState()
  val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
  val scope = rememberCoroutineScope()
  val ttsController = rememberChatTtsController(context)
  val asrDictationViewModel =
    if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) rememberChatAsrDictationViewModel(context) else null
  val asrDictationUiState = asrDictationViewModel?.uiState?.collectAsState()?.value
  val pendingCloudAttachments = remember(selection) { mutableStateListOf<Attachment.File>() }
  var cloudAttachmentError by remember(selection) { mutableStateOf<String?>(null) }
  var cloudVoiceInputError by remember(selection) { mutableStateOf<String?>(null) }
  val cloudAttachmentPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) {
      val mimeType = context.contentResolver.getType(uri).orEmpty()
      val modality = when {
        mimeType.startsWith("image/") -> com.google.ai.edge.gallery.data.cloud.ModelModality.IMAGE
        mimeType.startsWith("audio/") -> com.google.ai.edge.gallery.data.cloud.ModelModality.AUDIO
        mimeType.startsWith("video/") -> com.google.ai.edge.gallery.data.cloud.ModelModality.VIDEO
        mimeType.equals("application/pdf", ignoreCase = true) -> com.google.ai.edge.gallery.data.cloud.ModelModality.FILE
        else -> null
      }
      cloudAttachmentError = when {
        modality == null -> "That file type is not supported. Choose an image, audio, video, or PDF file."
        modality !in selection.model.capabilities.inputModalities ->
          "${selection.model.displayName} does not report support for ${modality.name.lowercase()} input."
        else -> null
      }
      if (cloudAttachmentError == null) {
        pendingCloudAttachments.add(Attachment.File(uri.toString(), mimeType))
      }
    }
  }

  DisposableEffect(agentTools, skillManagerViewModel, mcpManagerViewModel, modelManagerViewModel, task.id) {
    if (agentTools != null && skillManagerViewModel != null && mcpManagerViewModel != null) {
      agentTools.context = context
      agentTools.skillsProvider = skillManagerViewModel.skillManager
      agentTools.dataStoreRepository = dataStoreRepository
      modelManagerViewModel?.let { agentTools.modelManagerViewModel = it }
      agentTools.taskId = task.id
      agentTools.mcpManagerViewModel = mcpManagerViewModel
    }
    onDispose {
      if (mcpManagerViewModel != null) agentTools?.clearMcpManagerViewModel(mcpManagerViewModel)
    }
  }
  DisposableEffect(viewModel, selection) {
    onDispose {
      ttsController?.stop()
      pendingCloudAttachments.clear()
      // Cloud sessions own no LiteRT model instance; this releases the optional agent session.
      viewModel.runtimeExecutor.cleanUp(onDone = {})
    }
  }

  fun initialize(session: ChatSessionProto? = null, useCurrentCapabilities: Boolean = false) {
    viewModel.clearCloudInferenceMetrics()
    input = ""
    initialized = false
    initializationError = null
    val currentCloudAgentConfiguration =
      if (mcpManagerViewModel != null && skillManagerViewModel != null) {
        val currentMcpState = mcpManagerViewModel.uiState.value.mcpServers
        val enabledServers = currentMcpState.filter { it.mcpServer.enabled && it.client != null }
        CloudAgentSessionConfiguration(
          selectedSkillNames = skillManagerViewModel.getSelectedSkills()
            .map { it.name }
            .filter { it.isNotBlank() }
            .toSet(),
          enabledMcpServerUrls = enabledServers.map { it.mcpServer.url }.toSet(),
          enabledMcpTools = enabledServers.flatMap { state ->
            state.mcpServer.toolsList.filter { it.enabled }.map { tool ->
              CloudAgentMcpToolSelection(
                serverUrl = state.mcpServer.url,
                toolName = tool.name,
              )
            }
          }.toSet(),
        )
      } else {
        null
      }
    val cloudAgentConfiguration =
      if (useCurrentCapabilities) {
        currentCloudAgentConfiguration
      } else {
        session?.takeIf { it.hasCloudAgentSessionConfiguration() }
          ?.cloudAgentSessionConfiguration
          ?.toDomain()
          ?: currentCloudAgentConfiguration
      }
    viewModel.initializeCloudSession(
      context = context,
      selection = selection,
      task = task,
      session = if (useCurrentCapabilities) session?.toBuilder()?.clearCloudAgentSessionConfiguration()?.build() else session,
      cloudAgentSessionConfiguration = cloudAgentConfiguration,
      cloudTemperature = cloudTemperature?.toDouble(),
      cloudMaxOutputTokens = cloudMaxOutputTokens,
      cloudThinkingLevel = cloudThinkingLevel,
      systemInstruction = run {
        val initialPrompt = viewModel.uiSystemPrompt.value.ifBlank { task.defaultSystemPrompt }
        if (task.id != BuiltInTaskId.LLM_AGENT_CHAT) {
          initialPrompt.ifBlank { null }
        } else {
          val toolsPrompt = mcpManagerViewModel?.getMcpDiscoveryPrompt().orEmpty()
          val skillsPrompt =
            if (cloudAgentConfiguration?.selectedSkillNames.isNullOrEmpty()) {
              ""
            } else {
              "SKILL DISCOVERY\\nUse discover_skills with words describing the task. " +
                "Load full instructions only for a relevant skill by calling load_skill with its exact name."
            }
          val basePrompt = getEffectiveBaseSystemPrompt(initialPrompt, toolsPrompt.isNotEmpty())
          PromptExpander().formatSystemInstructions(
            template = basePrompt,
            substitutions = mapOf(
              "___SKILLS___" to skillsPrompt,
              "___TOOLS___" to toolsPrompt,
            ),
          )
        }
      },
      paidOrUnknownCostAcknowledged = paidOrUnknownCostAcknowledged,
      onDone = { initialized = true },
      onError = { initializationError = it },
    )
  }

  var startupAttempt by remember(selection, task.id) { mutableStateOf(0) }
  LaunchedEffect(selection, task.id, cloudSettingsLoaded, startupAttempt) {
    if (!cloudSettingsLoaded) return@LaunchedEffect
    initializationError = null
    try {
      mcpManagerViewModel?.loadMcpServers()
      skillManagerViewModel?.loadSkills(model = null)
      initialize()
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      Log.e("CloudChatScreen", "Chat preparation failed: ${error.javaClass.simpleName}")
      initializationError = "Chat preparation failed. Check your Skills and MCP configuration, then retry."
    }
  }
  LaunchedEffect(messages.size) {
    if (messages.isNotEmpty()) {
      withFrameNanos { }
      listState.animateScrollTo(listState.maxValue)
    }
  }
  BackHandler(enabled = true) {
    if (drawerState.isOpen) {
      scope.launch { drawerState.close() }
    } else if (uiState.inProgress) {
      viewModel.stopCloudResponse(selection)
    } else {
      onBack()
    }
  }

  val sendCloudPrompt: (String) -> Unit = remember(selection, identity, viewModel) { { rawPrompt: String ->
    val prompt = rawPrompt.trim()
    val attachments = pendingCloudAttachments.toList()
    input = ""
    pendingCloudAttachments.clear()
    cloudAttachmentError = null
    val effectivePrompt = prompt.ifBlank { "Please analyze the attached media." }
    if (prompt.isNotBlank()) {
      viewModel.addMessage(identity, ChatMessageText(content = prompt, side = ChatSide.USER))
    }
    attachments.forEach { attachment ->
      val uri = Uri.parse(attachment.path)
      val displayName = uri.lastPathSegment ?: "Attached media"
      viewModel.addMessage(
        identity,
        ChatMessageFile(
          name = displayName,
          content = "[Attached media: $displayName]",
          uri = uri,
        ),
      )
    }
    viewModel.generateCloudResponse(
      selection = selection,
      input = effectivePrompt,
      attachments = attachments,
      onError = { error -> Log.e("CloudChatScreen", error) },
    )
  } }
  val startAsrDictation: (((String, Boolean) -> Unit) -> Unit)? = remember(asrDictationViewModel) {
    asrDictationViewModel?.let { dictationViewModel ->
      { onEndedBySession -> dictationViewModel.start(onEndedBySession) }
    }
  }
  val finishAsrDictation: (((String) -> Unit) -> Unit)? = remember(asrDictationViewModel) {
    asrDictationViewModel?.let { dictationViewModel ->
      { onTranscript -> dictationViewModel.finish(onTranscript) }
    }
  }
  val cancelAsrDictation = remember(asrDictationViewModel) {
    asrDictationViewModel?.let { dictationViewModel ->
      { dictationViewModel.cancel() }
    }
  }
  val asrDictationActions = rememberChatAsrDictationActions(
    asrDictationUiState = asrDictationUiState,
    curMessage = input,
    onValueChanged = { input = it },
    onSendTranscriptMessage = sendCloudPrompt,
    onStartAsrDictation = startAsrDictation,
    onFinishAsrDictation = finishAsrDictation,
    onCancelAsrDictation = cancelAsrDictation,
    onAsrDictationError = { cloudVoiceInputError = "Voice input failed. Please try again." },
  )

  val systemLayoutDirection = LocalLayoutDirection.current
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
  SharedChatScreenShell(
    scaffoldLayoutDirection = systemLayoutDirection,
    drawerState = drawerState,
    gesturesEnabled = drawerState.isOpen,
    drawerContent = {
      CompositionLocalProvider(LocalLayoutDirection provides systemLayoutDirection) {
      ModalDrawerSheet {
        ChatHistorySideSheetContent(
          history = historySessions,
          onHistoryItemClicked = { sessionId ->
            historySessions.firstOrNull { it.sessionId == sessionId }?.let {
              ttsController?.stop()
              initialize(it)
            }
            scope.launch { drawerState.close() }
          },
          onHistoryItemDeleted = { sessionId ->
            val wasActive = sessionId == viewModel.currentSessionId
            viewModel.deleteSession(sessionId)
            if (wasActive) {
              ttsController?.stop()
              initialize()
            }
          },
          onHistoryItemsDeleteAll = {
            viewModel.clearAllSessions()
            ttsController?.stop()
            initialize()
            scope.launch { drawerState.close() }
          },
          onNewChatClicked = {
            ttsController?.stop()
            initialize()
            scope.launch { drawerState.close() }
          },
          onDismissed = { scope.launch { drawerState.close() } },
        )
      }
      }
    },
    modifier = modifier,
    topBar = {
      SharedChatTopBar(
        title = {
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(task.label, style = MaterialTheme.typography.titleMedium)
            Text(
              "${selection.model.displayName} • $providerLabel",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        navigationIcon = {
          IconButton(
            onClick = onBack,
            enabled = !uiState.inProgress && !uiState.isResettingSession,
          ) {
            Icon(
              Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = stringResource(R.string.cd_navigate_back_icon),
            )
          }
        },
        actions = {
          IconButton(
            onClick = { showCloudSettingsDialog = true },
            enabled = initialized && !uiState.inProgress && !uiState.isResettingSession,
          ) {
            Icon(
              Icons.Rounded.Tune,
              contentDescription = stringResource(R.string.cd_model_settings_icon),
            )
          }
          IconButton(
            onClick = { scope.launch { drawerState.open() } },
            enabled = initialized && !uiState.inProgress && !uiState.isResettingSession,
          ) {
            Icon(
              Icons.Rounded.History,
              contentDescription = stringResource(R.string.cd_chat_history),
            )
          }
        },
      )
    },
  ) { padding ->
      Column(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
          .padding(padding)
          .padding(horizontal = if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) 0.dp else 16.dp, vertical = 8.dp)
          .imePadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        cloudSettingsError?.let { error ->
          Text(
            text = error,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
          )
        }
        initializationError?.let { error ->
          SharedChatErrorState(
            title = "Unable to start chat",
            description = error,
            actionLabel = "Retry",
            onAction = { startupAttempt++ },
            modifier = Modifier.padding(horizontal = 24.dp),
          )
        }
        if (messages.isEmpty()) {
            Box(
              modifier = Modifier.weight(1f).fillMaxWidth(),
              contentAlignment = Alignment.Center,
            ) {
              if (initialized) {
                if (!WindowInsets.isImeVisible) {
                  SharedChatEmptyState(
                    title = if (agentTools != null) stringResource(R.string.agent_skills) else "Start a conversation",
                    description = if (agentTools != null) {
                      "Start a conversation or choose a skill to try."
                    } else {
                      "Send a message to begin chatting with ${selection.model.displayName}."
                    },
                    modifier = Modifier.padding(horizontal = 48.dp).padding(bottom = 48.dp),
                  )
                }
                if (
                  !WindowInsets.isImeVisible &&
                    task.id == BuiltInTaskId.LLM_AGENT_CHAT &&
                    skillManagerViewModel != null
                ) {
                  Row(
                    modifier = Modifier.align(Alignment.BottomCenter)
                      .horizontalScroll(rememberScrollState())
                      .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    if (agentTools != null) {
                      FilledTonalButton(
                        enabled = isCloudNativeCommandsEnabled(
                          initialized = initialized,
                          inProgress = uiState.inProgress,
                          isResettingSession = uiState.isResettingSession,
                        ),
                        onClick = { showNativeCommandsSheet = true },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                      ) {
                        Icon(Icons.Outlined.Terminal, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Native Commands")
                      }
                    }
                    for (promptChip in getTryOutChips(context)) {
                      if (promptChip.skillName == "learn-something-new") continue
                      FilledTonalButton(
                        enabled = initialized && !uiState.isResettingSession && cloudAgentToolsSupported,
                        onClick = {
                          if (skillManagerViewModel.isSkillSelected(promptChip.skillName)) {
                            viewModel.addMessage(
                              identity,
                              ChatMessageText(content = promptChip.prompt, side = ChatSide.USER),
                            )
                            viewModel.generateCloudResponse(
                              selection = selection,
                              input = promptChip.prompt,
                              onError = { error -> Log.e("CloudChatScreen", error) },
                            )
                          } else {
                            disabledSkillName = promptChip.skillName
                            showAlertForDisabledSkill = true
                          }
                        },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                      ) {
                        Icon(promptChip.icon, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(promptChip.label)
                      }
                    }
                  }
                }
              } else if (initializationError == null) {
                SharedChatLoadingState(
                  title = "Preparing your chat",
                  description = "Preparing ${selection.model.displayName} and restoring your conversation.",
                  modifier = Modifier.padding(horizontal = 24.dp),
                )
              }
            }
        } else SharedChatTimeline(
          scrollState = listState,
          modifier = Modifier.weight(1f).fillMaxWidth().padding(
            horizontal = if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) 16.dp else 0.dp,
          ),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          messages.forEachIndexed { index, message ->
            val isAgent = message.side == ChatSide.AGENT
            val isSystem = message.side == ChatSide.SYSTEM
            val isAgentText = message.type == com.google.ai.edge.gallery.ui.common.chat.ChatMessageType.TEXT && isAgent
            val horizontalAlignment = if (isAgent) Alignment.Start else Alignment.End
            val backgroundColor =
              if (isAgent) MaterialTheme.customColors.agentBubbleBgColor
              else MaterialTheme.customColors.userBubbleBgColor
            val extraStart = if (isAgent || isSystem) 0.dp else 48.dp
            val extraEnd = if (isAgent && !isAgentText) 48.dp else 0.dp
            val agentName = stringResource(task.agentNameRes)
            Column(
              modifier = Modifier.fillMaxWidth().padding(
                start = 16.dp + extraStart,
                end = 12.dp + extraEnd,
                top = 6.dp,
                bottom = 6.dp,
              ),
              horizontalAlignment = horizontalAlignment,
            ) {
              SharedChatMessageHeader(
                message = message,
                agentName = agentName,
              ) {
                if (
                  isAgent &&
                    ttsController != null &&
                    ttsController.isAvailable &&
                    message is ChatMessageText &&
                    message.content.isNotBlank()
                ) {
                  com.google.ai.edge.gallery.ui.common.tts.TtsSpeakerButton(
                    messageId = message.id,
                    messageText = message.content,
                    controller = ttsController,
                    capabilityName = task.id,
                  )
                }
              }
              SharedChatMessageBubble(
                message = message,
                backgroundColor = backgroundColor,
                radius = dimensionResource(R.dimen.chat_bubble_corner_radius),
                hardCornerAtLeftOrRight = isAgent,
              ) {
                SharedChatMessageBody(
                  message = message,
                  inProgress = uiState.inProgress && index == messages.lastIndex,
                  ttsController = ttsController,
                  horizontalPadding = if (isAgentText) 0.dp else 12.dp,
                )
              }
              if (isAgent) {
                com.google.ai.edge.gallery.ui.common.chat.SharedChatAgentMessageFooter(
                  message = message,
                  isInProgress = uiState.inProgress,
                  onCopyClicked = { content ->
                    val clipboard =
                      context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(
                      android.content.ClipData.newPlainText("message", content)
                    )
                  },
                  ttsController = ttsController,
                  capabilityName = task.id,
                )
                if (message is ChatMessageText && !uiState.inProgress) {
                  Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                      onClick = {
                        cloudMessageFeedback[message.id] = "helpful"
                        scope.launch {
                          try {
                            dataStoreRepository.saveCloudMessageFeedback(
                              identity.storageKey, message.id, "helpful"
                            )
                          } catch (cancelled: CancellationException) {
                            throw cancelled
                          } catch (error: Exception) {
                            cloudFeedbackError = "Feedback is selected for this session but could not be saved."
                          }
                        }
                      },
                    ) {
                      Text(if (cloudMessageFeedback[message.id] == "helpful") "Helpful ✓" else "Helpful")
                    }
                    TextButton(
                      onClick = {
                        cloudMessageFeedback[message.id] = "not_helpful"
                        scope.launch {
                          try {
                            dataStoreRepository.saveCloudMessageFeedback(
                              identity.storageKey, message.id, "not_helpful"
                            )
                          } catch (cancelled: CancellationException) {
                            throw cancelled
                          } catch (error: Exception) {
                            cloudFeedbackError = "Feedback is selected for this session but could not be saved."
                          }
                        }
                      },
                    ) {
                      Text(if (cloudMessageFeedback[message.id] == "not_helpful") "Not helpful ✓" else "Not helpful")
                    }
                  }
                }
              } else if (message.side == ChatSide.USER && message is ChatMessageText) {
                com.google.ai.edge.gallery.ui.common.chat.SharedChatUserMessageFooter(
                  visible = true,
                  enabled = !uiState.inProgress && initialized,
                  onRunAgain = {
                    viewModel.generateCloudResponse(
                      selection = selection,
                      input = message.content,
                      onError = { error -> Log.e("CloudChatScreen", error) },
                    )
                  },
                )
              }
            }
          }
        }
        cloudFeedbackError?.let { error ->
          Text(
            text = error,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
          )
        }
        cloudInferenceMetrics?.let { metrics ->
          val estimatedTokenCostUsd =
            if (
              metrics.inputTokens != null &&
                metrics.outputTokens != null &&
                selection.model.pricing.inputUsdPerMillionTokens != null &&
                selection.model.pricing.outputUsdPerMillionTokens != null
            ) {
              (
                metrics.inputTokens * selection.model.pricing.inputUsdPerMillionTokens +
                  metrics.outputTokens * selection.model.pricing.outputUsdPerMillionTokens
                ) / 1_000_000.0
            } else {
              null
            }
          val contextWindow = selection.model.capabilities.contextWindowTokens
          val reportedPromptTokens = metrics.latestPromptTokens
          val projectedWithOutput = reportedPromptTokens?.let { prompt ->
            prompt + cloudMaxOutputTokens.toLong()
          }
          val projectedPercent = if (contextWindow != null && contextWindow > 0L && projectedWithOutput != null) {
            (projectedWithOutput.toDouble() / contextWindow.toDouble() * 100.0).toInt()
          } else {
            null
          }
          Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            Text(
              text = "Cloud inference · ${metrics.requestCount} provider request${if (metrics.requestCount == 1) "" else "s"}",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = "Tokens in: ${metrics.inputTokens?.toString() ?: "not reported"}  ·  out: ${metrics.outputTokens?.toString() ?: "not reported"}  ·  total: ${metrics.totalTokens?.toString() ?: "not reported"}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = "Provider request elapsed: ${metrics.elapsedMillis} ms  ·  turn wall time: ${metrics.turnElapsedMillis} ms  ·  native tools: ${metrics.toolExecutionMillis} ms  ·  first visible text: ${metrics.timeToFirstTokenMillis?.let { "$it ms" } ?: "not reported"}  ·  retries: ${metrics.retryCount}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            listOfNotNull(
              metrics.cachedInputTokens?.let { "Cached input: $it tokens" },
              metrics.thoughtTokens?.let { "Thought tokens: $it" },
              metrics.reasoningTokens?.let { "Reasoning tokens: $it" },
              metrics.toolUsePromptTokens?.let { "Tool-use prompt tokens: $it" },
            ).takeIf { it.isNotEmpty() }?.forEach { label ->
              Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Text(
              text = estimatedTokenCostUsd?.let {
                "Estimated input/output cost: ${String.format(java.util.Locale.US, "\$%.6f", it)} · catalog rates; separately reported thought/tool-use tokens and provider adjustments excluded"
              } ?: "Estimated input/output cost: unavailable (usage or catalog pricing not reported)",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = when {
                contextWindow == null || contextWindow <= 0L ->
                  "Context window: not reported by provider"
                reportedPromptTokens == null ->
                  "Context usage: awaiting provider-reported prompt tokens · window: $contextWindow"
                projectedPercent == null ->
                  "Context usage: not available"
                else ->
                  "Latest prompt: $reportedPromptTokens tokens · window: $contextWindow · prompt plus configured output ceiling: $projectedPercent%"
              },
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (projectedPercent != null && projectedPercent >= 90) {
              Text(
                text = if (projectedPercent >= 100) {
                  "The latest prompt plus the configured output ceiling reaches or exceeds the reported context window. Reduce output tokens or start a new chat if the provider rejects the request."
                } else {
                  "The latest prompt plus the configured output ceiling is close to the reported context limit."
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
              )
            }
          }
        }
        Box(
          modifier = Modifier.fillMaxWidth().heightIn(
            min = if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) 76.dp else 0.dp,
          ),
          contentAlignment = Alignment.Center,
        ) {
          AnimatedContent(
            targetState = asrDictationActions.uiState.isDictating,
            label = "cloud-chat-input-mode",
          ) { isDictating ->
            if (isDictating) {
              ChatAsrDictationPanel(
                uiState = asrDictationActions.uiState,
                onCancel = asrDictationActions.onCancelDictation,
                onStop = asrDictationActions.onStopDictation,
                onSend = asrDictationActions.onSendDictation,
              )
            } else {
              SharedChatComposerSurface(
                modifier = if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) {
                  Modifier.padding(horizontal = 12.dp).padding(vertical = 8.dp)
                } else {
                  Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(vertical = 8.dp)
                },
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  SharedChatComposerTextField(
                    value = input,
                    onValueChange = { input = it },
                    enabled = initialized && !uiState.isResettingSession,
                    placeholder = stringResource(task.textInputPlaceHolderRes),
                    modifier = if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) {
                      Modifier.weight(1f)
                    } else {
                      Modifier.fillMaxWidth().padding(end = 4.dp)
                    },
                  )
                  Spacer(modifier = Modifier.width(4.dp))
                }
                SharedChatComposerActionRow(
                  modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).offset(y = (-8).dp),
                ) {
                  Row(
                    modifier = if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) {
                      Modifier.weight(1f).horizontalScroll(rememberScrollState())
                    } else {
                      Modifier.weight(1f)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                  ) {
                    if (attachmentMimeTypes.isNotEmpty()) {
                      Box {
                        OutlinedIconButton(
                          enabled = initialized && !uiState.inProgress && !uiState.isResettingSession,
                          onClick = { showCloudAttachmentMenu = true },
                        ) {
                          Icon(
                            Icons.Outlined.Add,
                            contentDescription = stringResource(R.string.cd_add_content_icon),
                            modifier = Modifier.size(24.dp),
                          )
                        }
                        DropdownMenu(
                          expanded = showCloudAttachmentMenu,
                          onDismissRequest = { showCloudAttachmentMenu = false },
                        ) {
                          DropdownMenuItem(
                            text = { Text("Attach supported media") },
                            onClick = {
                              showCloudAttachmentMenu = false
                              cloudAttachmentPicker.launch(attachmentMimeTypes.toTypedArray())
                            },
                          )
                        }
                      }
                    }
                    if (task.id == BuiltInTaskId.LLM_AGENT_CHAT && agentTools != null) {
                      OutlinedButton(
                        onClick = { showSkillManagerSheet = true },
                        enabled = initialized && !uiState.inProgress && !uiState.isResettingSession && cloudAgentToolsSupported,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                      ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                          Text(stringResource(R.string.skills))
                          Spacer(modifier = Modifier.width(4.dp))
                          Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.background(
                              MaterialTheme.colorScheme.surfaceContainer,
                              shape = CircleShape,
                            ).height(18.dp).widthIn(min = 18.dp),
                          ) {
                            Text(
                              text = skillUiState?.skills.orEmpty().count { it.skill.selected }.toString(),
                              style = MaterialTheme.typography.labelSmall,
                            )
                          }
                        }
                      }
                      OutlinedButton(
                        onClick = { showMcpManagerSheet = true },
                        enabled = initialized && !uiState.inProgress && !uiState.isResettingSession && cloudAgentToolsSupported,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                      ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                          Text(stringResource(R.string.mcp))
                          Spacer(modifier = Modifier.width(4.dp))
                          Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.background(
                              MaterialTheme.colorScheme.surfaceContainer,
                              shape = CircleShape,
                            ).height(18.dp).widthIn(min = 18.dp),
                          ) {
                            Text(
                              text = mcpUiState?.mcpServers.orEmpty().count { it.mcpServer.enabled }.toString(),
                              style = MaterialTheme.typography.labelSmall,
                            )
                          }
                        }
                      }
                    }
                  }
                  if (asrDictationViewModel != null && !uiState.inProgress) {
                    IconButton(
                      enabled = initialized && !uiState.isResettingSession,
                      onClick = asrDictationActions.onStartDictation,
                    ) {
                      Icon(
                        Icons.Rounded.Mic,
                        contentDescription = stringResource(R.string.asr_dictation_start_desc),
                        tint = if (asrDictationActions.isMicPermissionDenied) {
                          LocalContentColor.current.copy(alpha = 0.38f)
                        } else {
                          LocalContentColor.current
                        },
                      )
                    }
                  }
                  SharedChatComposerPrimaryAction(
                    inProgress = uiState.inProgress,
                    showStopButtonWhenInProgress = true,
                    stopEnabled = initialized,
                    sendEnabled = initialized && (input.isNotBlank() || pendingCloudAttachments.isNotEmpty()) && !uiState.isResettingSession,
                    containerColor = if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) {
                      getTaskIconColor(task)
                    } else {
                      MaterialTheme.colorScheme.primary
                    },
                    onStop = { viewModel.stopCloudResponse(selection) },
                    onSend = { sendCloudPrompt(input) },
                  )
                }
              }
            }
          }
        }
        cloudVoiceInputError?.let { error ->
          Text(
            text = error,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
          )
        }
        cloudAttachmentError?.let { error ->
          Text(
            text = error,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
          )
        }
        if (pendingCloudAttachments.isNotEmpty()) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = "Attached: " + pendingCloudAttachments.joinToString { Uri.parse(it.path).lastPathSegment ?: it.mimeType },
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { pendingCloudAttachments.clear() }) { Text("Clear") }
          }
        }
        if (agentTools != null && !cloudAgentToolsSupported) {
          Text(
            text = "Function calling is not reported for this model. Deterministic Native Commands remain available; model-directed Skills and MCP are unavailable.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
  }
  }

  if (showCloudSettingsDialog) {
    val cloudSettingsConfigs = remember(selection, cloudOutputTokenLimit, cloudThinkingProviderDefault) {
      listOf(
        NumberSliderConfig(
          key = ConfigKeys.TEMPERATURE,
          sliderMin = 0f,
          sliderMax = 2f,
          defaultValue = 0.7f,
          valueType = ValueType.FLOAT,
        ),
        NumberSliderConfig(
          key = ConfigKeys.MAX_OUTPUT_TOKENS,
          sliderMin = 1f,
          sliderMax = cloudOutputTokenLimit.toFloat(),
          defaultValue = cloudOutputTokenLimit.toFloat(),
          valueType = ValueType.INT,
        ),
      ) + if (cloudThinkingOptions.isNotEmpty()) {
        listOf(
          DropdownConfig(
            key = ConfigKeys.CLOUD_THINKING_LEVEL,
            defaultValue = cloudThinkingProviderDefault,
            options = listOf(cloudThinkingProviderDefault) +
              cloudThinkingOptions.sortedBy { it.ordinal }.map { it.name },
            valueType = ValueType.STRING,
          ),
        )
      } else emptyList()
    }
    ConfigDialog(
      title = "Model settings",
      subtitle = selection.model.displayName,
      configs = cloudSettingsConfigs,
      initialValues = mapOf(
        ConfigKeys.TEMPERATURE.label to (cloudTemperature ?: 0.7f),
        ConfigKeys.MAX_OUTPUT_TOKENS.label to cloudMaxOutputTokens.toFloat(),
      ) + if (cloudThinkingOptions.isNotEmpty()) {
        mapOf(
          ConfigKeys.CLOUD_THINKING_LEVEL.label to (
            cloudThinkingLevel?.name ?: cloudThinkingProviderDefault
          ),
        )
      } else emptyMap(),
      onDismissed = { showCloudSettingsDialog = false },
      onOk = { values, _, _ ->
        cloudTemperature = (values[ConfigKeys.TEMPERATURE.label] as Number).toFloat()
        cloudMaxOutputTokens = (values[ConfigKeys.MAX_OUTPUT_TOKENS.label] as Number)
          .toInt().coerceIn(1, cloudOutputTokenLimit)
        cloudThinkingLevel = if (cloudThinkingOptions.isNotEmpty()) {
          values[ConfigKeys.CLOUD_THINKING_LEVEL.label].toString()
            .takeUnless { it == cloudThinkingProviderDefault }
            ?.let { selected -> runCatching { CloudThinkingLevel.valueOf(selected) }.getOrNull() }
            ?.takeIf { it in cloudThinkingOptions }
        } else null
        cloudSettingsError = null
        scope.launch {
          try {
            dataStoreRepository.saveCloudModelSettings(
              identity.storageKey,
              JSONObject()
                .put("temperature", cloudTemperature)
                .put("maxOutputTokens", cloudMaxOutputTokens)
                .put("thinkingLevel", cloudThinkingLevel?.name)
                .toString(),
            )
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (error: Exception) {
            cloudSettingsError = "Settings apply to this session, but could not be saved for future chats."
          }
        }
        showCloudSettingsDialog = false
        val activeSession = allHistorySessions.firstOrNull {
          it.sessionId == viewModel.currentSessionId
        }
        initialize(activeSession)
      },
      okBtnLabel = "Apply",
    )
  }

  if (showAlertForDisabledSkill) {
    AlertDialog(
      onDismissRequest = { showAlertForDisabledSkill = false },
      title = { Text(stringResource(R.string.disabled_skill_dialog_title, disabledSkillName)) },
      text = { Text(stringResource(R.string.enable_skill_dialog_content)) },
      confirmButton = {
        Button(onClick = { showAlertForDisabledSkill = false }) {
          Text(stringResource(R.string.ok))
        }
      },
    )
  }

  if (agentTools != null && mcpManagerViewModel != null && skillManagerViewModel != null) {
    CloudAgentApprovalHost(
      actionChannel = agentTools.receiveActionChannel,
      mcpManagerViewModel = mcpManagerViewModel,
      ttsController = ttsController,
      onSkillProgress = { action -> viewModel.updateCloudSkillProgress(identity, action) },
      onSkillResult = { action ->
        action.image?.base64?.let { base64 ->
          decodeBase64ToBitmap(base64)?.let { bitmap ->
            viewModel.addMessage(
              identity,
              ChatMessageImage(
                bitmaps = listOf(bitmap),
                imageBitMaps = listOf(bitmap.asImageBitmap()),
                side = ChatSide.AGENT,
                maxSize = (screenWidthDp * 0.8).toInt(),
                hideSenderLabel = true,
              ),
            )
          }
        }
        action.webview?.let { webview ->
          viewModel.addMessage(
            identity,
            ChatMessageWebView(
              url = webview.url.orEmpty(),
              iframe = webview.iframe == true,
              aspectRatio = webview.aspectRatio ?: 1.333f,
              hideSenderLabel = true,
            ),
          )
        }
      },
    )
    if (showNativeCommandsSheet) {
      ModalBottomSheet(onDismissRequest = { showNativeCommandsSheet = false }) {
        NativeCommandSuggestions(
          enabled = initialized && !uiState.isResettingSession,
          onCommandSelected = { prompt ->
            viewModel.addMessage(identity, ChatMessageText(content = prompt, side = ChatSide.USER))
            viewModel.generateCloudResponse(
              selection = selection,
              input = prompt,
              onError = { error -> Log.e("CloudChatScreen", error) },
            )
            showNativeCommandsSheet = false
          },
        )
      }
    }
    if (showSkillManagerSheet) {
      SkillManagerBottomSheet(
        agentTools = agentTools,
        skillManagerViewModel = skillManagerViewModel,
        onDismiss = { changed ->
          showSkillManagerSheet = false
          if (changed) {
            val activeSession = allHistorySessions.firstOrNull {
              it.sessionId == viewModel.currentSessionId
            }
            initialize(activeSession, useCurrentCapabilities = true)
          }
        },
      )
    }
    if (showMcpManagerSheet) {
      McpManagerBottomSheet(
        mcpManagerViewModel = mcpManagerViewModel,
        onDismiss = { changed ->
          showMcpManagerSheet = false
          if (changed) {
            val activeSession = allHistorySessions.firstOrNull { it.sessionId == viewModel.currentSessionId }
            initialize(activeSession)
          }
        },
      )
    }
  }
}
