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

import androidx.compose.material3.MaterialTheme
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createComposeRule
import com.google.ai.edge.gallery.agent.coordinator.AuthoritativeToolResult
import com.google.ai.edge.gallery.agent.coordinator.AgentToolOutcome
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MessageBodyToolResultInstrumentedTest {
  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun rendersSourceBackedFactsAndCopiesThemWithoutModelCommentary() {
    val raw = """{"battery_percent":51,"temperature_celsius":25.7}"""
    val result = AuthoritativeToolResult(
      toolCallId = "tool-call-identity",
      toolName = "android_device_info",
      succeeded = true,
      rawContent = raw,
      structuredValue = JsonParser.parseString(raw),
      outcome = AgentToolOutcome.SUCCEEDED,
      sessionId = "session-test",
      userTurnId = "turn-test",
    )
    var copiedFacts = ""

    composeRule.setContent {
      MaterialTheme {
        MessageBodyToolResult(
          message = ChatMessageToolResult(result),
          onCopyClicked = { copiedFacts = it },
        )
      }
    }

    composeRule.onNodeWithText("Verified facts").assertExists()
    composeRule.onNodeWithText("battery_percent").assertExists()
    composeRule.onNodeWithText("51").assertExists()
    composeRule.onNodeWithText("temperature_celsius").assertExists()
    composeRule.onNodeWithText("25.7").assertExists()
    composeRule.onNodeWithText("Source output").assertExists()
    composeRule.onNodeWithText(raw).assertExists()

    composeRule.onNodeWithText("Copy facts").performClick()
    composeRule.runOnIdle {
      assertEquals(
        "battery_percent = 51 [number]\ntemperature_celsius = 25.7 [number]",
        copiedFacts,
      )
    }
  }
}
