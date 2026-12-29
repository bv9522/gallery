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
import androidx.compose.material3.TextField
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.ai.edge.gallery.R
import com.google.ai.edge.gallery.data.Config
import com.google.ai.edge.gallery.data.ConfigKeys
import com.google.ai.edge.gallery.data.ValueType
import com.google.ai.edge.gallery.ui.common.ConfigDialog
import com.google.ai.edge.gallery.ui.theme.LocalCustomColors
import com.google.ai.edge.gallery.ui.theme.lightCustomColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedChatLayoutInstrumentedTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun cloudAgentEmptyConversationProgressesFromLoadingToUsableEmptyState() {
    val initialized = mutableStateOf(false)
    var settingsClicks = 0
    var backClicks = 0
    compose.setContent {
      MaterialTheme {
        androidx.compose.runtime.CompositionLocalProvider(
          LocalLayoutDirection provides LayoutDirection.Ltr,
          LocalCustomColors provides lightCustomColors,
        ) {
          SharedChatScreenShell(
            drawerState = rememberDrawerState(DrawerValue.Closed),
            gesturesEnabled = false,
            drawerContent = {},
            topBar = {
              SharedChatTopBar(
                title = { Text("Agent Chat") },
                navigationIcon = {
                  TextButton(onClick = { backClicks++ }) { Text("Back") }
                },
                actions = {
                  TextButton(onClick = { settingsClicks++ }) { Text("Settings") }
                  TextButton(onClick = {}) { Text("History") }
                },
              )
            },
          ) { padding ->
            CloudChatEmptyConversationState(
              modelName = "Example cloud model",
              isAgentChat = true,
              initialized = initialized.value,
              modifier = Modifier.fillMaxSize().padding(padding),
            ) {
              TextButton(onClick = {}) { Text("Try a skill") }
            }
          }
        }
      }
    }

    compose.waitForIdle()
    compose.onNodeWithText("Agent Chat").assertIsDisplayed()
    compose.onNodeWithText("Preparing your chat").assertIsDisplayed()
    compose.onAllNodesWithText("Try a skill").assertCountEquals(0)

    compose.runOnIdle { initialized.value = true }
    compose.waitForIdle()
    compose.onAllNodesWithText("Preparing your chat").assertCountEquals(0)
    compose.onNodeWithText("Introducing").assertIsDisplayed()
    compose.onNodeWithText("Agent Skills").assertIsDisplayed()
    compose.onNodeWithText("Try a skill").assertIsDisplayed()
    compose.onNodeWithText("Back").performClick()
    compose.onNodeWithText("Settings").performClick()
    compose.runOnIdle {
      assertEquals(1, backClicks)
      assertEquals(1, settingsClicks)
    }
  }

  @Test
  fun cloudAskImageUsesTheLocalAskImageEmptyStateCopyAndHeading() {
    compose.setContent {
      MaterialTheme {
        CloudChatEmptyConversationState(
          modelName = "Cloud vision model",
          isAgentChat = false,
          initialized = true,
          isAskImageChat = true,
          modifier = Modifier.fillMaxSize(),
        )
      }
    }

    compose.onNodeWithText("Ask Image").assertIsDisplayed()
    compose.onNodeWithText(
      "To get started, tap the + below to add an image (max 10 images per chat) and type a prompt to ask a question about it!"
    ).assertIsDisplayed()
  }

  @Test
  fun configDialogCancelAndApplyStayOnTheSameHorizontalFooterRow() {
    compose.setContent {
      MaterialTheme {
        ConfigDialog(
          configs = emptyList(),
          initialValues = emptyMap(),
          onDismissed = {},
          onOk = { _, _, _ -> },
          okBtnLabel = "Apply",
        )
      }
    }

    compose.onNodeWithText("Restore default").assertIsDisplayed()
    val cancelBounds = compose.onNodeWithText("Cancel").fetchSemanticsNode().boundsInRoot
    val applyBounds = compose.onNodeWithText("Apply").fetchSemanticsNode().boundsInRoot
    assertTrue(kotlin.math.abs(cancelBounds.center.y - applyBounds.center.y) < 16f)
    assertTrue(cancelBounds.center.x < applyBounds.center.x)
  }

  @Test
  fun ltrCloudAgentStartupKeepsToolbarActionsOnTheirExpectedSidesOfTheDrawer() {
    var backClicks = 0
    compose.setContent {
      MaterialTheme {
        CompositionLocalProvider(
          LocalLayoutDirection provides LayoutDirection.Rtl,
          LocalCustomColors provides lightCustomColors,
        ) {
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
