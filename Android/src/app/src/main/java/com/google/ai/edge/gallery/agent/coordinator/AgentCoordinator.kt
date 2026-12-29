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

import com.google.ai.edge.litertlm.Contents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Terminal status for one coordinator run. */
enum class AgentRunStatus { COMPLETED, FAILED, TURN_LIMIT_REACHED }

/** A complete, inspectable record of one agent run. */
data class AgentRunResult(
  val status: AgentRunStatus,
  val finalText: String,
  val modelTurns: Int,
  val toolCalls: Int,
  val messages: List<AgentMessage>,
  /** Successful and failed bounded tool results captured for this run only. */
  val authoritativeToolResults: List<AuthoritativeToolResult> = emptyList(),
  /** Image artifacts returned by a completed model turn. */
  val generatedImages: List<com.google.ai.edge.gallery.data.cloud.CloudGeneratedImage> = emptyList(),
) {
  val isSuccessful: Boolean get() = status == AgentRunStatus.COMPLETED
}

/** Model-neutral tool-use loop. The coordinator is the only component that executes tools. */
class AgentCoordinator(
  private val model: AgentModel,
  private val tools: AgentToolRegistry,
  private val maxModelTurns: Int = DEFAULT_MAX_MODEL_TURNS,
  private val resultBudget: AgentToolResultBudget = AgentToolResultBudget(),
  /** Dynamic model-visible allowlist; the full registry remains available for dispatch. */
  private val visibleToolNames: (() -> Set<String>)? = null,
) {
  private val runMutex = Mutex()
  private val conversationMessages = mutableListOf<AgentMessage>()
  // Call IDs are protocol identifiers. Reuse within a conversation must not repeat side effects.
  private val observedToolCallIds = mutableSetOf<String>()
  private val toolExecutor = AgentToolExecutor(tools, resultBudget)

  init {
    require(maxModelTurns > 0) { "maxModelTurns must be greater than zero." }
  }

  /**
   * Runs one user turn while retaining coordinator history for the lifetime of its model
   * conversation. A cancelled turn is rolled back in coordinator memory; the owner must discard
   * the associated native conversation because its KV cache may contain a partial turn.
   */
  suspend fun run(
    userInput: String,
    userContents: Contents? = null,
    extraContext: Map<String, Any> = emptyMap(),
    sessionId: String? = null,
    userTurnId: String? = null,
    onModelTurnStarted: () -> Unit = {},
    onModelTextDelta: suspend (String) -> Unit = {},
    onToolResult: suspend (AuthoritativeToolResult) -> Unit = {},
    onToolExecutionStarted: () -> Unit = {},
  ): AgentRunResult =
    runMutex.withLock {
      require(userInput.isNotBlank() || userContents != null) {
        "User input or multimodal contents must not be empty."
      }
      val previousSize = conversationMessages.size
      toolExecutor.resetBudget()
      conversationMessages += AgentMessage(
        AgentMessage.Role.USER,
        content = userInput,
        userContents = userContents,
        extraContext = extraContext,
      )
      var modelTurns = 0
      var toolCalls = 0
      val authoritativeToolResults = mutableListOf<AuthoritativeToolResult>()

      try {
        while (modelTurns < maxModelTurns) {
          val pendingMessages = conversationMessages.toList()
          val response = try {
            onModelTurnStarted()
            if (model is StreamingAgentModel) {
              model.generate(pendingMessages, onModelTextDelta)
            } else {
              model.generate(pendingMessages)
            }
          } finally {
            clearTransientToolImages()
          }
          modelTurns++
          when (response) {
            is AgentModelResponse.FinalAnswer -> {
              conversationMessages += AgentMessage(
                AgentMessage.Role.ASSISTANT,
                content = response.text,
              )
              return@withLock AgentRunResult(
                AgentRunStatus.COMPLETED,
                response.text,
                modelTurns,
                toolCalls,
                conversationMessages.toList(),
                authoritativeToolResults.toList(),
                response.images,
              )
            }
            is AgentModelResponse.ToolCall -> {
              if (response.precedingText.isNotEmpty()) {
                conversationMessages += AgentMessage(
                  AgentMessage.Role.ASSISTANT,
                  content = response.precedingText,
                )
              }
              executeToolCalls(listOf(response), conversationMessages, authoritativeToolResults, sessionId, userTurnId, onToolResult, onToolExecutionStarted)
              toolCalls++
            }
            is AgentModelResponse.ToolCalls -> {
              if (response.precedingText.isNotEmpty()) {
                conversationMessages += AgentMessage(
                  AgentMessage.Role.ASSISTANT,
                  content = response.precedingText,
                )
              }
              executeToolCalls(response.calls, conversationMessages, authoritativeToolResults, sessionId, userTurnId, onToolResult, onToolExecutionStarted)
              toolCalls += response.calls.size
            }
          }
        }

        val limitMessage =
          "Agent stopped after reaching the configured limit of " + maxModelTurns + " model turns."
        clearTransientToolImages()
        AgentRunResult(
          AgentRunStatus.TURN_LIMIT_REACHED,
          limitMessage,
          modelTurns,
          toolCalls,
          conversationMessages.toList(),
          authoritativeToolResults.toList(),
        )
      } catch (cancelled: CancellationException) {
        rollbackTo(previousSize)
        throw cancelled
      } catch (error: Exception) {
        rollbackTo(previousSize)
        throw error
      }
    }

  /** Clears model-side coordinator history when the owning conversation is reset or discarded. */
  suspend fun reset() {
    runMutex.withLock {
      conversationMessages.forEach { it.toolImageBytes?.fill(0) }
      conversationMessages.clear()
      observedToolCallIds.clear()
    }
  }

  private suspend fun executeToolCalls(
    calls: List<AgentModelResponse.ToolCall>,
    messages: MutableList<AgentMessage>,
    authoritativeResults: MutableList<AuthoritativeToolResult>,
    sessionId: String?,
    userTurnId: String?,
    onToolResult: suspend (AuthoritativeToolResult) -> Unit,
    onToolExecutionStarted: () -> Unit,
  ) {
    // Preserve the model's complete batch before executing any member of it.
    calls.forEach { call ->
      messages += AgentMessage(
        role = AgentMessage.Role.ASSISTANT,
        toolCallId = retainedCallId(call.callId),
        toolName = call.name,
        toolArguments = call.arguments.deepCopy(),
        providerToolCallId = call.providerToolCallId,
        providerCallPartJson = call.providerCallPartJson,
      )
    }
    // Execute sequentially: shell sessions are stateful and ordering must be deterministic.
    calls.forEach { call ->
      val invocation = AgentToolInvocation(
        toolName = call.name,
        arguments = call.arguments.deepCopy(),
        callId = call.callId,
      )
      val toolExecutionStartedAt = System.nanoTime()
      val execution = when {
        call.callId.isBlank() || call.callId.length > AgentToolExecutor.MAX_CALL_ID_LENGTH ->
          toolExecutor.rejectInvalidCallId(invocation, sessionId, userTurnId)
        !observedToolCallIds.add(call.callId) -> toolExecutor.rejectDuplicateCallId(invocation, sessionId, userTurnId)
        else -> {
          onToolExecutionStarted()
          toolExecutor.execute(
            invocation = invocation,
            sessionId = sessionId,
            userTurnId = userTurnId,
            allowedToolNames = visibleToolNames?.invoke(),
          )
        }
      }
      (model as? AgentToolExecutionMetricsObserver)?.onToolExecutionElapsed(
        ((System.nanoTime() - toolExecutionStartedAt) / 1_000_000L).coerceAtLeast(0L),
      )
      val result = execution.result
      val authoritative = execution.authoritativeResult
      authoritativeResults += authoritative
      val toolMessage = AgentMessage(
        role = AgentMessage.Role.TOOL,
        content = result.content,
        toolCallId = retainedCallId(call.callId),
        toolName = call.name,
        toolSucceeded = result.isSuccessful,
        toolImageBytes = result.imageBytes,
        providerToolCallId = call.providerToolCallId,
        providerCallPartJson = call.providerCallPartJson,
      )
      messages += toolMessage
      (model as? AgentConversationHistoryObserver)?.onToolResult(toolMessage)
      // Publish/persist only after the provider-native transcript observer has received the
      // correlated result, so an interrupted multi-step turn can be restored faithfully.
      onToolResult(authoritative)
    }
  }

  private fun retainedCallId(callId: String): String =
    if (callId.isBlank() || callId.length > AgentToolExecutor.MAX_CALL_ID_LENGTH) "" else callId

  /** Erases image payloads from a failed/cancelled turn before rolling history back. */
  private fun rollbackTo(previousSize: Int) {
    while (conversationMessages.size > previousSize) {
      conversationMessages.removeAt(conversationMessages.lastIndex).toolImageBytes?.fill(0)
    }
  }

  /** Raw screenshot bytes must not remain in coordinator history after LiteRT-LM consumes them. */
  private fun clearTransientToolImages() {
    for (index in conversationMessages.indices) {
      val message = conversationMessages[index]
      val imageBytes = message.toolImageBytes ?: continue
      imageBytes.fill(0)
      conversationMessages[index] = message.copy(toolImageBytes = null)
    }
  }

  companion object {
    const val DEFAULT_MAX_MODEL_TURNS = 8
  }
}