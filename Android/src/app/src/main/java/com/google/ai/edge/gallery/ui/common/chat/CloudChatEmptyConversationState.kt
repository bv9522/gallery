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

package com.google.ai.edge.gallery.ui.common.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.ai.edge.gallery.R

/** Empty transcript state shared by Cloud Standard and Agent chat, including startup loading. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudChatEmptyConversationState(
  modelName: String,
  isAgentChat: Boolean,
  initialized: Boolean,
  modifier: Modifier = Modifier,
  agentActions: @Composable BoxScope.() -> Unit = {},
) {
  Box(modifier = modifier, contentAlignment = Alignment.Center) {
    if (initialized) {
      if (!WindowInsets.isImeVisible) {
        SharedChatEmptyState(
          title = if (isAgentChat) stringResource(R.string.agent_skills) else "Start a conversation",
          description = if (isAgentChat) {
            "Start a conversation or choose a skill to try."
          } else {
            "Send a message to begin chatting with $modelName."
          },
          modifier = Modifier.padding(horizontal = 48.dp).padding(bottom = 48.dp),
        )
      }
      if (isAgentChat && !WindowInsets.isImeVisible) agentActions()
    } else {
      SharedChatLoadingState(
        title = "Preparing your chat",
        description = "Preparing $modelName and restoring your conversation.",
        modifier = Modifier.padding(horizontal = 24.dp),
      )
    }
  }
}
