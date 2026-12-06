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

package com.google.ai.edge.gallery.customtasks.agentchat

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.MaterialTheme
import com.google.ai.edge.gallery.R
import com.google.ai.edge.gallery.tools.*
import com.google.ai.edge.gallery.ui.common.tts.TtsPlaybackController
import kotlinx.coroutines.channels.ReceiveChannel

/**
 * Approval surface for cloud Agent sessions. Tool execution remains in the native coordinator;
 * this host only completes the exact approval requests emitted through the shared action channel.
 * Actions without a cloud-capable UI handler fail closed rather than being silently accepted.
 */
@Composable
fun CloudAgentApprovalHost(
  actionChannel: ReceiveChannel<ToolAction>?,
  mcpManagerViewModel: McpManagerViewModel,
  ttsController: TtsPlaybackController?,
) {
  var mcpAction by remember { mutableStateOf<AskMcpToolCallPermissionAction?>(null) }
  var nativeAction by remember { mutableStateOf<AskNativeCapabilityPermissionAction?>(null) }
  var shellAction by remember { mutableStateOf<AskShellCommandPermissionAction?>(null) }
  var artifactAction by remember { mutableStateOf<AskArtifactGenerationPermissionAction?>(null) }
  var remoteImageAction by remember { mutableStateOf<AskRemoteImageGenerationPermissionAction?>(null) }

  LaunchedEffect(actionChannel) {
    val channel = actionChannel ?: return@LaunchedEffect
    for (action in channel) {
      when (action) {
        is AskNativeCapabilityPermissionAction -> {
          nativeAction = action
          action.result.await()
          nativeAction = null
        }
        is AskShellCommandPermissionAction -> {
          shellAction = action
          action.result.await()
          shellAction = null
        }
        is AskArtifactGenerationPermissionAction -> {
          artifactAction = action
          action.result.await()
          artifactAction = null
        }
        is AskRemoteImageGenerationPermissionAction -> {
          remoteImageAction = action
          action.result.await()
          remoteImageAction = null
        }
        is AskMcpToolCallPermissionAction -> {
          mcpAction = action
          action.result.await()
          mcpAction = null
        }
        is RequestPermissionToolAction -> action.result.complete(false)
        is AskInfoToolAction -> action.result.complete("")
        is AuthenticateBiometricToolAction -> action.result.complete(null)
        is CapturePhotoToolAction -> action.result.complete(false)
        is OpenDocumentTreeToolAction -> action.result.complete(null)
        is PlayMediaToolAction -> action.result.complete(false)
        is SpeakTextToolAction -> {
          val controller = ttsController
          if (controller != null && controller.isAvailable) {
            controller.startPlayback(
              messageId = "cloud-agent-speech-${System.currentTimeMillis()}",
              text = action.text,
              includeIncompleteTail = true,
              capabilityName = "llm_agent_chat",
            )
            action.result.complete(true)
          } else {
            action.result.complete(false)
          }
        }
        is CallJsToolAction -> action.result.complete("{\"error\":\"This action is not available in cloud Agent chat yet.\"}")
        is ShareContentToolAction -> action.result.complete(false)
        is OpenMediaSessionSettingsToolAction -> action.result.complete(false)
        is OpenAccessibilitySettingsToolAction -> action.result.complete(false)
        is SkillProgressToolAction -> Unit
      }
    }
  }

  mcpAction?.let { action ->
    McpToolCallPermissionDialog(
      toolName = action.toolName,
      argument = action.argument,
      onResult = { result ->
        action.result.complete(result)
        if (result == PermissionResult.ALWAYS_ALLOW) {
          val server = mcpManagerViewModel.uiState.value.mcpServers.firstOrNull { state ->
            state.mcpServer.toolsList.any { it.name == action.toolName }
          }
          server?.mcpServer?.url?.let { url ->
            mcpManagerViewModel.setMcpToolAlwaysAllow(url, action.toolName, true)
          }
        }
      },
    )
  }
  nativeAction?.let { action ->
    NativeCapabilityPermissionDialog(
      capability = action.capability,
      summary = action.summary,
      onResult = { action.result.complete(it) },
    )
  }
  shellAction?.let { action ->
    ShellCommandPermissionDialog(
      backend = action.backend,
      command = action.command,
      workingDirectory = action.workingDirectory,
      timeoutMs = action.timeoutMs,
      maxOutputChars = action.maxOutputChars,
      onResult = { action.result.complete(it) },
    )
  }
  artifactAction?.let { action ->
    ArtifactGenerationPermissionDialog(
      format = action.format,
      fileName = action.fileName,
      destination = action.destination,
      estimatedBytes = action.estimatedBytes,
      overwrite = action.overwrite,
      onResult = { action.result.complete(it) },
    )
  }
  remoteImageAction?.let { action ->
    AlertDialog(
      onDismissRequest = { action.result.complete(false) },
      title = { Text("Allow remote image generation?") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Provider: ${action.providerId}", fontWeight = FontWeight.Bold)
          Text("Prompt: ${action.prompt}")
          Text("Output: ${action.outputMimeType}")
          if (action.sourceImageLabels.isNotEmpty()) {
            Text("Source images: ${action.sourceImageLabels.joinToString()}")
          }
          Text(
            "This sends the displayed prompt and listed source images to the named provider.",
            color = MaterialTheme.colorScheme.error,
          )
        }
      },
      confirmButton = {
        TextButton(onClick = { action.result.complete(true) }) { Text("Allow once") }
      },
      dismissButton = {
        TextButton(onClick = { action.result.complete(false) }) { Text("Deny") }
      },
    )
  }
}
