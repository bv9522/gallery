/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.data.cloud

/** Provider-neutral conversation role. Tool results are kept distinct from assistant prose. */
enum class CloudMessageRole {
  SYSTEM,
  USER,
  ASSISTANT,
  TOOL,
}

data class CloudToolDefinition(
  val name: String,
  val description: String,
  val jsonSchema: String,
)

data class CloudToolCall(
  val id: String,
  val name: String,
  val argumentsJson: String,
)

data class CloudChatMessage(
  val role: CloudMessageRole,
  val content: String,
  val toolCallId: String? = null,
  val toolName: String? = null,
  val toolCalls: List<CloudToolCall> = emptyList(),
)

data class CloudInferenceRequest(
  val model: CloudModel,
  val messages: List<CloudChatMessage>,
  val tools: List<CloudToolDefinition> = emptyList(),
  val temperature: Double? = null,
  val maxOutputTokens: Int? = null,
  val stream: Boolean = false,
  /** Explicitly scoped user confirmation for this provider/model pair. */
  val paidOrUnknownAcknowledged: Boolean = false,
)

data class CloudTokenUsage(
  val inputTokens: Long? = null,
  val outputTokens: Long? = null,
  val totalTokens: Long? = null,
)

enum class CloudFinishReason {
  STOP,
  LENGTH,
  TOOL_CALLS,
  CONTENT_FILTER,
  PROVIDER_ERROR,
  UNKNOWN,
}

data class CloudInferenceResult(
  val text: String,
  val toolCalls: List<CloudToolCall> = emptyList(),
  val usage: CloudTokenUsage = CloudTokenUsage(),
  val finishReason: CloudFinishReason = CloudFinishReason.UNKNOWN,
  val providerRequestId: String? = null,
)

sealed interface CloudStreamEvent {
  data class TextDelta(val text: String) : CloudStreamEvent
  data class ToolCallDelta(val call: CloudToolCall) : CloudStreamEvent
  data class Completed(val result: CloudInferenceResult) : CloudStreamEvent
}

enum class CloudProviderErrorKind {
  AUTHENTICATION,
  PERMISSION,
  RATE_LIMIT,
  QUOTA_EXHAUSTED,
  INVALID_REQUEST,
  MODEL_UNAVAILABLE,
  NETWORK,
  SERVER,
  CONTENT_POLICY,
  UNKNOWN,
}

data class CloudProviderError(
  val provider: CloudProvider,
  val kind: CloudProviderErrorKind,
  val message: String,
  val httpStatus: Int? = null,
  val retryAfterSeconds: Long? = null,
  val providerRequestId: String? = null,
)

/**
 * The adapter boundary deliberately exposes normalized contracts only. Android tools are not
 * executed by this interface; callers must route returned tool calls through the native registry.
 */
interface CloudInferenceSource {
  suspend fun generate(request: CloudInferenceRequest): CloudInferenceResult
}
