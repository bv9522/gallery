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

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow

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
  /** Exact provider call ID; may be absent on providers that do not issue one. */
  val id: String,
  val name: String,
  val argumentsJson: String,
  /** Exact provider call ID, distinct from Gallery's internal duplicate-execution ID. */
  val providerToolCallId: String? = null,
  /** Exact provider-native call part, retained opaquely for faithful follow-up serialization. */
  val providerCallPartJson: String? = null,
)

/** Bounded attachment bytes for provider-native multimodal message serialization. */
data class CloudChatAttachment(
  val displayName: String,
  val mimeType: String,
  val bytes: ByteArray,
) {
  init {
    require(displayName.isNotBlank()) { "Attachment display name must not be blank." }
    require(attachmentModalityForMimeType(mimeType) != null) {
      "Cloud attachments are limited to image, audio, video, and PDF inputs."
    }
    require(bytes.isNotEmpty()) { "Attachment content must not be empty." }
    require(bytes.size <= MAX_CLOUD_ATTACHMENT_BYTES) {
      "Cloud attachments must not exceed 12 MiB each."
    }
  }
}

const val MAX_CLOUD_ATTACHMENT_BYTES = 12 * 1024 * 1024

/** Maps only MIME families supported by Gallery's provider-native attachment serializers. */
internal fun attachmentModalityForMimeType(mimeType: String): ModelModality? = when {
  mimeType.startsWith("image/", ignoreCase = true) -> ModelModality.IMAGE
  mimeType.startsWith("audio/", ignoreCase = true) -> ModelModality.AUDIO
  mimeType.startsWith("video/", ignoreCase = true) -> ModelModality.VIDEO
  mimeType.equals("application/pdf", ignoreCase = true) -> ModelModality.FILE
  else -> null
}

data class CloudChatMessage(
  val role: CloudMessageRole,
  val content: String,
  val toolCallId: String? = null,
  val toolName: String? = null,
  /** Provider correlation ID; intentionally separate from Gallery's execution ID. */
  val providerToolCallId: String? = null,
  /** Raw provider part retained on tool results for faithful restored correlation. */
  val providerCallPartJson: String? = null,
  val toolCalls: List<CloudToolCall> = emptyList(),
  val attachments: List<CloudChatAttachment> = emptyList(),
)

data class CloudInferenceRequest(
  val model: CloudModel,
  val messages: List<CloudChatMessage>,
  val tools: List<CloudToolDefinition> = emptyList(),
  val temperature: Double? = null,
  val maxOutputTokens: Int? = null,
  /** Only emitted for models with an explicit provider-documented supported level. */
  val thinkingLevel: CloudThinkingLevel? = null,
  val stream: Boolean = false,
  /** Explicit one-time cost acknowledgement; distinct from the persistent paid-usage setting. */
  val paidOrUnknownAcknowledged: Boolean = false,
  /** Current verified account/project evidence supplied by the shared model-selection flow. */
  val accountEntitlement: CloudAccountEntitlementSnapshot? = model.selectedAccountEntitlement,
  /** Explicit user-controlled paid-usage consent; defaults off and is never inferred from a key. */
  val paidUsageEnabled: Boolean = model.paidUsageEnabled,
  /** Compatibility facade for operations already represented by the legacy enum. */
  val operation: CloudOperation = CloudOperation.TEXT_CONVERSATION,
  /**
   * Stable catalogue identity used for capability resolution and provider route selection.
   * Defaults preserve legacy callers; granular operations should set this explicitly.
   */
  val semanticOperationId: String = operation.catalogueOperationId(),
  /** Optional exact route identity. Required when the semantic operation has multiple routes. */
  val routeId: String? = null,
) {
  init {
    require(semanticOperationId.isNotBlank()) { "Semantic operation ID must not be blank." }
    require(routeId == null || routeId.isNotBlank()) { "Route ID must not be blank when supplied." }
  }
}

