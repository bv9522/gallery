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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable

/** Shared sender row for local and cloud conversations. */
@Composable
fun SharedChatMessageHeader(
  message: ChatMessage,
  agentName: String,
  imageHistoryCurIndex: Int = 0,
  trailingContent: @Composable RowScope.() -> Unit = {},
) {
  if (message.hideSenderLabel || message.side == ChatSide.SYSTEM) return

  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Row(
      modifier = Modifier.weight(1f),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Start,
    ) {
      MessageSender(
        message = message,
        agentName = agentName,
        imageHistoryCurIndex = imageHistoryCurIndex,
      )
    }
    trailingContent()
  }
}

/**
 * Shared bubble treatment. Agent text remains unboxed, matching Gallery's existing chat design.
 * Local-only multi-image messages can request the existing simple rounded-rectangle treatment.
 */
@Composable
fun SharedChatMessageBubble(
  message: ChatMessage,
  backgroundColor: Color,
  radius: Dp,
  hardCornerAtLeftOrRight: Boolean,
  modifier: Modifier = Modifier,
  useSimpleRoundedRectangle: Boolean = false,
  content: @Composable () -> Unit,
) {
  val isAgentResponseText =
    message.type == ChatMessageType.TEXT && message.side == ChatSide.AGENT
  val bubbleModifier =
    if (message.disableBubbleShape || isAgentResponseText) {
      modifier
    } else if (useSimpleRoundedRectangle) {
      modifier.clip(RoundedCornerShape(6.dp)).background(backgroundColor)
    } else {
      modifier
        .clip(
          MessageBubbleShape(
            radius = radius,
            hardCornerAtLeftOrRight = hardCornerAtLeftOrRight,
          )
        )
        .background(backgroundColor)
    }

  androidx.compose.foundation.layout.Box(modifier = bubbleModifier) { content() }
}


/**
 * Shared assistant-message footer for local and cloud chat.
 *
 * Keeps latency, copy, and optional speech playback behavior consistent while leaving the
 * underlying inference/session implementation provider-owned.
 */
@Composable
fun SharedChatAgentMessageFooter(
  message: ChatMessage,
  isInProgress: Boolean,
  onCopyClicked: (String) -> Unit,
  ttsController: com.google.ai.edge.gallery.ui.common.tts.TtsPlaybackController?,
  capabilityName: String,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    LatencyText(message = message)
    if (message is ChatMessageText && !isInProgress) {
      androidx.compose.material3.IconButton(
        onClick = { onCopyClicked(message.content) },
        modifier = Modifier.size(28.dp),
      ) {
        androidx.compose.material3.Icon(
          imageVector = Icons.Rounded.ContentCopy,
          contentDescription = androidx.compose.ui.res.stringResource(com.google.ai.edge.gallery.R.string.copy),
          tint = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
          modifier = Modifier.size(18.dp),
        )
      }
      if (ttsController != null && ttsController.isAvailable && message.content.isNotBlank()) {
        com.google.ai.edge.gallery.ui.common.tts.TtsSpeakerButton(
          messageId = message.id,
          messageText = message.content,
          controller = ttsController,
          capabilityName = capabilityName,
        )
      }
    }
  }
}

/** Shared user-message retry action; the caller owns provider-specific replay semantics. */
@Composable
fun SharedChatUserMessageFooter(
  visible: Boolean,
  enabled: Boolean,
  onRunAgain: () -> Unit,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    if (visible) {
      MessageActionButton(
        label = stringResource(com.google.ai.edge.gallery.R.string.run_again),
        icon = Icons.Rounded.Refresh,
        onClick = onRunAgain,
        enabled = enabled,
      )
    }
  }
}
