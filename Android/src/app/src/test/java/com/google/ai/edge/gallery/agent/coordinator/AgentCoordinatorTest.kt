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

package com.google.ai.edge.gallery.agent.coordinator

import com.google.gson.JsonObject
import com.google.ai.edge.gallery.data.cloud.CloudGeneratedImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentCoordinatorTest {
  @Test
  fun mockModelToolCallReturnsShellResultBeforeFinalAnswer() = runBlocking {
    val observedCommands = mutableListOf<String>()
    val shellTool = object : AgentTool {
      override val name = "shell"
      override val description = "Execute an Android shell command."

      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        val command = arguments.get("command")?.asString
          ?: return AgentToolResult("Missing command.", isSuccessful = false)
        observedCommands += command
        return AgentToolResult("uid=2000(shell)")
      }
    }

    var modelTurn = 0
    val mockModel = AgentModel { history ->
      modelTurn++
      if (modelTurn == 1) {
        AgentModelResponse.ToolCall(
          name = "shell",
          arguments = JsonObject().apply { addProperty("command", "id") },
          callId = "call-1",
        )
      } else {
        assertEquals("uid=2000(shell)", history.last().content)
        assertEquals(AgentMessage.Role.TOOL, history.last().role)
        AgentModelResponse.FinalAnswer("The command ran as Android shell UID 2000.")
      }
    }

    val coordinator = AgentCoordinator(mockModel, AgentToolRegistry(listOf(shellTool)))
    val result = coordinator.run("Check the Android shell identity.")

    assertEquals(AgentRunStatus.COMPLETED, result.status)
    assertEquals("The command ran as Android shell UID 2000.", result.finalText)
    assertEquals(2, result.modelTurns)
    assertEquals(1, result.toolCalls)
    assertEquals(listOf("id"), observedCommands)
  }


  @Test
  fun toolCallBatchExecutesEveryCallSequentiallyAndReturnsEveryResult() = runBlocking {
    val executionOrder = mutableListOf<String>()
    val tool = object : AgentTool {
      override val name = "record"
      override val description = "Record a value."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        val value = arguments.get("value").asString
        executionOrder += value
        return AgentToolResult("recorded:$value")
      }
    }
    var turns = 0
    val model = AgentModel { history ->
      turns++
      if (turns == 1) {
        AgentModelResponse.ToolCalls(
          listOf(
            AgentModelResponse.ToolCall("record", JsonObject().apply { addProperty("value", "one") }, "1"),
            AgentModelResponse.ToolCall("record", JsonObject().apply { addProperty("value", "two") }, "2"),
          )
        )
      } else {
        val results = history.filter { it.role == AgentMessage.Role.TOOL }
        assertEquals(listOf("recorded:one", "recorded:two"), results.map { it.content })
        AgentModelResponse.FinalAnswer("Both tools completed.")
      }
    }

    val result = AgentCoordinator(model, AgentToolRegistry(listOf(tool))).run("Record two values.")

    assertEquals(AgentRunStatus.COMPLETED, result.status)
    assertEquals(2, result.toolCalls)
    assertEquals(listOf("one", "two"), executionOrder)
  }

  @Test
  fun duplicateCallIdInOneBatchExecutesOnlyFirstAndReturnsCapturedRejection() = runBlocking {
    var providerExecutions = 0
    val tool = object : AgentTool {
      override val name = "side_effect"
      override val description = "Test side effect."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        providerExecutions++
        return AgentToolResult("executed")
      }
    }
    var modelTurns = 0
    val model = AgentModel { history ->
      modelTurns++
      if (modelTurns == 1) {
        AgentModelResponse.ToolCalls(
          listOf(
            AgentModelResponse.ToolCall("side_effect", JsonObject(), "duplicate-id"),
            AgentModelResponse.ToolCall("side_effect", JsonObject(), "duplicate-id"),
          )
        )
      } else {
        val toolResults = history.filter { it.role == AgentMessage.Role.TOOL }
        assertEquals(2, toolResults.size)
        assertEquals("executed", toolResults[0].content)
        assertTrue(toolResults[1].content.contains("Duplicate tool call ID"))
        AgentModelResponse.FinalAnswer("The duplicate was rejected.")
      }
    }

    val result = AgentCoordinator(model, AgentToolRegistry(listOf(tool))).run("Perform the action.")

    assertEquals(AgentRunStatus.COMPLETED, result.status)
    assertEquals(2, result.toolCalls)
    assertEquals(1, providerExecutions)
    assertEquals(2, result.authoritativeToolResults.size)
    assertTrue(result.authoritativeToolResults[0].succeeded)
    assertFalse(result.authoritativeToolResults[1].succeeded)
    assertEquals("duplicate-id", result.authoritativeToolResults[1].toolCallId)
  }

  @Test
  fun duplicateCallIdAcrossUserTurnsDoesNotRepeatProviderSideEffect() = runBlocking {
    var providerExecutions = 0
    val tool = object : AgentTool {
      override val name = "once"
      override val description = "One-shot test operation."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        providerExecutions++
        return AgentToolResult("executed")
      }
    }
    var modelTurn = 0
    val model = AgentModel { history ->
      modelTurn++
      when (modelTurn) {
        1, 3 -> AgentModelResponse.ToolCall("once", JsonObject(), "conversation-call-id")
        else -> {
          if (modelTurn == 2) {
            assertEquals("executed", history.last().content)
          } else {
            assertTrue(history.last().content.contains("Duplicate tool call ID"))
          }
          AgentModelResponse.FinalAnswer("Finished.")
        }
      }
    }
    val coordinator = AgentCoordinator(model, AgentToolRegistry(listOf(tool)))

    coordinator.run("First turn.")
    val second = coordinator.run("Second turn.")

    assertEquals(AgentRunStatus.COMPLETED, second.status)
    assertEquals(1, providerExecutions)
    assertFalse(second.authoritativeToolResults.single().succeeded)
    assertEquals("conversation-call-id", second.authoritativeToolResults.single().toolCallId)
  }

  @Test
  fun duplicateCallIdAfterFailedProviderExecutionIsStillRejected() = runBlocking {
    var providerExecutions = 0
    var modelTurn = 0
    val tool = object : AgentTool {
      override val name = "uncertain_side_effect"
      override val description = "May fail after attempting an action."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        providerExecutions++
        return AgentToolResult("Provider failed.", isSuccessful = false)
      }
    }
    val model = AgentModel { history ->
      modelTurn++
      when (modelTurn) {
        1, 3 -> AgentModelResponse.ToolCall("uncertain_side_effect", JsonObject(), "possibly-executed")
        2 -> {
          assertTrue(history.last().content.contains("Provider failed"))
          AgentModelResponse.FinalAnswer("First attempt failed.")
        }
        else -> {
          assertTrue(history.last().content.contains("Duplicate tool call ID"))
          AgentModelResponse.FinalAnswer("Retry blocked.")
        }
      }
    }
    val coordinator = AgentCoordinator(model, AgentToolRegistry(listOf(tool)))

    coordinator.run("Attempt action.")
    val retry = coordinator.run("Retry action.")

    assertEquals(AgentRunStatus.COMPLETED, retry.status)
    assertEquals(1, providerExecutions)
    assertFalse(retry.authoritativeToolResults.single().succeeded)
  }

  @Test
  fun resetClearsDuplicateCallIdTrackingForNewConversation() = runBlocking {
    var providerExecutions = 0
    var modelTurns = 0
    val tool = object : AgentTool {
      override val name = "resettable"
      override val description = "Reset test."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        providerExecutions++
        return AgentToolResult("executed")
      }
    }
    val model = AgentModel { history ->
      modelTurns++
      if (modelTurns % 2 == 1) {
        AgentModelResponse.ToolCall("resettable", JsonObject(), "reused-id")
      } else {
        AgentModelResponse.FinalAnswer("Done.")
      }
    }
    val coordinator = AgentCoordinator(model, AgentToolRegistry(listOf(tool)))

    coordinator.run("Before reset.")
    coordinator.reset()
    val afterReset = coordinator.run("New conversation.")

    assertEquals(AgentRunStatus.COMPLETED, afterReset.status)
    assertEquals(2, providerExecutions)
    assertTrue(afterReset.authoritativeToolResults.single().succeeded)
  }

  @Test
  fun blankCallIdFailsClosedBeforeProviderExecution() = runBlocking {
    var providerExecutions = 0
    var modelTurns = 0
    val tool = object : AgentTool {
      override val name = "requires_id"
      override val description = "Test operation."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        providerExecutions++
        return AgentToolResult("side effect")
      }
    }
    val model = AgentModel { history ->
      modelTurns++
      if (modelTurns == 1) AgentModelResponse.ToolCall("requires_id", JsonObject(), "   ")
      else {
        assertTrue(history.last().content.contains("call ID is blank or exceeds the allowed length"))
        AgentModelResponse.FinalAnswer("Rejected safely.")
      }
    }
    val result = AgentCoordinator(model, AgentToolRegistry(listOf(tool))).run("Try it")

    assertEquals(AgentRunStatus.COMPLETED, result.status)
    assertEquals(0, providerExecutions)
    assertEquals(2, modelTurns)
    assertFalse(result.authoritativeToolResults.single().succeeded)
  }

  @Test
  fun oversizedCallIdFailsClosedBeforeProviderExecution() = runBlocking {
    var providerExecutions = 0
    var modelTurns = 0
    val tool = object : AgentTool {
      override val name = "requires_id"
      override val description = "Test operation."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        providerExecutions++
        return AgentToolResult("side effect")
      }
    }
    val oversizedId = "x".repeat(AgentToolExecutor.MAX_CALL_ID_LENGTH + 1)
    val model = AgentModel { history ->
      modelTurns++
      if (modelTurns == 1) AgentModelResponse.ToolCall("requires_id", JsonObject(), oversizedId)
      else {
        assertTrue(history.last().content.contains("allowed length"))
        AgentModelResponse.FinalAnswer("Rejected safely.")
      }
    }
    val result = AgentCoordinator(model, AgentToolRegistry(listOf(tool))).run("Try it")

    assertEquals(AgentRunStatus.COMPLETED, result.status)
    assertEquals(0, providerExecutions)
    assertEquals(2, modelTurns)
    assertFalse(result.authoritativeToolResults.single().succeeded)
    assertTrue(result.messages.filter { it.toolCallId != null }.all { it.toolCallId == "" })
    assertEquals("", result.authoritativeToolResults.single().toolCallId)
  }

  @Test
  fun unknownToolIsReturnedWithoutDumpingTheApplicationRegistry() = runBlocking {
    val internalTool = testTool("internal_only_capability")
    var modelTurn = 0
    val model = AgentModel { history ->
      modelTurn++
      if (modelTurn == 1) {
        AgentModelResponse.ToolCall("missing", JsonObject(), "unknown-1")
      } else {
        val error = history.last().content
        assertTrue(error.contains("Unknown tool 'missing'"))
        assertTrue(error.contains("discovery tools"))
        assertFalse(error.contains("internal_only_capability"))
        AgentModelResponse.FinalAnswer("I could not find that tool.")
      }
    }

    val result = AgentCoordinator(
      model = model,
      tools = AgentToolRegistry(listOf(internalTool)),
      visibleToolNames = { setOf("missing") },
    ).run("Do something.")

    assertEquals(AgentRunStatus.COMPLETED, result.status)
    assertEquals(1, result.toolCalls)
    assertEquals(2, result.modelTurns)
  }

  @Test
  fun toolExceptionIsReturnedToModelInsteadOfCrashingLoop() = runBlocking {
    val failingTool = object : AgentTool {
      override val name = "failure"
      override val description = "Always fails."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        error("simulated failure")
      }
    }
    var modelTurn = 0
    val model = AgentModel {
      modelTurn++
      if (modelTurn == 1) {
        AgentModelResponse.ToolCall("failure", JsonObject(), "failure-1")
      } else {
        assertTrue(it.last().content.contains("IllegalStateException"))
        assertTrue(it.last().content.contains("Details were withheld"))
        assertFalse(it.last().content.contains("simulated failure"))
        AgentModelResponse.FinalAnswer("Recovered.")
      }
    }

    val result = AgentCoordinator(model, AgentToolRegistry(listOf(failingTool))).run("Recover.")
    assertEquals(AgentRunStatus.COMPLETED, result.status)
    assertEquals("Recovered.", result.finalText)
  }

  @Test
  fun turnLimitStopsRepeatedToolRequests() = runBlocking {
    val tool = object : AgentTool {
      override val name = "noop"
      override val description = "Does nothing."
      override suspend fun execute(arguments: JsonObject) = AgentToolResult("done")
    }
    val model = AgentModel {
      AgentModelResponse.ToolCall("noop", JsonObject(), "repeat-" + it.size)
    }

    val result = AgentCoordinator(model, AgentToolRegistry(listOf(tool)), maxModelTurns = 2)
      .run("Keep working.")
    assertEquals(AgentRunStatus.TURN_LIMIT_REACHED, result.status)
    assertEquals(2, result.modelTurns)
    assertEquals(2, result.toolCalls)
    assertFalse(result.isSuccessful)
  }

  @Test
  fun cancellationPropagatesToCaller() = runBlocking {
    val model = AgentModel { throw CancellationException("cancelled") }
    try {
      AgentCoordinator(model, AgentToolRegistry(emptyList())).run("Cancel.")
      throw AssertionError("Expected cancellation to propagate.")
    } catch (_: CancellationException) {
      assertTrue(true)
    }
  }

  @Test
  fun providerCancellationPropagatesAndStopsCoordinatorLoop() = runBlocking {
    var providerExecutions = 0
    var modelCalls = 0
    val tool = object : AgentTool {
      override val name = "cancelled_provider"
      override val description = "Cancels execution."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        providerExecutions++
        throw CancellationException("provider cancelled")
      }
    }
    val model = AgentModel {
      modelCalls++
      AgentModelResponse.ToolCall("cancelled_provider", JsonObject(), "cancelled-call")
    }

    try {
      AgentCoordinator(model, AgentToolRegistry(listOf(tool))).run("Run the cancellation test.")
      throw AssertionError("Expected provider cancellation to propagate.")
    } catch (cancelled: CancellationException) {
      assertEquals("provider cancelled", cancelled.message)
    }

    assertEquals(1, providerExecutions)
    assertEquals(1, modelCalls)
  }

  @Test
  fun coordinatorRetainsConversationHistoryAcrossUserTurns() = runBlocking {
    var calls = 0
    val model = AgentModel { history ->
      calls++
      if (calls == 1) {
        AgentModelResponse.FinalAnswer("First answer.")
      } else {
        assertEquals(
          listOf(
            AgentMessage.Role.USER,
            AgentMessage.Role.ASSISTANT,
            AgentMessage.Role.USER,
          ),
          history.map { it.role },
        )
        assertEquals("First question.", history[0].content)
        assertEquals("First answer.", history[1].content)
        assertEquals("Second question.", history[2].content)
        AgentModelResponse.FinalAnswer("Second answer.")
      }
    }
    val coordinator = AgentCoordinator(model, AgentToolRegistry(emptyList()))

    coordinator.run("First question.")
    val second = coordinator.run("Second question.")

    assertEquals("Second answer.", second.finalText)
    assertEquals(4, second.messages.size)
  }

  @Test
  fun duplicateToolNamesAreRejected() {
    val first = testTool("duplicate")
    val second = testTool("duplicate")
    try {
      AgentToolRegistry(listOf(first, second))
      throw AssertionError("Expected duplicate names to be rejected.")
    } catch (expected: IllegalArgumentException) {
      assertTrue(expected.message.orEmpty().contains("Duplicate"))
    }
  }

  @Test
  fun coordinatorBoundsToolResultsBeforeAddingThemToConversationHistory() = runBlocking {
    val largeResultTool = object : AgentTool {
      override val name = "large_result"
      override val description = "Returns a large result."
      override suspend fun execute(arguments: JsonObject) =
        AgentToolResult("BEGIN" + "x".repeat(500) + "END")
    }
    var turns = 0
    val model = AgentModel { history ->
      turns++
      if (turns == 1) {
        AgentModelResponse.ToolCall("large_result", JsonObject(), "large-1")
      } else {
        val toolResult = history.last()
        assertEquals(AgentMessage.Role.TOOL, toolResult.role)
        assertTrue(toolResult.content.contains("TRUNCATED original_chars=508"))
        assertTrue(toolResult.content.length <= 100)
        AgentModelResponse.FinalAnswer("The result was bounded.")
      }
    }

    val coordinator = AgentCoordinator(
      model = model,
      tools = AgentToolRegistry(listOf(largeResultTool)),
      resultBudget = AgentToolResultBudget(maxCharsPerTool = 100, maxCharsPerTurn = 200),
    )
    val result = coordinator.run("Read the large result.")

    assertEquals(AgentRunStatus.COMPLETED, result.status)
  }

  @Test
  fun multimodalToolImageIsPassedToModelAndErasedAfterInference() = runBlocking {
    val imageBytes = byteArrayOf(1, 2, 3, 4)
    val imageTool = object : AgentTool {
      override val name = "capture"
      override val description = "Capture a bounded image."
      override suspend fun execute(arguments: JsonObject) =
        AgentToolResult("Screenshot attached.", imageBytes = imageBytes)
    }
    var turn = 0
    var modelObservedBytes: ByteArray? = null
    val model = AgentModel { history ->
      turn++
      if (turn == 1) {
        AgentModelResponse.ToolCall("capture", JsonObject(), "capture-1")
      } else {
        val toolMessage = history.last()
        assertEquals(AgentMessage.Role.TOOL, toolMessage.role)
        assertTrue(toolMessage.toolImageBytes!!.contentEquals(byteArrayOf(1, 2, 3, 4)))
        modelObservedBytes = toolMessage.toolImageBytes
        AgentModelResponse.FinalAnswer("I inspected the screenshot.")
      }
    }

    val result = AgentCoordinator(model, AgentToolRegistry(listOf(imageTool)))
      .run("Describe the visible app.")

    assertEquals(AgentRunStatus.COMPLETED, result.status)
    assertTrue(imageBytes.all { it == 0.toByte() })
    assertTrue(modelObservedBytes!!.all { it == 0.toByte() })
    assertNull(result.messages.single { it.role == AgentMessage.Role.TOOL }.toolImageBytes)
  }

  @Test
  fun screenshotBytesAreErasedWhenToolResultGenerationIsCancelled() = runBlocking {
    val imageBytes = byteArrayOf(4, 3, 2, 1)
    val imageTool = object : AgentTool {
      override val name = "capture"
      override val description = "Capture an image."
      override suspend fun execute(arguments: JsonObject) =
        AgentToolResult("Screenshot attached.", imageBytes = imageBytes)
    }
    var turn = 0
    val model = AgentModel {
      turn++
      if (turn == 1) {
        AgentModelResponse.ToolCall("capture", JsonObject(), "capture-cancel")
      } else {
        throw CancellationException("cancel after image handoff")
      }
    }

    try {
      AgentCoordinator(model, AgentToolRegistry(listOf(imageTool))).run("Inspect the screen.")
      throw AssertionError("Expected cancellation.")
    } catch (_: CancellationException) {
      assertTrue(imageBytes.all { it == 0.toByte() })
    }
  }

  @Test
  fun overBudgetImageIsRejectedAndErasedBeforeModelReceivesToolResult() = runBlocking {
    val imageBytes = byteArrayOf(1, 2, 3, 4)
    val imageTool = object : AgentTool {
      override val name = "capture"
      override val description = "Capture an image."
      override suspend fun execute(arguments: JsonObject) =
        AgentToolResult("Screenshot attached.", imageBytes = imageBytes)
    }
    var turn = 0
    val model = AgentModel { history ->
      turn++
      if (turn == 1) {
        AgentModelResponse.ToolCall("capture", JsonObject(), "capture-2")
      } else {
        val toolMessage = history.last()
        assertNull(toolMessage.toolImageBytes)
        assertFalse(toolMessage.toolSucceeded == true)
        assertTrue(toolMessage.content.contains("multimodal result budget"))
        AgentModelResponse.FinalAnswer("The image was rejected.")
      }
    }

    val result = AgentCoordinator(
      model = model,
      tools = AgentToolRegistry(listOf(imageTool)),
      resultBudget = AgentToolResultBudget(
        maxImageBytesPerTool = 3,
        maxImageBytesPerTurn = 3,
      ),
    ).run("Inspect this image.")

    assertEquals(AgentRunStatus.COMPLETED, result.status)
    assertTrue(imageBytes.all { it == 0.toByte() })
  }

  @Test
  fun hiddenToolInFullRegistryIsRejectedUntilItsGroupIsExposed() = runBlocking {
    var hiddenExecutions = 0
    val hiddenTool = object : AgentTool {
      override val name = "hidden_capability"
      override val description = "A capability in an inactive group."
      override suspend fun execute(arguments: JsonObject): AgentToolResult {
        hiddenExecutions++
        return AgentToolResult("must not execute")
      }
    }
    var turns = 0
    val model = AgentModel { history ->
      turns++
      if (turns == 1) {
        AgentModelResponse.ToolCall("hidden_capability", JsonObject(), "hidden-1")
      } else {
        assertTrue(history.last().content.contains("not currently allowed for this request"))
        AgentModelResponse.FinalAnswer("The inactive capability was safely rejected.")
      }
    }
    val coordinator = AgentCoordinator(
      model = model,
      tools = AgentToolRegistry(listOf(hiddenTool)),
      visibleToolNames = { emptySet() },
    )

    val result = coordinator.run("Try an inactive capability.")

    assertTrue(result.isSuccessful)
    assertEquals(0, hiddenExecutions)
  }

  @Test
  fun authoritativeToolResultCallbackPrecedesModelCommentaryAndKeepsSourceValues() = runBlocking {
    val tool = object : AgentTool {
      override val name = "android_device_info"
      override val description = "Returns deterministic device facts."
      override suspend fun execute(arguments: JsonObject) =
        AgentToolResult("""{"battery_percent":51,"temperature_celsius":25.7}""")
    }
    val sequence = mutableListOf<String>()
    var callbackResult: AuthoritativeToolResult? = null
    var turns = 0
    val model = AgentModel {
      turns++
      if (turns == 1) {
        AgentModelResponse.ToolCall("android_device_info", JsonObject(), "device-call-1")
      } else {
        assertEquals(listOf("native-result"), sequence)
        sequence += "model-commentary"
        AgentModelResponse.FinalAnswer("The temperature is 2.7 degrees.")
      }
    }

    val run = AgentCoordinator(model, AgentToolRegistry(listOf(tool))).run(
      userInput = "Read device telemetry.",
      sessionId = "session-m6",
      userTurnId = "turn-m6",
      onToolResult = { result ->
        sequence += "native-result"
        callbackResult = result
      },
    )

    assertEquals(listOf("native-result", "model-commentary"), sequence)
    assertEquals(AgentRunStatus.COMPLETED, run.status)
    assertEquals("session-m6", callbackResult?.sessionId)
    assertEquals("turn-m6", callbackResult?.userTurnId)
    assertEquals("device-call-1", callbackResult?.toolCallId)
    assertEquals("""{"battery_percent":51,"temperature_celsius":25.7}""", callbackResult?.rawContent)
    assertEquals(callbackResult, run.authoritativeToolResults.single())
    assertTrue(run.finalText.contains("2.7"))
  }

  @Test
  fun authoritativeToolResultCallbackRemainsDeliveredWhenFollowingModelTurnFails() = runBlocking {
    val tool = testTool("read_fact")
    var delivered: AuthoritativeToolResult? = null
    var turns = 0
    val model = AgentModel {
      turns++
      if (turns == 1) AgentModelResponse.ToolCall("read_fact", JsonObject(), "fact-call")
      else throw IllegalStateException("model failed after tool execution")
    }

    try {
      AgentCoordinator(model, AgentToolRegistry(listOf(tool))).run(
        userInput = "Read the fact.",
        onToolResult = { delivered = it },
      )
      throw AssertionError("Expected the model turn to fail.")
    } catch (expected: IllegalStateException) {
      assertEquals("model failed after tool execution", expected.message)
      assertEquals("fact-call", delivered?.toolCallId)
      assertEquals("ok", delivered?.rawContent)
      assertTrue(delivered?.succeeded == true)
    }
  }

  private fun testTool(toolName: String) = object : AgentTool {
    override val name = toolName
    override val description = "Test tool."
    override suspend fun execute(arguments: JsonObject) = AgentToolResult("ok")
  }
  @Test
  fun completedModelImageArtifactsArePreservedInRunResult() = runBlocking {
    val png = byteArrayOf(
      0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
      0x00, 0x00, 0x00, 0x00,
    )
    val generated = CloudGeneratedImage.create(png, "image/png")
    val model = AgentModel { AgentModelResponse.FinalAnswer("", listOf(generated)) }

    val result = AgentCoordinator(model, AgentToolRegistry(emptyList()))
      .run("Generate an image.")

    assertEquals(AgentRunStatus.COMPLETED, result.status)
    assertEquals(listOf(generated), result.generatedImages)
  }

}
