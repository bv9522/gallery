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

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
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
import com.google.ai.edge.gallery.ui.common.chat.NativeCommandsPromptButton
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.consumeWindowInsets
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
import com.google.ai.edge.gallery.data.audio.audioScribeOperations
import com.google.ai.edge.gallery.data.cloud.CloudOperation
import com.google.ai.edge.gallery.data.cloud.CloudOperationProjection
import com.google.ai.edge.gallery.data.cloud.CloudCapabilityDiscoveryEngine
import com.google.ai.edge.gallery.data.cloud.CloudGalleryInterface
import com.google.ai.edge.gallery.data.cloud.ModelModality
import com.google.ai.edge.gallery.data.cloud.attachmentModalityForMimeType
import com.google.ai.edge.gallery.data.cloud.label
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
import com.google.ai.edge.gallery.ui.common.chat.CloudChatEmptyConversationState
import com.google.ai.edge.gallery.ui.common.chat.SharedChatErrorState
import com.google.ai.edge.gallery.ui.common.chat.SharedChatMessageHeader
import com.google.ai.edge.gallery.ui.common.chat.SharedChatMessageBubble
import com.google.ai.edge.gallery.ui.common.chat.ZoomableImage
import com.google.ai.edge.gallery.data.cloud.attachmentMimeTypes
import com.google.ai.edge.gallery.common.AudioClip
import com.google.ai.edge.gallery.common.decodeSampledBitmapFromUri
import com.google.ai.edge.gallery.ui.common.PermissionAccessKind
import com.google.ai.edge.gallery.ui.common.PermissionAccessTracker
import com.google.ai.edge.gallery.ui.common.PermissionDeniedDialog
import com.google.ai.edge.gallery.ui.common.chat.AudioRecorderPanel
import com.google.ai.edge.gallery.ui.common.chat.AudioPlaybackPanel
import com.google.ai.edge.gallery.ui.common.chat.TextInputHistorySheet
import com.google.ai.edge.gallery.data.SAMPLE_RATE
import com.google.ai.edge.gallery.data.cloud.CloudThinkingLevel
import com.google.ai.edge.gallery.ui.common.chat.SharedChatComposerTextField
import com.google.ai.edge.gallery.ui.common.chat.SharedChatComposerSurface
import com.google.ai.edge.gallery.ui.common.chat.SharedChatComposerActionRow
import com.google.ai.edge.gallery.ui.common.chat.SharedChatComposerPrimaryAction
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageOperation
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageOperationSelector
import com.google.ai.edge.gallery.ui.llmchat.askimage.resolveAskImageOperationSelection
import com.google.ai.edge.gallery.ui.theme.customColors
import com.google.ai.edge.gallery.ui.common.tts.rememberChatTtsController
import com.google.ai.edge.gallery.ui.common.asr.ChatAsrDictationPanel
import com.google.ai.edge.gallery.ui.common.asr.rememberChatAsrDictationActions
import com.google.ai.edge.gallery.ui.common.asr.rememberChatAsrDictationViewModel
import com.google.ai.edge.gallery.ui.common.getTaskIconColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONObject

private fun readCloudAudioDurationMillis(context: Context, uri: Uri): Long? {
  val retriever = MediaMetadataRetriever()
  return try {
    retriever.setDataSource(context, uri)
    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
      ?.takeIf { it > 0L }
  } catch (_: Exception) {
    null
  } finally {
    runCatching { retriever.release() }
  }
}

private fun recordedAudioDurationMillis(clip: AudioClip): Long =
  (clip.audioData.size.toLong() * 1_000L) /
    (clip.sampleRate.toLong().coerceAtLeast(1L) * 2L)

internal fun isCloudNativeCommandsEnabled(
  initialized: Boolean,
  inProgress: Boolean,
  isResettingSession: Boolean,
): Boolean = initialized && !inProgress && !isResettingSession

/** Isolates transient composer/attachment state by both model and Gallery interface. */
internal fun cloudChatTransientScopeKey(modelStorageKey: String, taskId: String): String =
  "$modelStorageKey::$taskId"

internal fun cloudChatEntryPointForTask(taskId: String): CloudGalleryInterface? = when (taskId) {
  BuiltInTaskId.LLM_CHAT -> CloudGalleryInterface.AI_CHAT
  BuiltInTaskId.LLM_AGENT_CHAT -> CloudGalleryInterface.AGENT_CHAT
  BuiltInTaskId.LLM_ASK_IMAGE -> CloudGalleryInterface.ASK_IMAGE
  BuiltInTaskId.LLM_ASK_AUDIO -> CloudGalleryInterface.AUDIO_SCRIBE
  BuiltInTaskId.VIDEO_MOMENT_FINDER -> CloudGalleryInterface.VIDEO_MOMENT
  else -> null
}

internal fun cloudOperationsForInterface(interfaceId: CloudGalleryInterface): List<CloudOperation> = when (interfaceId) {
  CloudGalleryInterface.AI_CHAT, CloudGalleryInterface.AGENT_CHAT -> listOf(CloudOperation.TEXT_CONVERSATION)
  CloudGalleryInterface.ASK_IMAGE -> listOf(
    CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.IMAGE_EDITING, CloudOperation.IMAGE_GENERATION,
  )
  CloudGalleryInterface.AUDIO_SCRIBE -> listOf(
    CloudOperation.AUDIO_TRANSCRIPTION, CloudOperation.AUDIO_EDITING, CloudOperation.AUDIO_GENERATION,
  )
  CloudGalleryInterface.VIDEO_MOMENT -> listOf(
    CloudOperation.VIDEO_ANALYSIS, CloudOperation.VIDEO_EDITING, CloudOperation.VIDEO_GENERATION,
  )
}

internal fun cloudOperationForInterface(interfaceId: CloudGalleryInterface): CloudOperation =
  cloudOperationsForInterface(interfaceId).first()

