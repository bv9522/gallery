/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.ui.common.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.ai.edge.gallery.agent.coordinator.NativeCommandCatalog

/** Persistent entry point displayed immediately above the chat composer. */
@Composable
fun NativeCommandsPromptButton(
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  FilledTonalButton(
    onClick = onClick,
    enabled = enabled,
    modifier = modifier.semantics { contentDescription = "Native Commands" },
    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
  ) {
    Icon(Icons.Outlined.Terminal, contentDescription = null, modifier = Modifier.size(20.dp))
    Spacer(modifier = Modifier.width(4.dp))
    Text("Native Commands")
  }
}

/** Exposes the exact deterministic command phrases instead of requiring model tool-call syntax. */
@Composable
fun NativeCommandSuggestions(
  onCommandSelected: (String) -> Unit,
  enabled: Boolean = true,
  modifier: Modifier = Modifier,
  initiallyExpanded: Boolean = true,
) {
  Column(
    modifier = modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      "Choose a native command. These are routed deterministically without model interpretation.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    NativeCommandCatalog.suggestions.forEach { suggestion ->
      OutlinedButton(
        onClick = { onCommandSelected(suggestion.prompt) },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(suggestion.label)
      }
    }
  }
}