data class CloudTokenUsage(
  val inputTokens: Long? = null,
  val outputTokens: Long? = null,
  val totalTokens: Long? = null,
  val cachedInputTokens: Long? = null,
  val thoughtTokens: Long? = null,
  val toolUsePromptTokens: Long? = null,
  val reasoningTokens: Long? = null,
)

/**
 * Provider-reported usage plus client-observed request timing for one cloud user turn.
 * Token values remain nullable when the provider omits them; elapsed time is measured locally.
 */
data class CloudInferenceMetrics(
  val requestCount: Int,
  val inputTokens: Long? = null,
  val outputTokens: Long? = null,
  val totalTokens: Long? = null,
  /** Provider-reported prompt tokens for the most recent request in this user turn. */
  val latestPromptTokens: Long? = null,
  val elapsedMillis: Long,
  /** Time to first visible text delta across this user turn, when text was emitted. */
  val timeToFirstTokenMillis: Long? = null,
  /** Provider-reported cached subset; not added to input or total. */
  val cachedInputTokens: Long? = null,
  /** Provider-reported thought/reasoning counts; not added to output or total. */
  val thoughtTokens: Long? = null,
  val reasoningTokens: Long? = null,
  /** Provider-reported tool-use prompt category, when supplied. */
  val toolUsePromptTokens: Long? = null,
  /** Retry attempts beyond the first, with no request contents or credentials. */
  val retryCount: Int = 0,
  /** Client-observed wall-clock time from the start of the user turn through this request. */
  val turnElapsedMillis: Long = 0,
  /** Time spent inside native tool execution between provider requests. */
  val toolExecutionMillis: Long = 0,
)

enum class CloudFinishReason {
  STOP,
  LENGTH,
  TOOL_CALLS,
  CONTENT_FILTER,
  PROVIDER_ERROR,
  UNKNOWN,
}

/**
 * Provider-neutral, typed output artifact. The URI is an opaque provider or Gallery reference;
 * adapters must not assume it is a durable public URL. Inline bytes are optional for large outputs.
 */
sealed interface CloudMediaArtifact {
  val mimeType: String
  val data: ByteArray?
  val uri: String?

  fun validateSource() {
    require(mimeType.isNotBlank()) { "Artifact MIME type must not be blank." }
    require(data != null || !uri.isNullOrBlank()) { "Artifact must contain inline bytes or a URI reference." }
  }
}

data class CloudImageArtifact(
  override val mimeType: String,
  override val data: ByteArray? = null,
  override val uri: String? = null,
  val width: Int? = null,
  val height: Int? = null,
) : CloudMediaArtifact {
  init {
    validateSource()
    require(width == null || width > 0)
    require(height == null || height > 0)
  }
}

data class CloudAudioArtifact(
  override val mimeType: String,
  override val data: ByteArray? = null,
  override val uri: String? = null,
  val durationMillis: Long? = null,
  val sampleRateHz: Int? = null,
  val channels: Int? = null,
) : CloudMediaArtifact {
  init {
    validateSource()
    require(durationMillis == null || durationMillis >= 0)
    require(sampleRateHz == null || sampleRateHz > 0)
    require(channels == null || channels > 0)
  }
}

data class CloudVideoArtifact(
  override val mimeType: String,
  override val data: ByteArray? = null,
  override val uri: String? = null,
  val durationMillis: Long? = null,
  val width: Int? = null,
  val height: Int? = null,
  val frameRate: Double? = null,
) : CloudMediaArtifact {
  init {
    validateSource()
    require(durationMillis == null || durationMillis >= 0)
    require(width == null || width > 0)
    require(height == null || height > 0)
    require(frameRate == null || frameRate > 0.0)
  }
}

data class CloudDocumentArtifact(
  override val mimeType: String,
  override val data: ByteArray? = null,
  override val uri: String? = null,
  val fileName: String? = null,
  val pageCount: Int? = null,
) : CloudMediaArtifact {
  init {
    validateSource()
    require(pageCount == null || pageCount > 0)
  }
}

