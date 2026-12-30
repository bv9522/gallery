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
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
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
  /** Decoded bounds for image inputs; null for legacy/non-image test fixtures and other media. */
  val imageWidth: Int? = null,
  val imageHeight: Int? = null,
  /** Known source duration for audio clips; null when the URI/container cannot be inspected safely. */
  val durationMillis: Long? = null,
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
    require(durationMillis == null || attachmentModalityForMimeType(mimeType) == ModelModality.AUDIO) {
      "Duration metadata can only be supplied for audio attachments."
    }
    require(durationMillis == null || durationMillis > 0L) {
      "Known audio duration must be positive."
    }
    require((imageWidth == null) == (imageHeight == null)) {
      "Image width and height must be supplied together."
    }
    if (imageWidth != null && imageHeight != null) {
      require(attachmentModalityForMimeType(mimeType) == ModelModality.IMAGE) {
        "Image dimensions can only be supplied for image attachments."
      }
      require(imageWidth > 0 && imageHeight > 0) { "Image dimensions must be positive." }
      require(imageWidth.toLong() * imageHeight.toLong() <= MAX_CLOUD_IMAGE_PIXELS) {
        "Cloud image exceeds Gallery's 40-million-pixel limit."
      }
    }
  }
}

const val MAX_CLOUD_IMAGE_PIXELS = 40_000_000L

const val MAX_CLOUD_ATTACHMENT_BYTES = 12 * 1024 * 1024

const val MAX_CLOUD_GENERATED_IMAGE_BYTES = 20 * 1024 * 1024
const val MAX_CLOUD_GENERATED_IMAGE_TOTAL_BYTES = 24 * 1024 * 1024
const val MAX_CLOUD_GENERATED_IMAGE_COUNT = 10
const val MAX_CLOUD_GENERATED_IMAGE_TOTAL_PIXELS = 40_000_000L

/**
 * A bounded provider-produced image artifact. The constructor validates the MIME family and
 * encoded signature, and the byte payload is defensively copied. Pixel bounds are checked by the
 * Android image decoder before the artifact is admitted to a conversation.
 */
class CloudGeneratedImage private constructor(
  val mimeType: String,
  bytes: ByteArray,
) {
  private val payload = bytes.copyOf()
  val sizeBytes: Int get() = payload.size

  fun copyBytes(): ByteArray = payload.copyOf()

  /** Erases the owned payload after the runtime has decoded or rejected the result. */
  fun clear() {
    payload.fill(0)
  }

  override fun toString(): String = "CloudGeneratedImage(mimeType=$mimeType, sizeBytes=$sizeBytes)"

  companion object {
    fun create(bytes: ByteArray, mimeType: String): CloudGeneratedImage {
      val normalized = normalizedCloudMimeType(mimeType)
      require(normalized in setOf("image/jpeg", "image/png", "image/webp", "image/gif")) {
        "Unsupported generated image MIME type: $normalized"
      }
      require(bytes.isNotEmpty()) { "Generated image data must not be empty." }
      require(bytes.size <= MAX_CLOUD_GENERATED_IMAGE_BYTES) {
        "Generated image data exceeds Gallery's 20 MiB per-image limit."
      }
      require(hasCloudImageSignature(bytes, normalized)) {
        "Generated image bytes do not match MIME type $normalized."
      }
      return CloudGeneratedImage(normalized, bytes)
    }

    private fun hasCloudImageSignature(bytes: ByteArray, mimeType: String): Boolean =
      when (mimeType) {
        "image/jpeg" ->
          bytes.size >= 3 && bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        "image/png" ->
          bytes.size >= 8 &&
            bytes.take(8).map { it.toInt() and 0xFF } ==
              listOf(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        "image/webp" ->
          bytes.size >= 12 &&
            String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"
        "image/gif" ->
          bytes.size >= 6 &&
            (String(bytes, 0, 6, Charsets.US_ASCII) == "GIF87a" ||
              String(bytes, 0, 6, Charsets.US_ASCII) == "GIF89a")
        else -> false
      }
  }
}

/** Removes optional MIME parameters and canonicalizes the media type for provider serializers. */
internal fun normalizedCloudMimeType(mimeType: String): String =
  mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)