internal fun askImageOperationForCloud(operation: CloudOperation): AskImageOperation? = when (operation) {
  CloudOperation.IMAGE_UNDERSTANDING -> AskImageOperation.UNDERSTANDING
  CloudOperation.IMAGE_EDITING -> AskImageOperation.EDITING
  CloudOperation.IMAGE_GENERATION -> AskImageOperation.GENERATION
  else -> null
}

internal fun askImageOperationsForCloud(operations: List<CloudOperation>): List<AskImageOperation> =
  operations.mapNotNull(::askImageOperationForCloud).distinct()

internal fun shouldShowCloudAskImageOperationSelector(operations: List<CloudOperation>): Boolean =
  askImageOperationsForCloud(operations).size > 1

internal fun cloudAskImageOperationChoices(
  operations: List<CloudOperation>,
  hasImageAttachments: Boolean,
  isSupported: (CloudOperation) -> Boolean,
): List<CloudOperation> =
  operations.filter { operation ->
    isSupported(operation) &&
      (if (hasImageAttachments) {
        operation.inputModality == ModelModality.IMAGE
      } else {
        operation == CloudOperation.IMAGE_GENERATION
      })
  }

internal fun cloudOperationForAskImage(operation: AskImageOperation): CloudOperation = when (operation) {
  AskImageOperation.UNDERSTANDING -> CloudOperation.IMAGE_UNDERSTANDING
  AskImageOperation.EDITING -> CloudOperation.IMAGE_EDITING
  AskImageOperation.GENERATION -> CloudOperation.IMAGE_GENERATION
}

internal fun cloudAttachmentMimeTypeIsSupported(
  mimeType: String,
  supportedModalities: Set<com.google.ai.edge.gallery.data.cloud.ModelModality>,
): Boolean =
  com.google.ai.edge.gallery.data.cloud.attachmentModalityForMimeType(mimeType)
    ?.let(supportedModalities::contains) == true

internal fun cloudAudioAttachmentValidationError(
  existingAudioClipCount: Int,
  durationMillis: Long?,
): String? = when {
  existingAudioClipCount >= 1 ->
    "Audio Scribe accepts one audio clip per message. Remove the existing clip before adding another."
  durationMillis == null || durationMillis <= 0L ->
    "Gallery could not verify this audio clip's duration. Choose another file with readable duration metadata."
  durationMillis > 30_000L ->
    "Audio Scribe supports clips up to 30 seconds. Choose a shorter clip."
  else -> null
}

internal enum class CloudAttachmentSubmissionState {
  SELECTED,
  PREPARING,
  SUBMITTED,
  COMPLETED,
  FAILED,
  UNCERTAIN,
}

internal data class CloudPendingAttachment(
  val attachment: Attachment,
  val displayName: String,
  val mimeType: String,
  val imagePreview: Bitmap? = null,
  val audioClip: AudioClip? = null,
  val submissionState: CloudAttachmentSubmissionState = CloudAttachmentSubmissionState.SELECTED,
  val id: String = java.util.UUID.randomUUID().toString(),
)

internal fun cloudAttachmentStatusLabel(state: CloudAttachmentSubmissionState): String = when (state) {
  CloudAttachmentSubmissionState.SELECTED -> "Selected · not submitted"
  CloudAttachmentSubmissionState.PREPARING -> "Preparing…"
  CloudAttachmentSubmissionState.SUBMITTED -> "Submitted · waiting for response"
  CloudAttachmentSubmissionState.COMPLETED -> "Completed"
  CloudAttachmentSubmissionState.FAILED -> "Failed before submission · safe to retry"
  CloudAttachmentSubmissionState.UNCERTAIN -> "Outcome uncertain · not resent"
}

internal fun isCloudTurnRetry(
  transcribedSubmissions: Set<Pair<String, List<String>>>,
  submissionKey: Pair<String, List<String>>,
): Boolean = submissionKey in transcribedSubmissions

internal fun shouldAppendCloudUserMessage(
  prompt: String,
  alreadyInTranscript: Boolean,
): Boolean = prompt.isNotBlank() && !alreadyInTranscript

internal fun updateCloudAttachmentStates(
  attachments: List<CloudPendingAttachment>,
  attachmentIds: Set<String>,
  state: CloudAttachmentSubmissionState,
): List<CloudPendingAttachment> = attachments.map { attachment ->
  if (attachment.id in attachmentIds) attachment.copy(submissionState = state) else attachment
}

/**
 * Cloud sessions use the same message-body renderers and history drawer as local Gemma sessions.
 * Runtime/model ownership remains provider-native: this screen never creates a local Model or
 * invokes LiteRT. Unsupported local-only controls are not represented as working cloud features.
 */
