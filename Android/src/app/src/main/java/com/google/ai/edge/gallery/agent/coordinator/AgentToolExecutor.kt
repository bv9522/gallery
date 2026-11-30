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
) {
  fun resetBudget() = resultBudget.reset()

  /** Reject a missing protocol call ID before provider dispatch. */
  fun rejectInvalidCallId(
    invocation: AgentToolInvocation,
    sessionId: String? = null,
    userTurnId: String? = null,
  ): AgentToolExecution = rejected(
    invocation = invocation.copy(callId = invocation.callId.take(MAX_CALL_ID_LENGTH)),
    dispatchStatus = "rejected_invalid_call_id",
    message = "Tool call was rejected because its protocol call ID is blank or exceeds the allowed length.",
    startedAtNanos = System.nanoTime(),
    sessionId = sessionId,
    userTurnId = userTurnId,
  )

  /** Reject a repeated non-empty model call ID without invoking its provider again. */
  fun rejectDuplicateCallId(
    invocation: AgentToolInvocation,
    sessionId: String? = null,
    userTurnId: String? = null,
  ): AgentToolExecution = rejected(
    invocation = invocation,
    dispatchStatus = "rejected_duplicate_call_id",
    message = "Duplicate tool call ID '" + invocation.callId + "' was rejected to prevent repeated execution.",
    startedAtNanos = System.nanoTime(),
    sessionId = sessionId,
    userTurnId = userTurnId,
  )

  suspend fun execute(
    invocation: AgentToolInvocation,
    sessionId: String? = null,
    userTurnId: String? = null,
    allowedToolNames: Set<String>? = null,
  ): AgentToolExecution {
    val startedAtNanos = System.nanoTime()
    if (allowedToolNames != null && invocation.toolName !in allowedToolNames) {
      return rejected(
        invocation, "rejected_not_exposed",
        "Tool '${invocation.toolName}' is not currently allowed for this request.",
        startedAtNanos, sessionId, userTurnId,
      )
    }
    val tool = tools.find(invocation.toolName) ?: return rejected(
      invocation, "rejected_unknown_tool",
      "Unknown tool '${invocation.toolName}'. Use the available discovery tools to find the correct capability before retrying.",
      startedAtNanos, sessionId, userTurnId,
    )
    val result = try {
      tool.execute(invocation.arguments.deepCopy())
    } catch (cancelled: CancellationException) {
      AgentExecutionDiagnostics.recordToolDispatch(
        invocation.toolName, invocation.arguments, "cancelled", false, elapsedMs(startedAtNanos), "cancelled",
      )
      throw cancelled
    } catch (error: Exception) {
      AgentToolResult(
        content = "Tool '${invocation.toolName}' failed unexpectedly (" + error.javaClass.simpleName + "). Details were withheld.",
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
      invocation.toolName, invocation.arguments, "dispatched", finalResult.isSuccessful,
      elapsedMs(startedAtNanos), if (finalResult.isSuccessful) null else finalResult.content,
    )
    return captured(invocation, finalResult, sessionId, userTurnId)
  }

  private fun rejected(
    invocation: AgentToolInvocation,
    dispatchStatus: String,
    message: String,
    startedAtNanos: Long,
    sessionId: String?,
    userTurnId: String?,
  ): AgentToolExecution {
    val result = AgentToolResult(message, isSuccessful = false)
    AgentExecutionDiagnostics.recordToolDispatch(
      invocation.toolName, invocation.arguments, dispatchStatus, false, elapsedMs(startedAtNanos), message,
    )
    return captured(invocation, result, sessionId, userTurnId)
  }

  private fun captured(
    invocation: AgentToolInvocation,
    result: AgentToolResult,
    sessionId: String?,
    userTurnId: String?,
  ): AgentToolExecution = AgentToolExecution(
    result = result,
    authoritativeResult = AuthoritativeToolResult.capture(
      invocation, result, result.content, sessionId, userTurnId,
    ),
  )

  private fun elapsedMs(startedAtNanos: Long): Long =
    ((System.nanoTime() - startedAtNanos) / 1_000_000).coerceAtLeast(0)
  companion object {
    const val MAX_CALL_ID_LENGTH = 128
  }
}

data class AgentToolExecution(
  val result: AgentToolResult,
  val authoritativeResult: AuthoritativeToolResult,
)
