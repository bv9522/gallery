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

package com.google.ai.edge.gallery.ui.common.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedChatLayoutInstrumentedTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun ltrCloudAgentStartupKeepsToolbarActionsOnTheirExpectedSidesOfTheDrawer() {
    var backClicks = 0
    compose.setContent {
      MaterialTheme {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
          SharedChatScreenShell(
            drawerState = rememberDrawerState(DrawerValue.Closed),
            gesturesEnabled = false,
            drawerContent = {},
            scaffoldLayoutDirection = LayoutDirection.Ltr,
            topBar = {
              SharedChatTopBar(
                title = { Text("Agent Chat") },
                navigationIcon = { TextButton(onClick = { backClicks++ }) { Text("Back") } },
                actions = {
                  TextButton(onClick = {}) { Text("Settings") }
                  TextButton(onClick = {}) { Text("History") }
                },
              )
            },
          ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
              SharedChatLoadingState("Preparing your chat", "Preparing the selected model.")
            }
          }
        }
      }
    }
    compose.onNodeWithText("Preparing your chat").assertIsDisplayed()
    val back = compose.onNodeWithText("Back")
    val title = compose.onNodeWithText("Agent Chat").fetchSemanticsNode().boundsInRoot
    assertTrue(back.fetchSemanticsNode().boundsInRoot.center.x < title.center.x)
    for (action in listOf("Settings", "History")) {
      assertTrue(compose.onNodeWithText(action).fetchSemanticsNode().boundsInRoot.center.x > title.center.x)
    }
    back.performClick()
    compose.runOnIdle { assertEquals(1, backClicks) }
  }
}
