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

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/**
 * Provider-neutral chat screen chrome shared by local Gemma and cloud chats.
 *
 * The screen owns the history drawer and scaffold lifecycle. Callers provide the provider-specific
 * history content, header, and body while keeping session and inference actions in their runtime.
 */
@Composable
fun SharedChatScreenShell(
  drawerState: DrawerState,
  gesturesEnabled: Boolean,
  drawerContent: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  snackbarHostState: SnackbarHostState? = null,
  scaffoldLayoutDirection: LayoutDirection? = null,
  topBar: @Composable () -> Unit = {},
  content: @Composable (PaddingValues) -> Unit,
) {
  ModalNavigationDrawer(
    drawerState = drawerState,
    gesturesEnabled = gesturesEnabled,
    drawerContent = drawerContent,
  ) {
    val layoutDirection = scaffoldLayoutDirection ?: LocalLayoutDirection.current
    androidx.compose.runtime.CompositionLocalProvider(
      LocalLayoutDirection provides layoutDirection,
    ) {
      Scaffold(
        modifier = modifier,
        snackbarHost = snackbarHostState?.let { hostState ->
          { SnackbarHost(hostState = hostState) }
        } ?: {},
        topBar = topBar,
        content = content,
      )
    }
  }
}
