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

package com.google.ai.edge.gallery.ui.llmchat.askimage

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Current Local Gemma adapter exposes image understanding; other operations remain unavailable. */
fun localAskImageOperations(): List<AskImageOperation> = listOf(AskImageOperation.UNDERSTANDING)

fun resolveAskImageOperationSelection(
  selected: AskImageOperation?,
  available: List<AskImageOperation>,
): AskImageOperation? = selected?.takeIf { it in available } ?: available.firstOrNull()

/** One operation selector shared by Local and Cloud Ask Image composers. */
@Composable
fun AskImageOperationSelector(
  selectedOperation: AskImageOperation?,
  availableOperations: List<AskImageOperation>,
  enabled: Boolean,
  onOperationSelected: (AskImageOperation) -> Unit,
  modifier: Modifier = Modifier,
) {
  var expanded by remember { mutableStateOf(false) }
  val distinctOperations = remember(availableOperations) { availableOperations.distinct() }
  Row(
    modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = "Operation",
      style = MaterialTheme.typography.labelMedium,
      modifier = Modifier.alignByBaseline(),
    )
    androidx.compose.foundation.layout.Box {
      OutlinedButton(
        onClick = { expanded = true },
        enabled = enabled && distinctOperations.size > 1,
        modifier = Modifier.testTag("ask_image_operation_selector"),
      ) {
        Text(
          text = selectedOperation?.label() ?: "No supported operation",
          modifier = Modifier.testTag("ask_image_selected_operation"),
        )
      }
      DropdownMenu(
        expanded = expanded,
        onDismissRequest = { expanded = false },
      ) {
        distinctOperations.forEach { operation ->
          DropdownMenuItem(
            text = { Text(operation.label()) },
            onClick = {
              expanded = false
              if (enabled) onOperationSelected(operation)
            },
          )
        }
      }
    }
  }
}

fun AskImageOperation.label(): String = when (this) {
  AskImageOperation.UNDERSTANDING -> "Understand image"
  AskImageOperation.EDITING -> "Edit image"
  AskImageOperation.GENERATION -> "Generate image"
}

/** Matching image thumbnail and remove affordance used by both Local and Cloud composers. */
@Composable
fun AskImageImagePreview(
  bitmap: Bitmap,
  contentDescription: String,
  onRemove: () -> Unit,
  modifier: Modifier = Modifier,
) {
  androidx.compose.foundation.layout.Box(
    contentAlignment = androidx.compose.ui.Alignment.TopEnd,
    modifier = modifier,
  ) {
    Image(
      bitmap = bitmap.asImageBitmap(),
      contentDescription = contentDescription,
      modifier = Modifier.height(80.dp)
        .shadow(2.dp, shape = RoundedCornerShape(8.dp))
        .clip(RoundedCornerShape(8.dp))
        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
    )
    IconButton(
      onClick = onRemove,
      modifier = Modifier.size(28.dp)
        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), CircleShape),
    ) {
      Icon(Icons.Rounded.Close, contentDescription = "Remove image")
    }
  }
}
