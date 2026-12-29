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

package com.google.ai.edge.gallery.ui.llmchat.askimage

import android.graphics.Bitmap

private const val DEFAULT_MAX_IMAGE_BYTES = 20 * 1024 * 1024
private const val MAX_IMAGE_PIXELS = 40_000_000L
private const val MAX_IMAGE_COUNT = 10
private val SUPPORTED_ENCODED_IMAGE_MIME_TYPES =
  setOf("image/jpeg", "image/png", "image/webp", "image/gif")

private fun hasMatchingSignature(bytes: ByteArray, mimeType: String): Boolean =
  when (mimeType) {
    "image/jpeg" ->
      bytes.size >= 3 &&
        bytes[0] == 0xFF.toByte() &&
        bytes[1] == 0xD8.toByte() &&
        bytes[2] == 0xFF.toByte()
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

/** Execution backends are deliberately explicit so Local and Cloud histories cannot collide. */
enum class AskImageBackend {
  LOCAL,
  CLOUD,
}

/**
 * Stable identity for one Ask Image session.
 *
 * [providerId] is null for Local and required for Cloud. [modelId] must be the canonical model
 * identity rather than a display name. A new [sessionId] is required for every new conversation.
 */
data class AskImageSessionIdentity(
  val backend: AskImageBackend,
  val providerId: String?,
  val modelId: String,
  val sessionId: String,
) {
  init {
    require(modelId.isNotBlank()) { "Ask Image model identity must not be blank." }
    require(sessionId.isNotBlank()) { "Ask Image session identity must not be blank." }
    when (backend) {
      AskImageBackend.LOCAL ->
        require(providerId == null) { "Local Ask Image sessions must not have a Cloud provider." }
      AskImageBackend.CLOUD ->
        require(!providerId.isNullOrBlank()) { "Cloud Ask Image sessions require a provider." }
    }
  }
}

/** The operation is explicit; image understanding never implies editing or generation. */
enum class AskImageOperation {
  UNDERSTANDING,
  EDITING,
  GENERATION,
}

enum class AskImageMessageRole {
  USER,
  ASSISTANT,
}

/** Provider-neutral conversation history entry. System instructions are stored separately. */
data class AskImageMessage(
  val role: AskImageMessageRole,
  val text: String = "",
  val images: List<AskImageImageInput> = emptyList(),
) {
  init {
    require(text.isNotBlank() || images.isNotEmpty()) {
      "Ask Image history messages must contain text or an image."
    }
    require(images.size <= MAX_IMAGE_COUNT) {
      "Ask Image history messages support at most $MAX_IMAGE_COUNT images."
    }
  }
}

/**
 * Normalized image input while preserving the existing Local Bitmap path.
 *
 * Cloud adapters should use [EncodedBytes] after explicit user consent. Local Gemma can continue
 * consuming [LocalBitmap] without a lossy encode/decode round trip.
 */
sealed interface AskImageImageInput {
  val mimeType: String
  val width: Int
  val height: Int

  class LocalBitmap private constructor(
    val bitmap: Bitmap,
  ) : AskImageImageInput {
    override val mimeType: String = "image/bitmap"
    override val width: Int get() = bitmap.width
    override val height: Int get() = bitmap.height

    companion object {
      fun create(bitmap: Bitmap): LocalBitmap {
        require(!bitmap.isRecycled) { "Ask Image bitmap has already been recycled." }
        require(bitmap.width > 0 && bitmap.height > 0) { "Ask Image bitmap dimensions are invalid." }
        require(bitmap.width.toLong() * bitmap.height.toLong() <= MAX_IMAGE_PIXELS) {
          "Ask Image bitmap exceeds the maximum pixel count."
        }
        return LocalBitmap(bitmap)
      }
    }
  }

  class EncodedBytes private constructor(
    bytes: ByteArray,
    override val mimeType: String,
    override val width: Int,
    override val height: Int,
  ) : AskImageImageInput {
    private val content = bytes.copyOf()

    /** Returns a defensive copy so callers cannot mutate a validated attachment. */
    fun copyBytes(): ByteArray = content.copyOf()

    /** Erases the owned encoded payload after a response has been validated and rendered. */
    internal fun clear() {
      content.fill(0)
    }

    companion object {
      fun create(
        bytes: ByteArray,
        mimeType: String,
        width: Int,
        height: Int,
        maxBytes: Int = DEFAULT_MAX_IMAGE_BYTES,
      ): EncodedBytes {
        val normalizedMimeType = mimeType.substringBefore(';').trim().lowercase()
        require(normalizedMimeType in SUPPORTED_ENCODED_IMAGE_MIME_TYPES) {
          "Unsupported Ask Image MIME type: $normalizedMimeType"
        }
        require(bytes.isNotEmpty()) { "Ask Image image data must not be empty." }
        require(maxBytes > 0 && bytes.size <= maxBytes) {
          "Ask Image image data exceeds the configured byte limit."
        }
        require(width > 0 && height > 0) { "Ask Image image dimensions are invalid." }
        require(width.toLong() * height.toLong() <= MAX_IMAGE_PIXELS) {
          "Ask Image image exceeds the maximum pixel count."
        }
        require(hasMatchingSignature(bytes, normalizedMimeType)) {
          "Ask Image image bytes do not match MIME type $normalizedMimeType."
        }
        return EncodedBytes(bytes, normalizedMimeType, width, height)
      }
    }
  }
}

/**
 * Validates Local image attachments without encoding or replacing the original Bitmaps.
 *
 * The returned wrappers are the normalized contract representation; callers may pass their
 * original [Bitmap] instances to the existing Gemma runtime.
 */
fun normalizeLocalAskImageBitmaps(bitmaps: List<Bitmap>): List<AskImageImageInput.LocalBitmap> {
  require(bitmaps.size <= MAX_IMAGE_COUNT) {
    "Ask Image requests support at most $MAX_IMAGE_COUNT images."
  }
  return bitmaps.map(AskImageImageInput.LocalBitmap::create)
}

/** Stable, provider-neutral failures so Local and Cloud surfaces can present errors consistently. */
sealed interface AskImageFailure {
  data class InvalidRequest(val reason: String) : AskImageFailure
  data class InvalidAttachment(val reason: String) : AskImageFailure
  data class UnsupportedOperation(
    val operation: AskImageOperation,
    val reason: String,
  ) : AskImageFailure
  data class BackendUnavailable(
    val backend: AskImageBackend,
    val reason: String,
  ) : AskImageFailure
  data object Cancelled : AskImageFailure
  data class ExecutionFailed(
    val message: String,
    val retryable: Boolean,
  ) : AskImageFailure
}

/**
 * Converts normalized failures to concise UI text while preserving contextual cancellation detail.
 */
fun AskImageFailure.toUserMessage(
  cancellationMessage: String = "The request was cancelled.",
): String =
  when (this) {
    is AskImageFailure.InvalidRequest -> reason
    is AskImageFailure.InvalidAttachment -> reason
    is AskImageFailure.UnsupportedOperation -> reason
    is AskImageFailure.BackendUnavailable -> reason
    AskImageFailure.Cancelled -> cancellationMessage
    is AskImageFailure.ExecutionFailed -> message
  }

/** A normalized result; editing/generation may return image payloads as well as text. */
data class AskImageConversationResponse(
  val text: String = "",
  val images: List<AskImageImageInput> = emptyList(),
) {
  companion object {
    /** Normalizes a text-only runtime terminal result without inventing an empty response. */
    fun fromText(text: String): AskImageConversationResponse? =
      text.takeIf { it.isNotBlank() }
        ?.let { AskImageConversationResponse(text = it) }
  }

  init {
    require(text.isNotBlank() || images.isNotEmpty()) {
      "Ask Image responses must contain text or at least one image."
    }
    require(images.size <= MAX_IMAGE_COUNT) {
      "Ask Image responses support at most $MAX_IMAGE_COUNT images."
    }
  }
}

/** A complete, backend-neutral Ask Image turn. */
data class AskImageConversationRequest(
  val identity: AskImageSessionIdentity,
  val operation: AskImageOperation,
  val systemInstruction: String?,
  val history: List<AskImageMessage>,
  val prompt: String,
  val images: List<AskImageImageInput>,
  /** Count of validated image attachments retained by an existing consent-aware transport. */
  val externalImageAttachmentCount: Int = 0,
) {
  init {
    require(externalImageAttachmentCount in 0..MAX_IMAGE_COUNT) {
      "Ask Image requests support at most $MAX_IMAGE_COUNT external image attachments."
    }
    require(prompt.isNotBlank() || images.isNotEmpty() || externalImageAttachmentCount > 0) {
      "Ask Image requests require a prompt or at least one image."
    }
    require(images.size + externalImageAttachmentCount <= MAX_IMAGE_COUNT) {
      "Ask Image requests support at most $MAX_IMAGE_COUNT images across all transports."
    }
  }
}

/**
 * Tracks one Ask Image request from local preparation through its terminal result.
 *
 * Submission is a one-way boundary: cancellation or stream loss after submission is UNCERTAIN,
 * never an invitation for Gallery to replay the image payload automatically.
 */
class AskImageTurnLifecycle {
  enum class Phase {
    PREPARING,
    SUBMITTED,
    COMPLETED,
    FAILED,
    CANCELLED,
    UNCERTAIN,
  }

  @Volatile private var phase = Phase.PREPARING

  @Synchronized
  fun snapshot(): Phase = phase

  @Synchronized
  fun markSubmitted(): Boolean {
    if (phase != Phase.PREPARING) return false
    phase = Phase.SUBMITTED
    return true
  }

  @Synchronized
  fun complete(): Boolean {
    if (phase != Phase.PREPARING && phase != Phase.SUBMITTED) return false
    phase = Phase.COMPLETED
    return true
  }

  /** A terminal response arrived but did not satisfy the Ask Image response contract. */
  @Synchronized
  fun rejectResponse(): Boolean {
    if (phase != Phase.PREPARING && phase != Phase.SUBMITTED) return false
    phase = Phase.FAILED
    return true
  }

  /** The runtime explicitly reports that dispatch may have occurred without confirmation. */
  @Synchronized
  fun markUncertain(): Boolean {
    if (phase != Phase.PREPARING && phase != Phase.SUBMITTED) return false
    phase = Phase.UNCERTAIN
    return true
  }

  @Synchronized
  fun fail(): Boolean {
    if (phase != Phase.PREPARING && phase != Phase.SUBMITTED) return false
    phase = if (phase == Phase.SUBMITTED) Phase.UNCERTAIN else Phase.FAILED
    return true
  }

  @Synchronized
  fun cancel(): Boolean {
    if (phase != Phase.PREPARING && phase != Phase.SUBMITTED) return false
    phase = if (phase == Phase.SUBMITTED) Phase.UNCERTAIN else Phase.CANCELLED
    return true
  }

  @Synchronized
  fun isTerminal(): Boolean =
    phase == Phase.COMPLETED ||
      phase == Phase.FAILED ||
      phase == Phase.CANCELLED ||
      phase == Phase.UNCERTAIN
}

/**
 * Synchronous lifecycle guard shared by Local and Cloud session owners.
 *
 * A different backend/provider/model/session cannot start until the previous identity has
 * completed cancellation/cleanup. This class does not perform cancellation itself; its owner must
 * call [requestCancellation], finish runtime cleanup, then call [completeCancellation].
 */
class AskImageSessionLifecycle {
  enum class Phase {
    IDLE,
    ACTIVE,
    CANCELLING,
    CLOSED,
  }

  data class Snapshot(
    val phase: Phase,
    val identity: AskImageSessionIdentity?,
  )

  private var phase = Phase.IDLE
  private var identity: AskImageSessionIdentity? = null

  @Synchronized
  fun snapshot(): Snapshot = Snapshot(phase, identity)

  @Synchronized
  fun start(nextIdentity: AskImageSessionIdentity) {
    check(phase == Phase.IDLE) {
      "Ask Image session must be idle before starting another backend/model/session."
    }
    identity = nextIdentity
    phase = Phase.ACTIVE
  }

  @Synchronized
  fun requestCancellation(expectedIdentity: AskImageSessionIdentity): Boolean {
    if (phase != Phase.ACTIVE || identity != expectedIdentity) return false
    phase = Phase.CANCELLING
    return true
  }

  @Synchronized
  fun completeCancellation(expectedIdentity: AskImageSessionIdentity): Boolean {
    if (phase != Phase.CANCELLING || identity != expectedIdentity) return false
    identity = null
    phase = Phase.IDLE
    return true
  }

  @Synchronized
  fun finish(expectedIdentity: AskImageSessionIdentity): Boolean {
    if (phase != Phase.ACTIVE || identity != expectedIdentity) return false
    identity = null
    phase = Phase.IDLE
    return true
  }

  @Synchronized
  fun close() {
    check(phase == Phase.IDLE) { "Ask Image session must finish cleanup before closing." }
    phase = Phase.CLOSED
  }
}
