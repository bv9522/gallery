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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Displays the exact native Android mutation before granting one-time approval. */
@Composable
fun NativeCapabilityPermissionDialog(
  capability: String,
  summary: String,
  onResult: (Boolean) -> Unit,
) {
  val isCacheTrim = capability == "DELETE_APP_CACHE"
  AlertDialog(
    onDismissRequest = { onResult(false) },
    title = { Text(if (isCacheTrim) "Delete App Cache?" else "Approve device action?") },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(capability, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        Text(summary, style = MaterialTheme.typography.bodyMedium)
        Text(
          if (isCacheTrim) {
            "Android controls which app cache data can be trimmed. This may not empty every app's cache."
          } else {
            "This allows only the displayed action, once. No standing permission is granted."
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
      }
    },
    confirmButton = {
      Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(onClick = { onResult(true) }, modifier = Modifier.fillMaxWidth()) {
          Text(if (isCacheTrim) "Yes" else "Allow once")
        }
        OutlinedButton(onClick = { onResult(false) }, modifier = Modifier.fillMaxWidth()) {
          Text(if (isCacheTrim) "No" else "Deny")
        }
      }
    },
  )
}