data class CloudThreeDimensionalArtifact(
  override val mimeType: String,
  override val data: ByteArray? = null,
  override val uri: String? = null,
  val vertexCount: Long? = null,
  val faceCount: Long? = null,
) : CloudMediaArtifact {
  init {
    validateSource()
    require(vertexCount == null || vertexCount >= 0)
    require(faceCount == null || faceCount >= 0)
  }
}

/** Embeddings are numeric vectors, not opaque text or binary media artifacts. */
data class CloudEmbeddingArtifact(
  val values: List<Double>,
  val modelId: String,
  val dimensions: Int = values.size,
) {
  init {
    require(modelId.isNotBlank()) { "Embedding model ID must not be blank." }
    require(values.isNotEmpty()) { "Embedding vector must not be empty." }
    require(dimensions == values.size) { "Embedding dimension metadata must match vector size." }
    require(values.all { it.isFinite() }) { "Embedding values must be finite." }
  }
}

/** Structured non-binary outputs such as boxes, masks, keypoints, transcripts, and pose data. */
data class CloudStructuredArtifact(
  val dataKind: CloudOperationDataKind,
  val json: String,
  val mimeType: String = "application/json",
) {
  init {
    require(json.isNotBlank()) { "Structured artifact payload must not be blank." }
    require(mimeType.isNotBlank()) { "Structured artifact MIME type must not be blank." }
  }
}

data class CloudInferenceResult(
  val text: String,
  val toolCalls: List<CloudToolCall> = emptyList(),
  val usage: CloudTokenUsage = CloudTokenUsage(),
  val finishReason: CloudFinishReason = CloudFinishReason.UNKNOWN,
  val providerRequestId: String? = null,
  val retryCount: Int = 0,
  /** Typed media and vector outputs; empty for existing text-only adapters. */
  val artifacts: List<CloudMediaArtifact> = emptyList(),
  /** Typed semantic outputs such as embeddings and structured detection/segmentation data. */
  val embeddingArtifacts: List<CloudEmbeddingArtifact> = emptyList(),
  val structuredArtifacts: List<CloudStructuredArtifact> = emptyList(),
)

sealed interface CloudStreamEvent {
  data class TextDelta(val text: String) : CloudStreamEvent
  data class ToolCallDelta(val call: CloudToolCall) : CloudStreamEvent
  data class Retried(val retryCount: Int) : CloudStreamEvent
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

/** Provider failure with a stable, provider-neutral error classification. */
class CloudProviderException(
  provider: CloudProvider,
  statusCode: Int?,
  message: String,
  retryAfterSeconds: Long? = null,
  providerRequestId: String? = null,
  errorKindOverride: CloudProviderErrorKind? = null,
) : Exception(message) {
  val normalizedError = CloudProviderError(
    provider = provider,
    kind = errorKindOverride ?: when (statusCode) {
      401 -> CloudProviderErrorKind.AUTHENTICATION
      403 -> CloudProviderErrorKind.PERMISSION
      404 -> CloudProviderErrorKind.MODEL_UNAVAILABLE
      408 -> CloudProviderErrorKind.NETWORK
      402 -> CloudProviderErrorKind.QUOTA_EXHAUSTED
      429 -> CloudProviderErrorKind.RATE_LIMIT
      400, 413, 422 -> CloudProviderErrorKind.INVALID_REQUEST
      in 500..599 -> CloudProviderErrorKind.SERVER
      else -> CloudProviderErrorKind.UNKNOWN
    },
    message = message,
    httpStatus = statusCode,
    retryAfterSeconds = retryAfterSeconds,
    providerRequestId = providerRequestId,
  )
}

/**
 * The adapter boundary deliberately exposes normalized contracts only. Android tools are not
 * executed by this interface; callers must route returned tool calls through the native registry.
 */
interface CloudInferenceSource {
  suspend fun generate(request: CloudInferenceRequest): CloudInferenceResult

