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

/**
 * Model-independent deterministic routing and execution seam.
 *
 * This class deliberately accepts the already-built native registry. It does not initialize a
 * model, discover tools through model schemas, or provide an alternate authorization path: the
 * resolved request is passed to [AgentToolExecutor], which invokes the registered provider.
 */
class DeterministicOperationDispatcher(
  private val resolver: DeterministicIntentResolver,
  private val executor: AgentToolExecutor,
) {
  suspend fun dispatch(
    userText: String,
    sessionId: String? = null,
    userTurnId: String? = null,
    callId: String = "deterministic-$userTurnId",
  ): DeterministicDispatchResult =
    when (val resolution = resolver.resolve(userText, sessionId, userTurnId)) {
      is IntentResolution.Unsupported -> DeterministicDispatchResult.Unsupported
      is IntentResolution.Ambiguous -> DeterministicDispatchResult.Ambiguous(resolution.operationIds)
      is IntentResolution.Resolved -> dispatch(resolution.request, callId)
    }

  suspend fun dispatch(
    request: OperationRequest,
    callId: String,
  ): DeterministicDispatchResult.Executed {
    val execution = executor.execute(
      invocation = request.toToolInvocation(callId),
      sessionId = request.sessionId,
      userTurnId = request.userTurnId,
    )
    return DeterministicDispatchResult.Executed(request, execution)
  }
}

/** Resolution outcomes stay explicit so unsupported/ambiguous input never reaches a provider. */
sealed interface DeterministicDispatchResult {
  data object Unsupported : DeterministicDispatchResult
  data class Ambiguous(val operationIds: Set<String>) : DeterministicDispatchResult
  data class Executed(
    val request: OperationRequest,
    val execution: AgentToolExecution,
  ) : DeterministicDispatchResult
}
