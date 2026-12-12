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

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.google.ai.edge.gallery.R
import androidx.compose.ui.unit.dp

/** Shared bordered composer surface used by local and provider-backed chat. */
@Composable
fun SharedChatComposerSurface(
  modifier: Modifier = Modifier,
  content: @Composable ColumnScope.() -> Unit,
) {
  Column(
    modifier =
      modifier.border(
        width = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
        shape = RoundedCornerShape(16.dp),
      ),
    content = content,
  )
}

/** Shared horizontal action-row geometry; each chat supplies only supported actions. */
@Composable
fun SharedChatComposerActionRow(
  modifier: Modifier = Modifier,
  horizontalArrangement: Arrangement.Horizontal = Arrangement.SpaceBetween,
  content: @Composable RowScope.() -> Unit,
) {
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = horizontalArrangement,
    content = content,
  )
}

/** Shared primary send/stop control with Gallery's established icon and state treatment. */
@Composable
fun SharedChatComposerPrimaryAction(
  inProgress: Boolean,
  showStopButtonWhenInProgress: Boolean,
  stopEnabled: Boolean,
  sendEnabled: Boolean,
  containerColor: Color,
  onSend: () -> Unit,
  onStop: () -> Unit,
) {
  if (inProgress && showStopButtonWhenInProgress) {
    if (stopEnabled) {
      IconButton(
        onClick = onStop,
        colors =
          IconButtonDefaults.iconButtonColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
          ),
      ) {
        Icon(
          Icons.Rounded.Stop,
          contentDescription = stringResource(R.string.cd_stop_icon),
          tint = MaterialTheme.colorScheme.primary,
        )
      }
    } else {
      Spacer(modifier = Modifier.size(48.dp))
    }
  } else {
    IconButton(
      enabled = sendEnabled,
      onClick = onSend,
      colors =
        IconButtonDefaults.iconButtonColors(
          containerColor = containerColor,
          disabledContainerColor = containerColor.copy(alpha = 0.3f),
        ),
    ) {
      Icon(
        Icons.AutoMirrored.Rounded.Send,
        contentDescription = stringResource(R.string.cd_send_prompt_icon),
        modifier = Modifier.offset(x = 2.dp),
        tint = Color.White,
      )
    }
  }
}