/** Maps only MIME families supported by Gallery's provider-native attachment serializers. */
internal fun attachmentModalityForMimeType(mimeType: String): ModelModality? {
  val normalized = normalizedCloudMimeType(mimeType)
  return when {
    normalized.startsWith("image/") -> ModelModality.IMAGE
    normalized.startsWith("audio/") -> ModelModality.AUDIO
    normalized.startsWith("video/") -> ModelModality.VIDEO
    normalized == "application/pdf" -> ModelModality.FILE
    else -> null
  }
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
  /** Provider-hosted file handles; these remain distinct from bounded inline byte attachments. */
  val remoteFileReferences: List<CloudRemoteFileReference> = emptyList(),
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
  /** Explicit user authorization to transmit this conversation and attachments to the provider. */
  val consentGranted: Boolean = false,
  /** Explicitly scoped user confirmation for this provider/model pair. */
  val paidOrUnknownAcknowledged: Boolean = false,
  /** Explicit normalized operation; attachment presence never silently changes the requested route. */
  val operation: CloudOperation = CloudOperation.TEXT_CONVERSATION,
)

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

data class CloudInferenceResult(
  val text: String,
  val toolCalls: List<CloudToolCall> = emptyList(),
  val usage: CloudTokenUsage = CloudTokenUsage(),
  val finishReason: CloudFinishReason = CloudFinishReason.UNKNOWN,
  val providerRequestId: String? = null,
  val retryCount: Int = 0,
  /** Client-observed duration for this provider request; never inferred from token counts. */
  val requestDurationMillis: Long? = null,
  /** Provider-reported capacity state; null means the provider did not report it. */
  val rateLimit: CloudRateLimitMetadata? = null,
  /** Validated image artifacts returned by image editing or generation operations. */
  val images: List<CloudGeneratedImage> = emptyList(),
) {
  init {
    require(images.size <= MAX_CLOUD_GENERATED_IMAGE_COUNT) {
      "Cloud responses support at most $MAX_CLOUD_GENERATED_IMAGE_COUNT generated images."
    }
    require(images.sumOf { it.sizeBytes.toLong() } <= MAX_CLOUD_GENERATED_IMAGE_TOTAL_BYTES) {
      "Generated image output exceeds Gallery's 24 MiB aggregate limit."
    }
  }
}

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

data class CloudRateLimitBucket(
  val limit: Long? = null,
  val remaining: Long? = null,
  /** Provider reset duration, in milliseconds; not an absolute timestamp. */
  val resetAfterMillis: Long? = null,
)

data class CloudRateLimitMetadata(
  val requests: CloudRateLimitBucket? = null,
  val tokens: CloudRateLimitBucket? = null,
  val retryAfterSeconds: Long? = null,
  val shouldRetry: Boolean? = null,
  /** Provider-defined source label only; never treated as a numeric remaining quota. */
  val limitSource: String? = null,
)

data class CloudProviderError(
  val provider: CloudProvider,
  val kind: CloudProviderErrorKind,
  val message: String,
  val httpStatus: Int? = null,
  val retryAfterSeconds: Long? = null,
  val providerRequestId: String? = null,
  val rateLimit: CloudRateLimitMetadata? = null,
  /** Client-observed time to receive and classify the failed provider response. */
  val requestDurationMillis: Long? = null,
)

/** Provider failure with a stable, provider-neutral error classification. */
class CloudProviderException(
  provider: CloudProvider,
  statusCode: Int?,
  message: String,
  retryAfterSeconds: Long? = null,
  providerRequestId: String? = null,
  errorKindOverride: CloudProviderErrorKind? = null,
  rateLimit: CloudRateLimitMetadata? = null,
  requestDurationMillis: Long? = null,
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
    rateLimit = rateLimit,
    requestDurationMillis = requestDurationMillis,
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

internal fun parseCloudRetryAfterSeconds(
  headerValue: String?,
  nowEpochMillis: Long = System.currentTimeMillis(),
): Long? {
  val value = headerValue?.trim()?.takeIf { it.isNotEmpty() } ?: return null
  value.toLongOrNull()?.let { return it.coerceAtLeast(0L) }
  val retryAt = runCatching {
    ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
  }.getOrNull() ?: return null
  return runCatching {
    Duration.between(Instant.ofEpochMilli(nowEpochMillis), retryAt).seconds.coerceAtLeast(0L)
  }.getOrNull()
}

private const val MAX_CLOUD_RETRY_AFTER_SECONDS = 60L
private const val DEFAULT_CLOUD_RETRY_DELAY_MILLIS = 1_000L

private fun Throwable.isSafeCloudInferenceRetry(): Boolean {
  if (this is CloudProviderException) {
    if (normalizedError.rateLimit?.shouldRetry == false ||
      (normalizedError.retryAfterSeconds ?: 0L) > MAX_CLOUD_RETRY_AFTER_SECONDS
    ) return false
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
