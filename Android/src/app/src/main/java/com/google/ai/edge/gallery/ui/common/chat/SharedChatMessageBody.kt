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

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.google.ai.edge.gallery.ui.common.tts.TtsPlaybackController

/**
 * Provider-neutral renderer for message types shared by local and cloud chat sessions.
 *
 * The surrounding timeline owns layout, sender labels, bubbles, and provider-specific actions;
 * this component keeps the core message-body behavior identical without requiring a local Model.
 */
@Composable
fun SharedChatMessageBody(
  message: ChatMessage,
  inProgress: Boolean,
  onCopyClicked: (String) -> Unit = {},
  onImageClicked: (List<Bitmap>, Int) -> Unit = { _, _ -> },
  ttsController: TtsPlaybackController? = null,
  horizontalPadding: androidx.compose.ui.unit.Dp = 12.dp,
) {
  when (message) {
    is ChatMessageText ->
      MessageBodyText(
        message = message,
        inProgress = inProgress,
        horizontalPadding = horizontalPadding,
        onCopyClicked = onCopyClicked,
        ttsController = ttsController,
      )
    is ChatMessageThinking ->
      MessageBodyThinking(
        thinkingText = message.content,
        inProgress = message.inProgress,
        onCopyClicked = onCopyClicked,
      )
    is ChatMessageToolResult ->
      MessageBodyToolResult(message = message, onCopyClicked = onCopyClicked)
    is ChatMessageImage -> MessageBodyImage(message = message, onImageClicked = onImageClicked)
    is ChatMessageWarning -> MessageBodyWarning(message = message)
    is ChatMessageFile -> MessageBodyFile(message = message)
    is ChatMessageAudioClip -> MessageBodyAudioClip(message = message)
    is ChatMessageError -> MessageBodyError(message = message)
    is ChatMessageLoading -> MessageBodyLoading(message = message)
    else -> Unit
  }
}
