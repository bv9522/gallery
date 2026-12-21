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
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.ai.edge.gallery.agent.coordinator.AuthoritativeToolResult
import com.google.ai.edge.gallery.agent.coordinator.AgentToolOutcome
import com.google.ai.edge.gallery.agent.coordinator.ShellToolResultDetails
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MessageBodyToolResultInstrumentedTest {
  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun rendersShellFailureMetadataAndCopiesExactStreams() {
    val stdout = "  shell stdout\nsecond line \n"
    val stderr = "warning: shell stderr\n"
    val result = AuthoritativeToolResult(
      toolCallId = "shell-call",
      toolName = "execute_shell",
      succeeded = false,
      rawContent = stdout + stderr,
      structuredValue = null,
      outcome = AgentToolOutcome.FAILED,
      shellDetails = ShellToolResultDetails(
        backend = "TERMUX",
        exitCode = 7,
        timedOut = false,
        outputTruncated = false,
        stdout = stdout,
        stderr = stderr,
      ),
      sessionId = "session-shell",
      userTurnId = "turn-shell",
    )
    var copied = ""

    composeRule.setContent {
      MaterialTheme {
        MessageBodyToolResult(
          message = ChatMessageToolResult(result),
          onCopyClicked = { copied = it },
        )
      }
    }
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Show details").performClick()

    composeRule.onNodeWithText("FAILED · execute_shell").fetchSemanticsNode()
    composeRule.onNodeWithText("Backend: TERMUX · Exit code: 7").fetchSemanticsNode()
    composeRule.onNodeWithText("STDOUT").fetchSemanticsNode()
    composeRule.onNodeWithText("STDERR").fetchSemanticsNode()

    composeRule.onNodeWithText("Copy stdout").performClick()
    composeRule.runOnIdle { assertEquals(stdout, copied) }
    composeRule.onNodeWithText("Copy stderr").performClick()
    composeRule.runOnIdle { assertEquals(stderr, copied) }
  }

  @Test
  fun longNativeCommandOutputWrapsWithinAvailableWidth() {
    val longOutput = (1..18).joinToString(" ") { "native-command-output-$it" }
    val result = AuthoritativeToolResult(
      toolCallId = "long-output-call",
      toolName = "execute_shell",
      succeeded = true,
      rawContent = longOutput,
      structuredValue = null,
      outcome = AgentToolOutcome.SUCCEEDED,
      shellDetails = ShellToolResultDetails(
        backend = "SHIZUKU",
        exitCode = 0,
        timedOut = false,
        outputTruncated = false,
        stdout = longOutput,
        stderr = "",
      ),
    )

    composeRule.setContent {
      MaterialTheme {
        MessageBodyToolResult(message = ChatMessageToolResult(result))
      }
    }
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Show details").performClick()

    val rootWidth = composeRule.onRoot().fetchSemanticsNode().boundsInRoot.width
    val output = composeRule.onNodeWithTag("tool_result_stdout").fetchSemanticsNode()
    assertTrue("Long output should wrap instead of widening beyond the viewport.", output.boundsInRoot.width <= rootWidth)
    composeRule.onNodeWithText(longOutput, substring = true).assertExists()
    assertTrue("The output should occupy multiple lines after wrapping.", output.boundsInRoot.height > 32f)
  }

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
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Show details").performClick()

    composeRule.onNodeWithText("Verified facts").fetchSemanticsNode()
    composeRule.onNodeWithText("battery_percent").fetchSemanticsNode()
    composeRule.onNodeWithText("51").fetchSemanticsNode()
    composeRule.onNodeWithText("temperature_celsius").fetchSemanticsNode()
    composeRule.onNodeWithText("25.7").fetchSemanticsNode()
    composeRule.onNodeWithText("Source output").fetchSemanticsNode()
    composeRule.onNodeWithText(raw).fetchSemanticsNode()

    composeRule.onNodeWithText("Copy facts").performClick()
    composeRule.runOnIdle {
      assertEquals(
        "battery_percent = 51 [number]\ntemperature_celsius = 25.7 [number]",
        copiedFacts,
      )
    }
  }
}