  /** Emits provider text deltas, complete structured tool calls, and exactly one terminal result. */
  fun stream(request: CloudInferenceRequest): Flow<CloudStreamEvent> = flow {
    // Compatibility fallback for deterministic test doubles and future non-streaming sources.
    // Production Gemini/OpenRouter adapters override this with their native provider transports.
    val result = generate(request.copy(stream = false))
    if (result.text.isNotEmpty()) emit(CloudStreamEvent.TextDelta(result.text))
    result.toolCalls.forEach { emit(CloudStreamEvent.ToolCallDelta(it)) }
    emit(CloudStreamEvent.Completed(result))
  }

  /**
   * Retries a stream only while no event has escaped to the caller. Once text or a structured
   * call delta is emitted, the request is committed to the visible conversation and cannot replay.
   */
  fun streamWithBoundedRetry(
    request: CloudInferenceRequest,
    maxAttempts: Int = 2,
  ): Flow<CloudStreamEvent> = flow {
    require(maxAttempts in 1..3) { "Cloud streaming retry attempts must be between 1 and 3." }
    var attempt = 0
    while (true) {
      attempt++
      var emittedAnyEvent = false
      try {
        stream(request).collect { event ->
          emittedAnyEvent = true
          emit(
            if (event is CloudStreamEvent.Completed) {
              CloudStreamEvent.Completed(
                event.result.copy(retryCount = maxOf(event.result.retryCount, attempt - 1)),
              )
            } else {
              event
            },
          )
        }
        return@flow
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        if (emittedAnyEvent || attempt >= maxAttempts || !failure.isSafeCloudInferenceRetry()) {
          throw failure
        }
        emit(CloudStreamEvent.Retried(attempt))
        val retryAfterSeconds =
          (failure as? CloudProviderException)?.normalizedError?.retryAfterSeconds
        val waitMillis = retryAfterSeconds
          ?.coerceIn(0L, MAX_CLOUD_RETRY_AFTER_SECONDS)
          ?.times(1_000L)
          ?: DEFAULT_CLOUD_RETRY_DELAY_MILLIS
        delay(waitMillis)
      }
    }
  }

  /**
   * Retries only failures that are safe to retry before a provider response is committed.
   *
   * Tool calls are merely returned by inference and are not executed here. Once generate returns,
   * the coordinator owns the next step and this helper is no longer involved. Cancellation is
   * always propagated and is never retried.
   */
  suspend fun generateWithBoundedRetry(
    request: CloudInferenceRequest,
    maxAttempts: Int = 2,
  ): CloudInferenceResult {
    require(maxAttempts in 1..3) { "Cloud inference retry attempts must be between 1 and 3." }
    var attempt = 0
    while (true) {
      attempt++
      try {
        return generate(request).copy(retryCount = attempt - 1)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        if (attempt >= maxAttempts || !failure.isSafeCloudInferenceRetry()) throw failure
        val retryAfterSeconds =
          (failure as? CloudProviderException)?.normalizedError?.retryAfterSeconds
        val waitMillis = retryAfterSeconds
          ?.coerceIn(0L, MAX_CLOUD_RETRY_AFTER_SECONDS)
          ?.times(1_000L)
          ?: DEFAULT_CLOUD_RETRY_DELAY_MILLIS
        delay(waitMillis)
      }
    }
  }
}

private const val MAX_CLOUD_RETRY_AFTER_SECONDS = 60L
private const val DEFAULT_CLOUD_RETRY_DELAY_MILLIS = 1_000L

private fun Throwable.isSafeCloudInferenceRetry(): Boolean {
  if (this is CloudProviderException) {
    return when (normalizedError.kind) {
      CloudProviderErrorKind.NETWORK,
      CloudProviderErrorKind.RATE_LIMIT,
      CloudProviderErrorKind.SERVER -> true
      else -> false
    }
  }
  var current: Throwable? = this
  while (current != null) {
    if (current is IOException) return true
    val typeName = current.javaClass.simpleName
    if (typeName == "ConnectTimeoutException" ||
      typeName == "HttpRequestTimeoutException" ||
      typeName == "SocketTimeoutException"
    ) return true
    current = current.cause
  }
  return false
}
