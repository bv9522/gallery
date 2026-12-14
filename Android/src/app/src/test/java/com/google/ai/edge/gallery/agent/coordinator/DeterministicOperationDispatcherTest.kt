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

class DeterministicOperationDispatcherTest {
  private class RecordingTool(
    override val name: String = "android_device_info",
    private val resultText: String = """{"battery_percent":57,"charging":false}""",
  ) : AgentTool {
    var calls = 0
    var lastArguments: JsonObject? = null

    override val description = "Test native tool"
    override val parametersSchema = JsonObject()

    override suspend fun execute(arguments: JsonObject): AgentToolResult {
      calls++
      lastArguments = arguments.deepCopy()
      return AgentToolResult(resultText)
    }
  }

  private fun dispatcher(
    tool: RecordingTool,
    resolver: DeterministicIntentResolver = DeterministicIntentResolver(),
  ) = DeterministicOperationDispatcher(
    resolver,
    AgentToolExecutor(AgentToolRegistry(listOf(tool))),
  )

  @Test
  fun batteryRequestExecutesWithoutModelAdapterAndCapturesAuthoritativeResult() = runBlocking {
    val tool = RecordingTool()
    val result = dispatcher(tool).dispatch("battery percentage", "session", "turn")

    assertTrue(result is DeterministicDispatchResult.Executed)
    result as DeterministicDispatchResult.Executed
    assertEquals("android.device.battery_status", result.request.operationId)
    assertEquals("battery_status", tool.lastArguments?.get("operation")?.asString)
    assertEquals(1, tool.calls)
    assertEquals("session", result.execution.authoritativeResult.sessionId)
    assertEquals("turn", result.execution.authoritativeResult.userTurnId)
    assertEquals(57, result.execution.authoritativeResult.structuredValue?.asJsonObject?.get("battery_percent")?.asInt)
    assertTrue(result.execution.authoritativeResult.succeeded)
  }

  @Test
  fun preResolvedRequestExecutesDirectlyThroughSharedExecutor() = runBlocking {
    val tool = RecordingTool()
    val request = DeterministicIntentResolver().resolve("battery status", "session-x", "turn-x")
      as IntentResolution.Resolved
    val result = dispatcher(tool).dispatch(request.request, "call-x")

    assertEquals("android.device.battery_status", result.request.operationId)
    assertEquals("call-x", result.execution.authoritativeResult.toolCallId)
    assertEquals(1, tool.calls)
  }

  @Test
  fun unsupportedPhraseDoesNotCallProvider() = runBlocking {
    val tool = RecordingTool()
    assertEquals(DeterministicDispatchResult.Unsupported, dispatcher(tool).dispatch("tell me a joke"))
    assertEquals(0, tool.calls)
  }

  @Test
  fun ambiguousAliasDoesNotCallProvider() = runBlocking {
    val tool = RecordingTool()
    val resolver = DeterministicIntentResolver(
      listOf(
        DeterministicOperation("first", tool.name, "battery_status", setOf("status")),
        DeterministicOperation("second", tool.name, "device_info", setOf("status")),
      ),
    )
    val result = dispatcher(tool, resolver).dispatch("status")
    assertTrue(result is DeterministicDispatchResult.Ambiguous)
    assertEquals(setOf("first", "second"), (result as DeterministicDispatchResult.Ambiguous).operationIds)
    assertEquals(0, tool.calls)
  }

  @Test
  fun failedProviderResultIsCapturedAsNonAuthoritative() = runBlocking {
    val tool = RecordingTool(resultText = "permission denied")
    val registry = AgentToolRegistry(listOf(object : AgentTool by tool {
      override suspend fun execute(arguments: JsonObject) =
        AgentToolResult("permission denied", isSuccessful = false, outcome = AgentToolOutcome.DENIED)
    }))
    val dispatcher = DeterministicOperationDispatcher(
      DeterministicIntentResolver(),
      AgentToolExecutor(registry),
    )
    val result = dispatcher.dispatch("battery", "s", "t")
    assertTrue(result is DeterministicDispatchResult.Executed)
    val captured = (result as DeterministicDispatchResult.Executed).execution.authoritativeResult
    assertFalse(captured.succeeded)
    assertFalse(captured.isEligibleForFacts)
    assertEquals(AgentToolOutcome.DENIED, captured.outcome)
  }
}
