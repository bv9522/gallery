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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.ai.edge.gallery.R
import com.google.ai.edge.gallery.data.AgentSkillsURLs
import com.google.ai.edge.gallery.ui.theme.emptyStateContent
import com.google.ai.edge.gallery.ui.theme.emptyStateTitle

/** Empty transcript state shared by Cloud Standard and Agent chat, including startup loading. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudChatEmptyConversationState(
  modelName: String,
  isAgentChat: Boolean,
  initialized: Boolean,
  isAskImageChat: Boolean = false,
  modifier: Modifier = Modifier,
  agentActions: @Composable BoxScope.() -> Unit = {},
) {
  Box(modifier = modifier, contentAlignment = Alignment.Center) {
    if (initialized) {
      if (!WindowInsets.isImeVisible) {
        if (isAskImageChat) {
          Column(
            modifier = Modifier
              .verticalScroll(rememberScrollState())
              .padding(horizontal = 48.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Text(
              stringResource(R.string.askimage_emptystate_title),
              style = emptyStateTitle,
              modifier = Modifier.semantics { heading() },
            )
            Text(
              stringResource(R.string.askimage_emptystate_content),
              style = emptyStateContent,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
            )
          }
        } else if (isAgentChat) {
          Column(
            modifier = Modifier.padding(horizontal = 48.dp).padding(bottom = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Text(
              stringResource(R.string.introducing),
              style = MaterialTheme.typography.headlineSmall,
              textAlign = TextAlign.Center,
            )
            Text(
              stringResource(R.string.agent_skills),
              style = MaterialTheme.typography.headlineLarge.copy(
                fontWeight = FontWeight.Medium,
                brush = Brush.linearGradient(colors = listOf(Color(0xFF85B1F8), Color(0xFF3174F1))),
              ),
              modifier = Modifier.padding(top = 12.dp, bottom = 16.dp),
              textAlign = TextAlign.Center,
            )
            Text(
              AnnotatedString.fromHtml(
                stringResource(
                  R.string.agent_skills_intro,
                  AgentSkillsURLs.REPOSITORY,
                  AgentSkillsURLs.DISCUSSIONS,
                  stringResource(R.string.agent_skills),
                ),
              ),
              style = MaterialTheme.typography.headlineSmall.copy(
                fontSize = 16.sp,
                lineHeight = 22.sp,
              ),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
            )
          }
        } else {
          SharedChatEmptyState(
            title = "Start a conversation",
            description = "Send a message to begin chatting with $modelName.",
            modifier = Modifier.padding(horizontal = 48.dp).padding(bottom = 48.dp),
          )
        }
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
