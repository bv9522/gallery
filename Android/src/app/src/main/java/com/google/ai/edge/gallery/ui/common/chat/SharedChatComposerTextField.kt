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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.ai.edge.gallery.R
import com.google.ai.edge.gallery.ui.theme.bodyLargeNarrow

/** Provider-neutral text entry field shared by local and cloud chat composers. */
@Composable
fun SharedChatComposerTextField(
  value: String,
  onValueChange: (String) -> Unit,
  enabled: Boolean,
  placeholder: String,
  modifier: Modifier = Modifier,
) {
  val contentDescription = stringResource(R.string.cd_prompt_input_text_field)
  TextField(
    value = value,
    onValueChange = onValueChange,
    enabled = enabled,
    minLines = 1,
    maxLines = 3,
    colors =
      TextFieldDefaults.colors(
        unfocusedContainerColor = Color.Transparent,
        focusedContainerColor = Color.Transparent,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
        disabledContainerColor = Color.Transparent,
      ),
    textStyle = bodyLargeNarrow,
    modifier = modifier.semantics { this.contentDescription = contentDescription },
    placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
  )
}