@Composable
internal fun CloudAttachmentPreview(
  selected: CloudPendingAttachment,
  onRemove: () -> Unit,
) {
  if (selected.imagePreview != null) {
    Box(contentAlignment = Alignment.TopEnd) {
      Image(
        bitmap = selected.imagePreview.asImageBitmap(),
        contentDescription = "Preview of ${selected.displayName}",
        modifier = Modifier.height(80.dp)
          .shadow(2.dp, shape = RoundedCornerShape(8.dp))
          .clip(RoundedCornerShape(8.dp))
          .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
      )
      Box(
        modifier = Modifier.offset(x = 10.dp, y = (-10).dp)
          .clip(CircleShape)
          .background(MaterialTheme.colorScheme.surface)
          .border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape)
          .clickable { onRemove() },
      ) {
        Icon(
          Icons.Rounded.Close,
          contentDescription = "Remove ${selected.displayName}",
          modifier = Modifier.padding(3.dp).size(16.dp),
        )
      }
    }
  } else if (selected.audioClip != null) {
    Row(
      modifier = Modifier.clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 8.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Column(modifier = Modifier.widthIn(max = 140.dp)) {
        Text(selected.displayName, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        Text(
          cloudAttachmentStatusLabel(selected.submissionState),
          style = MaterialTheme.typography.labelSmall,
          color = if (selected.submissionState == CloudAttachmentSubmissionState.FAILED) {
            MaterialTheme.colorScheme.error
          } else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
      AudioPlaybackPanel(
        audioData = selected.audioClip.audioData,
        sampleRate = selected.audioClip.sampleRate,
        isRecording = false,
      )
      IconButton(onClick = onRemove) {
        Icon(Icons.Rounded.Close, contentDescription = "Remove ${selected.displayName}")
      }
    }
  } else {
    Row(
      modifier = Modifier.clip(RoundedCornerShape(12.dp))
        .background(MaterialTheme.colorScheme.surfaceContainer).padding(6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = if (selected.mimeType.startsWith("audio/")) Icons.Rounded.AudioFile
          else Icons.AutoMirrored.Rounded.Article,
        contentDescription = "${selected.mimeType} attachment",
        modifier = Modifier.size(32.dp),
      )
      Column(modifier = Modifier.widthIn(max = 180.dp)) {
        Text(selected.displayName, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        Text(
          "${cloudAttachmentStatusLabel(selected.submissionState)} · ${selected.mimeType}",
          style = MaterialTheme.typography.labelSmall,
          color = if (selected.submissionState == CloudAttachmentSubmissionState.FAILED) {
            MaterialTheme.colorScheme.error
          } else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
      IconButton(onClick = onRemove) {
        Icon(Icons.Rounded.Close, contentDescription = "Remove ${selected.displayName}")
      }
    }
  }
}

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
  var showCloudOperationMenu by remember { mutableStateOf(false) }
  var showMcpManagerSheet by remember { mutableStateOf(false) }
  var showCloudSettingsDialog by remember { mutableStateOf(false) }
  val identity = selection.identity
  val transientScopeKey = cloudChatTransientScopeKey(identity.storageKey, task.id)
  val providerLabel = when (selection.model.provider) {
    CloudProvider.GEMINI_DEVELOPER -> "Gemini"
    CloudProvider.OPENROUTER -> "OpenRouter"
  }
  val dataStoreRepository = checkNotNull(viewModel.dataStoreRepository)
  val cloudDiscovery = CloudCapabilityDiscoveryEngine()
  val cloudChatInterface = cloudChatEntryPointForTask(task.id)
  val requiredInterfaceOperation = cloudChatInterface?.let(::cloudOperationForInterface)
  val requiredMediaModality = requiredInterfaceOperation?.inputModality
  val modelOperationSupport = CloudOperationProjection.project(selection.model).operationSupport
  val supportedAttachmentModalities = CloudOperation.entries
    .filter { operation ->
      modelOperationSupport[operation]?.gallerySupported == true &&
        (requiredMediaModality == null || operation.inputModality == requiredMediaModality)
    }
    .mapNotNull { it.inputModality }
    .toSet()
  val attachmentMimeTypes = selection.model.capabilities.attachmentMimeTypes().filter { mimeType ->
    attachmentModalityForMimeType(mimeType) in supportedAttachmentModalities
  }
  var cloudTemperature by remember(selection) { mutableStateOf<Float?>(null) }
  val cloudOutputTokenLimit = (selection.model.capabilities.maxOutputTokens ?: 8192L)
    .coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
  val cloudThinkingOptions = selection.model.capabilities.thinkingLevels
  val cloudThinkingProviderDefault = stringResource(R.string.cloud_thinking_level_provider_default)
  var cloudThinkingLevel by remember(selection) { mutableStateOf<CloudThinkingLevel?>(null) }
  val cloudInterfaceEligibility = cloudChatInterface?.let {
    cloudDiscovery.discoverInterface(selection.model, it)
  }
  val cloudConversationSupported = cloudInterfaceEligibility?.eligible == true
  val cloudInterfaceIneligibilityReason = cloudInterfaceEligibility
    ?.takeUnless { it.eligible }
    ?.diagnosticSummary
    ?.takeIf(String::isNotBlank)
  val cloudAgentToolsSupported = cloudDiscovery.supportsFunctionCalling(selection.model)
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
  var cloudImageViewerImages by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
  var cloudImageViewerStartIndex by remember { mutableStateOf(0) }
  var showCloudImageViewer by remember { mutableStateOf(false) }
  val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
  val scope = rememberCoroutineScope()
  val ttsController = rememberChatTtsController(context)
  val asrDictationViewModel =
    if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) rememberChatAsrDictationViewModel(context) else null
  val asrDictationUiState = asrDictationViewModel?.uiState?.collectAsState()?.value
  val softwareKeyboardController = LocalSoftwareKeyboardController.current
  val pendingCloudAttachments = remember(transientScopeKey) {
    mutableStateListOf<CloudPendingAttachment>()
  }
  var selectedCloudOperation by remember(selection, task.id) {
    mutableStateOf(
      requiredInterfaceOperation ?: CloudOperation.TEXT_CONVERSATION,
    )
  }
  val transcriptedCloudSubmissions = remember(transientScopeKey) {
    mutableSetOf<Pair<String, List<String>>>()
  }
  var cloudSubmissionInProgress by remember(transientScopeKey) { mutableStateOf(false) }
  var cloudTurnUncertain by remember(transientScopeKey) { mutableStateOf(false) }
  val transcriptedAttachmentIds = remember(transientScopeKey) { mutableSetOf<String>() }
  var cloudAttachmentError by remember(transientScopeKey) { mutableStateOf<String?>(null) }
  var cloudVoiceInputError by remember(transientScopeKey) { mutableStateOf<String?>(null) }
  var cloudShowMetrics by remember(identity.storageKey) { mutableStateOf(false) }
  var cloudShowAudioRecorder by remember(transientScopeKey) { mutableStateOf(false) }
  var cloudShowTextInputHistory by remember(transientScopeKey) { mutableStateOf(false) }
  var cloudShowCameraCapture by remember(transientScopeKey) { mutableStateOf(false) }
  var cloudDeniedPermission by remember(transientScopeKey) { mutableStateOf<PermissionAccessKind?>(null) }
  val cloudInputHistory = modelManagerViewModel?.uiState?.collectAsState()?.value?.textInputHistory.orEmpty()

  fun addCloudAttachment(uri: Uri) {
    scope.launch {
      cloudAttachmentError = null
      try {
        val mimeType = context.contentResolver.getType(uri).orEmpty()
        if (!cloudAttachmentMimeTypeIsSupported(mimeType, supportedAttachmentModalities)) {
          val modality = com.google.ai.edge.gallery.data.cloud.attachmentModalityForMimeType(mimeType)
          cloudAttachmentError = if (modality == null) {
            "That file type is not supported. Choose a supported image, audio, video, or PDF file."
          } else {
            "Gallery has no verified, tested ${modality.name.lowercase()} operation for ${selection.model.displayName}."
          }
          return@launch
        }
        val displayName = withContext(Dispatchers.IO) {
          context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Attached media"
        val modality = com.google.ai.edge.gallery.data.cloud.attachmentModalityForMimeType(mimeType)
        // Audio clips are read into a bounded, ephemeral Cloud handoff at send time and are
        // deliberately not retained for restored-history replay. Keep their URI grant transient.
        if (modality != com.google.ai.edge.gallery.data.cloud.ModelModality.AUDIO) {
          runCatching {
            context.contentResolver.takePersistableUriPermission(
              uri,
              android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
          }
        }
        val preview = if (modality == com.google.ai.edge.gallery.data.cloud.ModelModality.IMAGE) {
          withContext(Dispatchers.IO) { decodeSampledBitmapFromUri(context, uri, 512, 512) }
        } else null
        val audioDurationMillis =
          if (modality == com.google.ai.edge.gallery.data.cloud.ModelModality.AUDIO) {
            withContext(Dispatchers.IO) { readCloudAudioDurationMillis(context, uri) }
          } else {
            null
          }
        if (
          cloudChatInterface == CloudGalleryInterface.AUDIO_SCRIBE &&
          modality == com.google.ai.edge.gallery.data.cloud.ModelModality.AUDIO
        ) {
          val existingAudioClipCount = pendingCloudAttachments.count {
            attachmentModalityForMimeType(it.mimeType) == ModelModality.AUDIO
          }
          cloudAudioAttachmentValidationError(existingAudioClipCount, audioDurationMillis)?.let {
            cloudAttachmentError = it
            return@launch
          }
        }
        val attachment = when (modality) {
          com.google.ai.edge.gallery.data.cloud.ModelModality.IMAGE ->
            Attachment.ImageUri(uri.toString(), displayName, mimeType)
          com.google.ai.edge.gallery.data.cloud.ModelModality.AUDIO ->
            Attachment.AudioUri(uri.toString(), displayName, mimeType, audioDurationMillis)
          else -> Attachment.File(uri.toString(), mimeType, displayName)
        }
        pendingCloudAttachments.add(CloudPendingAttachment(attachment, displayName, mimeType, preview))
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        cloudAttachmentError = "The selected file could not be opened. Choose it again or try another file."
      }
    }
  }

  val cloudDocumentPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) addCloudAttachment(uri)
  }
  val cloudAlbumPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickMultipleVisualMedia(),
  ) { uris -> uris.forEach(::addCloudAttachment) }
  val cloudCameraPermission = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
  ) { granted ->
    PermissionAccessTracker.onPermissionResult(context, Manifest.permission.CAMERA, granted)
    if (granted) cloudShowCameraCapture = true
    else cloudDeniedPermission = PermissionAccessKind.CAMERA
  }
  val cloudAudioPermission = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
  ) { granted ->
    PermissionAccessTracker.onPermissionResult(context, Manifest.permission.RECORD_AUDIO, granted)
    if (granted) cloudShowAudioRecorder = true
    else cloudDeniedPermission = PermissionAccessKind.MICROPHONE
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
  DisposableEffect(viewModel, selection, task.id) {
    onDispose {
      ttsController?.stop()
      pendingCloudAttachments.clear()
      transcriptedCloudSubmissions.clear()
      transcriptedAttachmentIds.clear()
      // Cloud sessions own no LiteRT model instance; this releases the optional agent session.
      viewModel.runtimeExecutor.cleanUp(onDone = {})
    }
  }

  fun initialize(session: ChatSessionProto? = null, useCurrentCapabilities: Boolean = false) {
    cloudSubmissionInProgress = false
    cloudTurnUncertain = false
    transcriptedCloudSubmissions.clear()
    transcriptedAttachmentIds.clear()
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

  val sendCloudPrompt: (String, Boolean, Boolean) -> Unit =
    remember(selection, identity, viewModel, task.id, requiredInterfaceOperation) { send@{ rawPrompt, forceNewTurn, includePendingAttachments ->
    val prompt = rawPrompt.trim()
    val selectedAttachments = if (includePendingAttachments) {
      pendingCloudAttachments
        .filter { it.submissionState != CloudAttachmentSubmissionState.COMPLETED }
        .toList()
    } else emptyList()
    val attachmentModalities = selectedAttachments.mapNotNull {
      attachmentModalityForMimeType(it.mimeType)
    }.toSet()
    val resolvedSelectedOperation = if (cloudChatInterface == CloudGalleryInterface.ASK_IMAGE) {
      val available = cloudAskImageOperationChoices(
        operations = cloudOperationsForInterface(CloudGalleryInterface.ASK_IMAGE),
        hasImageAttachments = ModelModality.IMAGE in attachmentModalities,
        isSupported = { modelOperationSupport[it]?.gallerySupported == true },
      )
      resolveAskImageOperationSelection(
        askImageOperationForCloud(selectedCloudOperation),
        askImageOperationsForCloud(available),
      )?.let(::cloudOperationForAskImage)
    } else selectedCloudOperation
    val requestedOperation = if (selectedAttachments.isEmpty()) {
      when {
        requiredInterfaceOperation == CloudOperation.TEXT_CONVERSATION -> CloudOperation.TEXT_CONVERSATION
        resolvedSelectedOperation != null &&
          resolvedSelectedOperation in cloudOperationsForInterface(cloudChatInterface ?: CloudGalleryInterface.AI_CHAT) &&
          (resolvedSelectedOperation?.inputModality == null ||
            (cloudChatInterface == CloudGalleryInterface.ASK_IMAGE &&
              resolvedSelectedOperation == CloudOperation.IMAGE_GENERATION)) &&
          modelOperationSupport[resolvedSelectedOperation]?.gallerySupported == true -> resolvedSelectedOperation
        else -> {
          cloudAttachmentError = when (requiredInterfaceOperation) {
            CloudOperation.IMAGE_UNDERSTANDING -> "Attach an image or select a supported image-generation operation."
            CloudOperation.AUDIO_TRANSCRIPTION -> "Attach or record audio, or select a supported audio-generation operation."
            CloudOperation.VIDEO_ANALYSIS -> "Attach a video or select a supported video-generation operation."
            else -> "Attach the media required by this Cloud interface before sending."
          }
          return@send
        }
      }
    } else {
      resolvedSelectedOperation?.takeIf { operation ->
        attachmentModalities.size == 1 &&
          operation.inputModality == attachmentModalities.single() &&
          modelOperationSupport[operation]?.gallerySupported == true
      }
    }
    if (requestedOperation == null) {
      cloudAttachmentError = if (attachmentModalities.size != 1) {
        "Choose attachments from one media type at a time, then select an explicitly supported operation. No request was sent."
      } else {
        "Select a supported operation for the attached media before sending. No request was sent."
      }
      return@send
    }
    val attachmentIds = selectedAttachments.map { it.id }
    val submissionKey = prompt to attachmentIds
    val isRetry = !forceNewTurn && isCloudTurnRetry(transcriptedCloudSubmissions, submissionKey)
    if (cloudTurnUncertain) {
      cloudAttachmentError = "This turn's outcome is uncertain. It was not resent; start a new chat before sending another request."
      return@send
    }
    if (cloudSubmissionInProgress || uiState.inProgress) return@send
    val attachments = selectedAttachments.map { selected ->
      selected.audioClip?.let { clip ->
        Attachment.AudioBytes(
          com.google.ai.edge.gallery.ui.common.chat.ChatMessageAudioClip(
            audioData = clip.audioData,
            sampleRate = clip.sampleRate,
            side = ChatSide.USER,
          ).genByteArrayForWav(),
          displayName = selected.displayName,
          mimeType = selected.mimeType,
          durationMillis = recordedAudioDurationMillis(clip),
        )
      } ?: selected.attachment
    }
    cloudAttachmentError = null
    if (prompt.isNotBlank()) modelManagerViewModel?.addTextInputHistory(prompt)
    val effectivePrompt = prompt.ifBlank { "Please analyze the attached media." }
    if (shouldAppendCloudUserMessage(prompt, alreadyInTranscript = isRetry)) {
      viewModel.addMessage(identity, ChatMessageText(content = prompt, side = ChatSide.USER))
    }
    if (!forceNewTurn) transcriptedCloudSubmissions += submissionKey
    selectedAttachments.filter { it.id !in transcriptedAttachmentIds }.forEach { selected ->
      if (selected.audioClip != null) {
        viewModel.addMessage(
          identity,
          com.google.ai.edge.gallery.ui.common.chat.ChatMessageAudioClip(
            audioData = selected.audioClip.audioData,
            sampleRate = selected.audioClip.sampleRate,
            side = ChatSide.USER,
          ),
        )
      } else when (val attachment = selected.attachment) {
        is Attachment.ImageUri -> {
          val preview = selected.imagePreview
          if (preview != null) {
            viewModel.addMessage(
              identity,
              ChatMessageImage(
                bitmaps = listOf(preview),
                imageBitMaps = listOf(preview.asImageBitmap()),
                side = ChatSide.USER,
                maxSize = (screenWidthDp * 0.8).toInt(),
              ),
            )
          } else {
            viewModel.addMessage(
              identity,
              ChatMessageFile(
                name = selected.displayName,
                content = "[Attached media: ${selected.displayName}]",
                uri = Uri.parse(attachment.uri),
              ),
            )
          }
        }
        is Attachment.AudioUri,
        is Attachment.File -> {
          val uriString = when (attachment) {
            is Attachment.AudioUri -> attachment.uri
            is Attachment.File -> attachment.path
          }
          viewModel.addMessage(
            identity,
            ChatMessageFile(
              name = selected.displayName,
              content = "[Attached media: ${selected.displayName}]",
              uri = Uri.parse(uriString),
            ),
          )
        }
        is Attachment.AudioBytes -> viewModel.addMessage(
          identity,
          com.google.ai.edge.gallery.ui.common.chat.ChatMessageAudioClip(
            audioData = attachment.audioBytes,
            sampleRate = com.google.ai.edge.gallery.data.SAMPLE_RATE,
            side = ChatSide.USER,
          ),
        )
        is Attachment.ImageBitmap -> {
          val preview = selected.imagePreview ?: attachment.bitmap
          viewModel.addMessage(
            identity,
            ChatMessageImage(
              bitmaps = listOf(preview),
              imageBitMaps = listOf(preview.asImageBitmap()),
              side = ChatSide.USER,
              maxSize = (screenWidthDp * 0.8).toInt(),
            ),
          )
        }
      }
      transcriptedAttachmentIds += selected.id
    }
    cloudSubmissionInProgress = true
    val activeAttachmentIds = selectedAttachments.mapTo(mutableSetOf()) { it.id }
    updateCloudAttachmentStates(
      pendingCloudAttachments,
      activeAttachmentIds,
      CloudAttachmentSubmissionState.PREPARING,
    ).forEachIndexed { index, attachment -> pendingCloudAttachments[index] = attachment }
    viewModel.generateCloudResponse(
      selection = selection,
      input = effectivePrompt,
      attachments = attachments,
      operation = requestedOperation,
      onSubmitted = {
        updateCloudAttachmentStates(
          pendingCloudAttachments,
          activeAttachmentIds,
          CloudAttachmentSubmissionState.SUBMITTED,
        ).forEachIndexed { index, attachment -> pendingCloudAttachments[index] = attachment }
      },
      onDone = {
        input = ""
      },
      onError = { error ->
        Log.e("CloudChatScreen", error)
      },
      onTerminal = { outcome ->
        cloudSubmissionInProgress = false
        when (outcome) {
          CloudTurnOutcome.COMPLETED -> {
            updateCloudAttachmentStates(
              pendingCloudAttachments,
              activeAttachmentIds,
              CloudAttachmentSubmissionState.COMPLETED,
            ).forEachIndexed { index, attachment -> pendingCloudAttachments[index] = attachment }
            transcriptedCloudSubmissions.remove(submissionKey)
            cloudTurnUncertain = false
          }
          CloudTurnOutcome.FAILED -> {
            updateCloudAttachmentStates(
              pendingCloudAttachments,
              activeAttachmentIds,
              CloudAttachmentSubmissionState.FAILED,
            ).forEachIndexed { index, attachment -> pendingCloudAttachments[index] = attachment }
            cloudAttachmentError = if (selectedAttachments.isEmpty()) {
              "The request failed definitively. Review the provider error above before trying again."
            } else {
              "The attachment was preserved. Review the provider error above before trying again."
            }
          }
          CloudTurnOutcome.UNCERTAIN -> {
            cloudTurnUncertain = true
            cloudAttachmentError = "The request may have reached the provider. It was not resent; start a new chat to avoid duplicate effects."
            updateCloudAttachmentStates(
              pendingCloudAttachments,
              activeAttachmentIds,
              CloudAttachmentSubmissionState.UNCERTAIN,
            ).forEachIndexed { index, attachment -> pendingCloudAttachments[index] = attachment }
          }
        }
      },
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
    onSendTranscriptMessage = { transcript -> sendCloudPrompt(transcript, false, true) },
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
          .consumeWindowInsets(padding)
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
          if (initialized || initializationError == null) {
            CloudChatEmptyConversationState(
              modelName = selection.model.displayName,
              isAgentChat = task.id == BuiltInTaskId.LLM_AGENT_CHAT,
              initialized = initialized,
              isAskImageChat = task.id == BuiltInTaskId.LLM_ASK_IMAGE,
              modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {

            }
          } else {
            Spacer(modifier = Modifier.weight(1f))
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
                  onImageClicked = { bitmaps, selectedIndex ->
                    cloudImageViewerImages = bitmaps
                    cloudImageViewerStartIndex = selectedIndex
                    showCloudImageViewer = bitmaps.isNotEmpty()
                  },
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
                  onRunAgain = { sendCloudPrompt(message.content, true, false) },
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
        // Persistent Native Commands action sits above the composer, first in the prompt row.
        if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) {
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
              .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            NativeCommandsPromptButton(
              enabled = initialized && !uiState.inProgress && !uiState.isResettingSession,
              onClick = { showNativeCommandsSheet = true },
            )
            cloudInferenceMetrics?.let {
              OutlinedButton(
                onClick = { cloudShowMetrics = !cloudShowMetrics },
                modifier = Modifier.testTag("cloud_usage_context_toggle"),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              ) {
                Text("Cloud LLM's log")
                Icon(
                  imageVector = if (cloudShowMetrics) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                  contentDescription = if (cloudShowMetrics) "Hide Cloud LLM's log" else "Show Cloud LLM's log",
                  modifier = Modifier.padding(start = 4.dp),
                )
              }
            }
            if (messages.isEmpty() && skillManagerViewModel != null) {
              for (promptChip in getTryOutChips(context)) {
                if (promptChip.skillName == "learn-something-new") continue
                FilledTonalButton(
                  enabled = initialized && !uiState.isResettingSession && cloudAgentToolsSupported,
                  onClick = {
                    if (skillManagerViewModel.isSkillSelected(promptChip.skillName)) {
                      sendCloudPrompt(promptChip.prompt, false, true)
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
        }

        cloudInferenceMetrics?.let { metrics ->
          if (task.id != BuiltInTaskId.LLM_AGENT_CHAT) {
            OutlinedButton(
              onClick = { cloudShowMetrics = !cloudShowMetrics },
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .testTag("cloud_usage_context_toggle"),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
              Text("Cloud LLM's log", modifier = Modifier.weight(1f))
              Icon(
                imageVector = if (cloudShowMetrics) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (cloudShowMetrics) "Hide Cloud LLM's log" else "Show Cloud LLM's log",
              )
            }
          }
          AnimatedVisibility(
            visible = cloudShowMetrics,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
          ) {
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
        }
        if (pendingCloudAttachments.isNotEmpty() || (cloudChatInterface != null && cloudChatInterface in setOf(
            CloudGalleryInterface.ASK_IMAGE, CloudGalleryInterface.AUDIO_SCRIBE, CloudGalleryInterface.VIDEO_MOMENT,
          ))) {
          val modalities = pendingCloudAttachments.mapNotNull {
            attachmentModalityForMimeType(it.mimeType)
          }.toSet()
          val interfaceOperations = if (cloudChatInterface == CloudGalleryInterface.AUDIO_SCRIBE) {
            selection.model.audioScribeOperations().map { it.cloudOperation }
          } else {
            cloudOperationsForInterface(cloudChatInterface ?: CloudGalleryInterface.AI_CHAT)
          }
          val operationChoices =
            if (cloudChatInterface == CloudGalleryInterface.ASK_IMAGE) {
              cloudAskImageOperationChoices(
                operations = interfaceOperations,
                hasImageAttachments = modalities.isNotEmpty(),
                isSupported = { operation ->
                  modelOperationSupport[operation]?.gallerySupported == true
                },
              )
            } else if (modalities.isEmpty()) {
              interfaceOperations.filter { operation ->
                operation.inputModality == null &&
                  modelOperationSupport[operation]?.gallerySupported == true
              }
            } else if (modalities.size == 1) {
              interfaceOperations.filter { operation ->
                operation.inputModality == modalities.single() &&
                  modelOperationSupport[operation]?.gallerySupported == true
              }
            } else emptyList()
          if (cloudChatInterface == CloudGalleryInterface.ASK_IMAGE) {
            val askImageChoices = askImageOperationsForCloud(operationChoices)
            LaunchedEffect(askImageChoices, selectedCloudOperation) {
              resolveAskImageOperationSelection(
                askImageOperationForCloud(selectedCloudOperation),
                askImageChoices,
              )?.let { selectedCloudOperation = cloudOperationForAskImage(it) }
            }
            if (shouldShowCloudAskImageOperationSelector(operationChoices)) {
              AskImageOperationSelector(
                selectedOperation = resolveAskImageOperationSelection(
                  askImageOperationForCloud(selectedCloudOperation),
                  askImageChoices,
                ),
                availableOperations = askImageChoices,
                enabled = initialized && !uiState.inProgress && !uiState.isResettingSession,
                onOperationSelected = { operation ->
                  selectedCloudOperation = cloudOperationForAskImage(operation)
                  cloudAttachmentError = null
                },
                modifier = Modifier.fillMaxWidth(),
              )
            }
          } else {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text("Operation", style = MaterialTheme.typography.labelMedium)
              Box {
                OutlinedButton(
                  onClick = { showCloudOperationMenu = true },
                  enabled = operationChoices.isNotEmpty() && initialized &&
                    !uiState.inProgress && !uiState.isResettingSession,
                ) {
                  Text(
                    operationChoices.firstOrNull { it == selectedCloudOperation }?.label()
                      ?: "Select supported operation"
                  )
                }
                DropdownMenu(
                  expanded = showCloudOperationMenu,
                  onDismissRequest = { showCloudOperationMenu = false },
                ) {
                  operationChoices.forEach { operation ->
                    DropdownMenuItem(
                      text = { Text(operation.label()) },
                      onClick = {
                        selectedCloudOperation = operation
                        showCloudOperationMenu = false
                        cloudAttachmentError = null
                      },
                    )
                  }
                }
              }
            }
          }
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            pendingCloudAttachments.forEach { selected ->
              CloudAttachmentPreview(
                selected = selected,
                onRemove = { pendingCloudAttachments.remove(selected) },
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
            } else if (cloudShowAudioRecorder) {
              AudioRecorderPanel(
                task = task,
                onAmplitudeChanged = {},
                onSendAudioClip = { audioData ->
                  val clip = AudioClip(audioData = audioData, sampleRate = SAMPLE_RATE)
                  val durationMillis = recordedAudioDurationMillis(clip)
                  val existingAudioClipCount = pendingCloudAttachments.count {
                    attachmentModalityForMimeType(it.mimeType) == ModelModality.AUDIO
                  }
                  val validationError =
                    if (cloudChatInterface == CloudGalleryInterface.AUDIO_SCRIBE) {
                      cloudAudioAttachmentValidationError(existingAudioClipCount, durationMillis)
                    } else {
                      null
                    }
                  if (validationError != null) {
                    cloudAttachmentError = validationError
                  } else {
                    val message = com.google.ai.edge.gallery.ui.common.chat.ChatMessageAudioClip(
                      audioData = clip.audioData,
                      sampleRate = clip.sampleRate,
                      side = ChatSide.USER,
                    )
                    pendingCloudAttachments.add(
                      CloudPendingAttachment(
                        attachment = Attachment.AudioBytes(
                          message.genByteArrayForWav(),
                          durationMillis = durationMillis,
                        ),
                        displayName = "Recorded audio clip.wav",
                        mimeType = "audio/wav",
                        audioClip = clip,
                      )
                    )
                  }
                  cloudShowAudioRecorder = false
                },
                onClose = { cloudShowAudioRecorder = false },
              )
            } else {
              SharedChatComposerSurface(
                modifier = if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) {
                  Modifier.padding(horizontal = 12.dp).padding(vertical = 8.dp).testTag("cloud_agent_composer")
                } else {
                  Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(vertical = 8.dp)
                },
              ) {
                if (!cloudConversationSupported) {
                  Text(
                    text = cloudInterfaceIneligibilityReason?.let {
                      "This model cannot be used here: $it"
                    } ?: "This model is not verified for this interface. Return to the Cloud model picker and choose a compatible model.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                  )
                }
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  SharedChatComposerTextField(
                    value = input,
                    onValueChange = { input = it },
                    enabled = initialized && !uiState.isResettingSession && cloudConversationSupported,
                    onImeSend = {
                      softwareKeyboardController?.hide()
                      sendCloudPrompt(input, false, true)
                    },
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
                    if (attachmentMimeTypes.isNotEmpty() || (task.id == BuiltInTaskId.LLM_AGENT_CHAT && modelManagerViewModel != null)) {
                      Box {
                        OutlinedIconButton(
                          enabled = initialized && !uiState.inProgress && !uiState.isResettingSession && cloudConversationSupported,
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
                          if (com.google.ai.edge.gallery.data.cloud.ModelModality.IMAGE in supportedAttachmentModalities) {
                            DropdownMenuItem(
                              text = { Text("Take a Picture") },
                              leadingIcon = { Icon(Icons.Rounded.PhotoCamera, contentDescription = null) },
                              onClick = {
                                showCloudAttachmentMenu = false
                                when {
                                  PermissionAccessTracker.isPermissionGranted(context, PermissionAccessKind.CAMERA) ->
                                    cloudShowCameraCapture = true
                                  PermissionAccessTracker.isPermissionDenied(context, PermissionAccessKind.CAMERA) ->
                                    cloudDeniedPermission = PermissionAccessKind.CAMERA
                                  else -> cloudCameraPermission.launch(Manifest.permission.CAMERA)
                                }
                              },
                            )
                            DropdownMenuItem(
                              text = { Text("Pick from Album") },
                              leadingIcon = { Icon(Icons.Rounded.Photo, contentDescription = null) },
                              onClick = {
                                showCloudAttachmentMenu = false
                                cloudAlbumPicker.launch(
                                  PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                              },
                            )
                          }
                          if (com.google.ai.edge.gallery.data.cloud.ModelModality.AUDIO in supportedAttachmentModalities) {
                            DropdownMenuItem(
                              text = { Text("Record Audio Clip") },
                              leadingIcon = { Icon(Icons.Rounded.Mic, contentDescription = null) },
                              onClick = {
                                showCloudAttachmentMenu = false
                                when {
                                  PermissionAccessTracker.isPermissionGranted(context, PermissionAccessKind.MICROPHONE) ->
                                    cloudShowAudioRecorder = true
                                  PermissionAccessTracker.isPermissionDenied(context, PermissionAccessKind.MICROPHONE) ->
                                    cloudDeniedPermission = PermissionAccessKind.MICROPHONE
                                  else -> cloudAudioPermission.launch(Manifest.permission.RECORD_AUDIO)
                                }
                              },
                            )
                          }
                          DropdownMenuItem(
                            text = { Text("Input history") },
                            leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null) },
                            onClick = {
                              showCloudAttachmentMenu = false
                              cloudShowTextInputHistory = true
                            },
                          )
                          if (attachmentMimeTypes.isNotEmpty()) {
                            DropdownMenuItem(
                              text = { Text("Pick file") },
                              leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Article, contentDescription = null) },
                              onClick = {
                                showCloudAttachmentMenu = false
                                cloudDocumentPicker.launch(attachmentMimeTypes.toTypedArray())
                              },
                            )
                          }
                        }
                      }
                    }
                    if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) {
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
                    sendEnabled = initialized && cloudConversationSupported && (input.isNotBlank() || pendingCloudAttachments.any { it.submissionState != CloudAttachmentSubmissionState.COMPLETED }) && !uiState.inProgress && !uiState.isResettingSession && !cloudTurnUncertain && !cloudSubmissionInProgress,
                    containerColor = if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) {
                      getTaskIconColor(task)
                    } else {
                      MaterialTheme.colorScheme.primary
                    },
                    onStop = { viewModel.stopCloudResponse(selection) },
                    onSend = { sendCloudPrompt(input, false, true) },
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
      }
  }
  }

  if (cloudShowCameraCapture) {
    CloudCameraCaptureSheet(
      onCaptured = { bitmap ->
        pendingCloudAttachments.add(
          CloudPendingAttachment(
            attachment = Attachment.ImageBitmap(bitmap),
            displayName = "Captured image.png",
            mimeType = "image/png",
            imagePreview = bitmap,
          )
        )
        cloudShowCameraCapture = false
      },
      onDismiss = { cloudShowCameraCapture = false },
      onCaptureError = { cloudAttachmentError = "Camera capture failed. Try again." },
    )
  }

  cloudDeniedPermission?.let { deniedKind ->
    PermissionDeniedDialog(
      kind = deniedKind,
      onDismiss = { cloudDeniedPermission = null },
    )
  }

  if (cloudShowTextInputHistory) {
    TextInputHistorySheet(
      history = cloudInputHistory,
      onHistoryItemClicked = { item ->
        modelManagerViewModel?.promoteTextInputHistoryItem(item)
        cloudShowTextInputHistory = false
        sendCloudPrompt(item, false, true)
      },
      onHistoryItemDeleted = { modelManagerViewModel?.deleteTextInputHistory(it) },
      onHistoryItemsDeleteAll = { modelManagerViewModel?.clearTextInputHistory() },
      onDismissed = { cloudShowTextInputHistory = false },
    )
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

  if (showCloudImageViewer) {
    Dialog(
      onDismissRequest = { showCloudImageViewer = false },
      properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
      val pagerState = rememberPagerState(
        initialPage = cloudImageViewerStartIndex,
        pageCount = { cloudImageViewerImages.size },
      )
      Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.95f))) {
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
          ZoomableImage(
            bitmap = cloudImageViewerImages[page].asImageBitmap(),
            pagerState = pagerState,
            modifier = Modifier.fillMaxSize(),
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(16.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(
            onClick = { showCloudImageViewer = false },
            modifier = Modifier.testTag("cloud_image_preview_close"),
          ) {
            Icon(
              Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = stringResource(R.string.close),
              tint = Color.White,
            )
          }
          Text(
            text = "${pagerState.currentPage + 1} / ${cloudImageViewerImages.size}",
            color = Color.White,
            modifier = Modifier.semantics { contentDescription = "Cloud image preview page" },
          )
        }
      }
    }
  }

  if (showNativeCommandsSheet) {
    ModalBottomSheet(onDismissRequest = { showNativeCommandsSheet = false }) {
      NativeCommandSuggestions(
        enabled = initialized && !uiState.isResettingSession && !cloudSubmissionInProgress,
        onCommandSelected = { prompt ->
          sendCloudPrompt(prompt, true, false)
          showNativeCommandsSheet = false
        },
      )
    }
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
