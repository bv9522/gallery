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
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.ai.edge.gallery.data.Task
import com.google.ai.edge.gallery.data.cloud.ChatModelSelection
import com.google.ai.edge.gallery.data.cloud.identity
import com.google.ai.edge.gallery.proto.ChatSessionProto
import com.google.ai.edge.gallery.ui.common.chat.ChatHistorySideSheetContent
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageError
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageLoading
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageText
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageThinking
import com.google.ai.edge.gallery.ui.common.chat.ChatMessageToolResult
import com.google.ai.edge.gallery.ui.common.chat.ChatSide
import com.google.ai.edge.gallery.ui.common.chat.MessageBodyError
import com.google.ai.edge.gallery.ui.common.chat.MessageBodyText
import com.google.ai.edge.gallery.ui.common.chat.MessageBodyThinking
import com.google.ai.edge.gallery.ui.common.chat.MessageBodyToolResult
import com.google.ai.edge.gallery.ui.common.tts.rememberChatTtsController
import kotlinx.coroutines.launch

/**
 * Cloud sessions use the same message-body renderers and history drawer as local Gemma sessions.
 * Runtime/model ownership remains provider-native: this screen never creates a local Model or
 * invokes LiteRT. Unsupported local-only controls are not represented as working cloud features.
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
  val allHistorySessions by viewModel.historySessions.collectAsState()
  val historySessions =
    remember(allHistorySessions, task.id, identity) {
      allHistorySessions.filter {
        it.taskId == task.id &&
          it.modelProvider == identity.provider &&
          it.modelId == identity.modelId
      }
    }
  var input by remember { mutableStateOf("") }
  var initializationError by remember { mutableStateOf<String?>(null) }
  var initialized by remember(selection) { mutableStateOf(false) }
  val listState = rememberLazyListState()
  val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
  val scope = rememberCoroutineScope()
  val ttsController = rememberChatTtsController(context)

  DisposableEffect(viewModel, selection) {
    onDispose {
      ttsController?.stop()
      // Cloud sessions own no LiteRT model instance; this releases the optional agent session.
      viewModel.runtimeExecutor.cleanUp(onDone = {})
    }
  }

  fun initialize(session: ChatSessionProto? = null) {
    initialized = false
    initializationError = null
    viewModel.initializeCloudSession(
      context = context,
      selection = selection,
      task = task,
      session = session,
      systemInstruction = viewModel.uiSystemPrompt.value.ifBlank {
        task.defaultSystemPrompt.ifBlank { null }
      },
      paidOrUnknownCostAcknowledged = paidOrUnknownCostAcknowledged,
      onDone = { initialized = true },
      onError = { initializationError = it },
    )
  }

  LaunchedEffect(selection, task.id) { initialize() }
  LaunchedEffect(messages.size) {
    if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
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

  ModalNavigationDrawer(
    drawerState = drawerState,
    gesturesEnabled = drawerState.isOpen,
    drawerContent = {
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
    },
  ) {
    Scaffold(modifier = modifier) { padding ->
      Column(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
          .padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(task.label, style = MaterialTheme.typography.titleLarge)
            Text(
              "${selection.model.displayName} • ${selection.model.provider.name}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          TextButton(onClick = { scope.launch { drawerState.open() } }) {
            Text("History")
          }
        }
        initializationError?.let {
          Text("Unable to start cloud session: $it", color = MaterialTheme.colorScheme.error)
        }
        LazyColumn(
          modifier = Modifier.weight(1f).fillMaxWidth(),
          state = listState,
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          itemsIndexed(messages) { index, message ->
            when (message) {
              is ChatMessageText ->
                MessageBodyText(
                  message = message,
                  inProgress = uiState.inProgress && index == messages.lastIndex,
                  ttsController = ttsController,
                )
              is ChatMessageThinking ->
                MessageBodyThinking(
                  thinkingText = message.content,
                  inProgress = message.inProgress,
                )
              is ChatMessageToolResult -> MessageBodyToolResult(message = message)
              is ChatMessageError -> MessageBodyError(message = message)
              is ChatMessageLoading -> Text(
                "Working…",
                modifier = Modifier.padding(12.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              else -> Text(
                message.toString(),
                modifier = Modifier.padding(12.dp),
                style = MaterialTheme.typography.bodyMedium,
              )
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
          TextButton(onClick = onBack) { Text("Back") }
        }
        Text(
          "Cloud text transport: attachments and local-only configuration controls are not yet available.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}
