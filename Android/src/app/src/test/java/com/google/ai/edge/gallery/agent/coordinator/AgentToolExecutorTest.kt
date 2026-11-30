/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 * You may not use this file except in compliance with the License.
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

package com.google.ai.edge.gallery.agent.coordinator

import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentToolExecutorTest {
  @Test
  fun executesResolvedOperationWithoutAnAgentModelAndCapturesExactResult() = runBlocking {
    var executions = 0
    val tool = object : AgentTool {
      override val name = "android_device_info"
      override val description = "Read device facts."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        executions++
        assertEquals("battery_status", arguments.get("operation").asString)
        return AgentToolResult("""{"battery_percent":43,"temperature_celsius":25.9}""")
      }
    }
    val executor = AgentToolExecutor(AgentToolRegistry(listOf(tool)))
    executor.resetBudget()

    val execution = executor.execute(
      AgentToolInvocation(
        toolName = "android_device_info",
        arguments = JsonObject().apply { addProperty("operation", "battery_status") },
        callId = "native-command-1",
      ),
      sessionId = "native-session",
      userTurnId = "native-turn",
    )

    assertEquals(1, executions)
    assertTrue(execution.result.isSuccessful)
    assertEquals(
      """{"battery_percent":43,"temperature_celsius":25.9}""",
      execution.authoritativeResult.rawContent,
    )
    assertEquals("native-command-1", execution.authoritativeResult.toolCallId)
    assertEquals("native-session", execution.authoritativeResult.sessionId)
    assertEquals("native-turn", execution.authoritativeResult.userTurnId)
    assertEquals(43, execution.authoritativeResult.structuredValue!!.asJsonObject
      .get("battery_percent").asInt)
  }

  @Test
  fun hiddenOperationIsRejectedWithoutInvokingProvider() = runBlocking {
    var executions = 0
    val tool = object : AgentTool {
      override val name = "private_operation"
      override val description = "Must remain hidden."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        executions++
        return AgentToolResult("unexpected")
      }
    }
    val executor = AgentToolExecutor(tools = AgentToolRegistry(listOf(tool)))
    executor.resetBudget()

    val execution = executor.execute(
      AgentToolInvocation("private_operation", JsonObject(), "hidden-1"),
      allowedToolNames = emptySet(),
    )

    assertEquals(0, executions)
    assertFalse(execution.result.isSuccessful)
    assertEquals(AgentToolOutcome.FAILED, execution.authoritativeResult.outcome)
    assertTrue(execution.result.content.contains("not currently allowed"))
  }

  @Test
  fun duplicateCallIdRejectionCapturesFailureWithoutProviderExecution() = runBlocking {
    var executions = 0
    val tool = object : AgentTool {
      override val name = "mutating_test_tool"
      override val description = "Test side effect."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        executions++
        return AgentToolResult("side effect")
      }
    }
    val executor = AgentToolExecutor(AgentToolRegistry(listOf(tool)))
    val rejected = executor.rejectDuplicateCallId(
      AgentToolInvocation("mutating_test_tool", JsonObject(), "same-id"),
      sessionId = "session",
      userTurnId = "turn",
    )

    assertEquals(0, executions)
    assertFalse(rejected.result.isSuccessful)
    assertTrue(rejected.result.content.contains("Duplicate tool call ID"))
    assertEquals("same-id", rejected.authoritativeResult.toolCallId)
    assertEquals("session", rejected.authoritativeResult.sessionId)
    assertEquals("turn", rejected.authoritativeResult.userTurnId)
    assertFalse(rejected.authoritativeResult.succeeded)
  }

  @Test
  fun missingCallIdRejectionCapturesFailureWithoutProviderExecution() = runBlocking {
    var executions = 0
    val tool = object : AgentTool {
      override val name = "requires_id"
      override val description = "Test operation."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        executions++
        return AgentToolResult("side effect")
      }
    }
    val executor = AgentToolExecutor(AgentToolRegistry(listOf(tool)))
    val rejected = executor.rejectInvalidCallId(
      AgentToolInvocation("requires_id", JsonObject(), ""),
      sessionId = "session",
      userTurnId = "turn",
    )

    assertEquals(0, executions)
    assertFalse(rejected.result.isSuccessful)
    assertTrue(rejected.result.content.contains("call ID is blank or exceeds the allowed length"))
    assertEquals("", rejected.authoritativeResult.toolCallId)
    assertEquals("session", rejected.authoritativeResult.sessionId)
    assertEquals("turn", rejected.authoritativeResult.userTurnId)
    assertFalse(rejected.authoritativeResult.succeeded)
  }

  @Test
  fun providerExceptionDetailsAreWithheldFromModelAndAuthoritativeResult() = runBlocking {
    val secret = "sensitive-provider-detail"
    val tool = object : AgentTool {
      override val name = "throwing_tool"
      override val description = "Throws an exception."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        throw IllegalStateException(secret)
      }
    }
    val execution = AgentToolExecutor(AgentToolRegistry(listOf(tool))).execute(
      AgentToolInvocation("throwing_tool", JsonObject(), "exception-call"),
    )

    assertFalse(execution.result.isSuccessful)
    assertTrue(execution.result.content.contains("IllegalStateException"))
    assertTrue(execution.result.content.contains("Details were withheld"))
    assertFalse(execution.result.content.contains(secret))
    assertFalse(execution.authoritativeResult.rawContent.contains(secret))
  }

  @Test
  fun oversizedCallIdIsRejectedWithoutProviderExecution() = runBlocking {
    var executions = 0
    val tool = object : AgentTool {
      override val name = "requires_id"
      override val description = "Test operation."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        executions++
        return AgentToolResult("side effect")
      }
    }
    val executor = AgentToolExecutor(AgentToolRegistry(listOf(tool)))
    val oversized = "x".repeat(AgentToolExecutor.MAX_CALL_ID_LENGTH + 1)
    val rejected = executor.rejectInvalidCallId(
      AgentToolInvocation("requires_id", JsonObject(), oversized),
    )

    assertEquals(0, executions)
    assertFalse(rejected.result.isSuccessful)
    assertTrue(rejected.result.content.contains("allowed length"))
    assertEquals(oversized.take(AgentToolExecutor.MAX_CALL_ID_LENGTH), rejected.authoritativeResult.toolCallId)
  }

  @Test
  fun unknownOperationFailsClosedWithoutProviderExecution() = runBlocking {
    val executor = AgentToolExecutor(AgentToolRegistry(emptyList()))
    executor.resetBudget()

    val execution = executor.execute(
      AgentToolInvocation("unknown_operation", JsonObject(), "unknown-1"),
    )

    assertFalse(execution.result.isSuccessful)
    assertTrue(execution.result.content.contains("Unknown tool"))
    assertEquals("unknown_operation", execution.authoritativeResult.toolName)
  }
}
