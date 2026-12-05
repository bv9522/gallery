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

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.ai.edge.gallery.data.BuiltInTaskId
import com.google.ai.edge.gallery.data.Task
import com.google.ai.edge.gallery.data.cloud.ChatModelSelection
import com.google.ai.edge.gallery.data.cloud.identity
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageError
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageText
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageThinking
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageToolResult
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageType
import com.google.ai.edge.gallery.ui.common.chat.ChatSide

/**
 * Minimal text-only cloud chat surface shared by Standard Chat and Agent Chat.
 * The existing rich local ChatView remains unchanged; this surface is used only for provider-native
 * selections and deliberately offers no attachment affordances until multimodal transport exists.
 */
@Composable
fun CloudChatScreen(
  task: Task,
  selection: ChatModelSelection.Cloud,
  viewModel: LlmChatViewModelBase,
  paidOrUnknownCostAcknowledged: Boolean,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val uiState by viewModel.uiState.collectAsState()
  val identity = selection.identity
  val messages = uiState.messagesByModel[identity.storageKey].orEmpty()
  var input by remember { mutableStateOf("") }
  var initializationError by remember { mutableStateOf<String?>(null) }
  var initialized by remember(selection) { mutableStateOf(false) }
  val listState = rememberLazyListState()

  DisposableEffect(viewModel, selection) {
    onDispose {
      // Cloud sessions own no LiteRT model instance; this releases the optional agent session and
      // cancels any outstanding provider request when leaving the cloud route.
      viewModel.runtimeExecutor.cleanUp(onDone = {})
    }
  }

  LaunchedEffect(selection, task.id) {
    initialized = false
    initializationError = null
    viewModel.initializeCloudSession(
      context = context,
      selection = selection,
      task = task,
      systemInstruction = task.defaultSystemPrompt.ifBlank { null },
      paidOrUnknownCostAcknowledged = paidOrUnknownCostAcknowledged,
      onDone = { initialized = true },
      onError = { initializationError = it },
    )
  }
  LaunchedEffect(messages.size) {
    if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
  }
  BackHandler(enabled = true) {
    if (uiState.inProgress) {
      viewModel.stopCloudResponse(selection)
    } else {
      onBack()
    }
  }

  Scaffold(modifier = modifier) { padding ->
    Column(
      modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
        .padding(padding).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(task.label, style = MaterialTheme.typography.titleLarge)
      Text(
        "${selection.model.displayName} • ${selection.model.provider.name}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      initializationError?.let {
        Text("Unable to start cloud session: $it", color = MaterialTheme.colorScheme.error)
      }
      LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        state = listState,
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        itemsIndexed(messages) { _, message ->
          val (label, content, isUser) = when (message) {
            is ChatMessageText -> Triple(
              if (message.side == ChatSide.USER) "You" else "Assistant",
              message.content,
              message.side == ChatSide.USER,
            )
            is ChatMessageThinking -> Triple("Thinking", message.content, false)
            is ChatMessageToolResult -> Triple("Native tool result", message.toString(), false)
            is ChatMessageError -> Triple("Error", message.content, false)
            else -> Triple(
              when (message.type) {
                ChatMessageType.LOADING -> "Working"
                else -> "Assistant"
              },
              message.toString(),
              false,
            )
          }
          Column(
            modifier = Modifier.fillMaxWidth()
              .background(
                if (isUser) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surfaceContainer,
                MaterialTheme.shapes.medium,
              )
              .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(content, style = MaterialTheme.typography.bodyMedium)
          }
        }
      }
      OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        modifier = Modifier.fillMaxWidth(),
        enabled = initialized && !uiState.inProgress && !uiState.isResettingSession,
        label = { Text("Message") },
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (uiState.inProgress) {
          Button(onClick = { viewModel.stopCloudResponse(selection) }) { Text("Stop") }
        } else {
          Button(
            enabled = initialized && input.isNotBlank() && !uiState.isResettingSession,
            onClick = {
              val prompt = input.trim()
              input = ""
              viewModel.addMessage(
                identity,
                ChatMessageText(content = prompt, side = ChatSide.USER),
              )
              viewModel.generateCloudResponse(
                selection = selection,
                input = prompt,
                onError = { error -> Log.e("CloudChatScreen", error) },
              )
            },
          ) { Text("Send") }
        }
        TextButton(onClick = {
          if (uiState.inProgress) viewModel.stopCloudResponse(selection) else onBack()
        }) { Text("Back") }
      }
      if (task.id == BuiltInTaskId.LLM_AGENT_CHAT) {
        Text(
          "Agent skills and MCP selection are not yet available in this cloud chat surface.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.error,
        )
      }
      Text(
        "Text-only cloud session. Attachments are not available yet.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
