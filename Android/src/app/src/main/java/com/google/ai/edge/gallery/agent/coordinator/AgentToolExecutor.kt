/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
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

import com.google.ai.edge.gallery.agent.AgentExecutionDiagnostics
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException

/**
 * Executes one already-resolved tool call without consulting or invoking an agent model.
 *
 * This is the shared execution boundary for model-driven and deterministic callers. It deliberately
 * delegates authorization and provider behavior to the registered AgentTool implementation.
 */
class AgentToolExecutor(
  private val tools: AgentToolRegistry,
  private val resultBudget: AgentToolResultBudget = AgentToolResultBudget(),
  private val visibleToolNames: (() -> Set<String>)? = null,
) {
  fun resetBudget() = resultBudget.reset()

  suspend fun execute(
    call: AgentModelResponse.ToolCall,
    sessionId: String? = null,
    userTurnId: String? = null,
  ): AgentToolExecution {
    val startedAtNanos = System.nanoTime()
    val visibleNames = visibleToolNames?.invoke()
    if (visibleNames != null && call.name !in visibleNames) {
      return rejected(
        call, "rejected_not_exposed",
        "Tool '${call.name}' is not currently exposed for this task. Discover and activate its capability group first.",
        startedAtNanos, sessionId, userTurnId,
      )
    }
    val tool = tools.find(call.name) ?: return rejected(
      call, "rejected_unknown_tool",
      "Unknown tool '${call.name}'. Use the available discovery tools to find the correct capability before retrying.",
      startedAtNanos, sessionId, userTurnId,
    )
    val result = try {
      tool.execute(call.arguments.deepCopy())
    } catch (cancelled: CancellationException) {
      AgentExecutionDiagnostics.recordToolDispatch(
        call.name, call.arguments, "cancelled", false, elapsedMs(startedAtNanos), "cancelled",
      )
      throw cancelled
    } catch (error: Exception) {
      AgentToolResult(
        content = "Tool '${call.name}' failed: " + (error.message ?: error.javaClass.simpleName),
        isSuccessful = false,
      )
    }
    val boundedImage = result.imageBytes?.let(resultBudget::constrainImage)
    val imageRejected = result.imageBytes != null && boundedImage == null
    if (imageRejected) result.imageBytes?.fill(0)
    val boundedContent = resultBudget.constrain(
      if (imageRejected) result.content + "\nImage payload omitted because the multimodal result budget was exceeded."
      else result.content
    )
    val finalResult = result.copy(
      content = boundedContent,
      isSuccessful = result.isSuccessful && !imageRejected,
      outcome = if (imageRejected) AgentToolOutcome.FAILED else result.outcome,
      imageBytes = boundedImage,
      structuredContent = result.structuredContent?.takeIf {
        boundedContent == result.content && it.toString() == boundedContent
      }?.deepCopy(),
      shellDetails = result.shellDetails?.let { details ->
        if (boundedContent == result.content) details
        else details.copy(stdout = "", stderr = "", outputTruncated = true)
      },
    )
    AgentExecutionDiagnostics.recordToolDispatch(
      call.name, call.arguments, "dispatched", finalResult.isSuccessful,
      elapsedMs(startedAtNanos), if (finalResult.isSuccessful) null else finalResult.content,
    )
    return captured(call, finalResult, sessionId, userTurnId)
  }

  private fun rejected(
    call: AgentModelResponse.ToolCall,
    dispatchStatus: String,
    message: String,
    startedAtNanos: Long,
    sessionId: String?,
    userTurnId: String?,
  ): AgentToolExecution {
    val result = AgentToolResult(message, isSuccessful = false)
    AgentExecutionDiagnostics.recordToolDispatch(
      call.name, call.arguments, dispatchStatus, false, elapsedMs(startedAtNanos), message,
    )
    return captured(call, result, sessionId, userTurnId)
  }

  private fun captured(
    call: AgentModelResponse.ToolCall,
    result: AgentToolResult,
    sessionId: String?,
    userTurnId: String?,
  ): AgentToolExecution = AgentToolExecution(
    result = result,
    authoritativeResult = AuthoritativeToolResult.capture(
      call, result, result.content, sessionId, userTurnId,
    ),
  )

  private fun elapsedMs(startedAtNanos: Long): Long =
    ((System.nanoTime() - startedAtNanos) / 1_000_000).coerceAtLeast(0)
}

data class AgentToolExecution(
  val result: AgentToolResult,
  val authoritativeResult: AuthoritativeToolResult,
)
