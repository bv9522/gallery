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

package com.google.ai.edge.gallery.data.audio

import com.google.ai.edge.gallery.data.cloud.ChatModelIdentity
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudOperation
import com.google.ai.edge.gallery.data.cloud.supportsGalleryOperation
import java.util.Locale

/** User-visible Audio Scribe operations. Provider routes and model IDs are deliberately not identifiers. */
enum class AudioScribeOperation(val cloudOperation: CloudOperation) {
  TRANSCRIPTION(CloudOperation.AUDIO_TRANSCRIPTION),
  EDITING(CloudOperation.AUDIO_EDITING),
  GENERATION(CloudOperation.AUDIO_GENERATION),
}

const val MAX_AUDIO_SCRIBE_CLIP_DURATION_MILLIS = 30_000L
const val MAX_AUDIO_SCRIBE_ATTACHMENTS_PER_TURN = 1

/**
 * Provider-neutral description of an attached clip. It deliberately owns neither encoded bytes nor
 * an Android Uri: Local may normalize to PCM/WAV while Cloud preserves provider-supported MIME.
 */
data class AudioScribeAttachmentDescriptor(
  val displayName: String,
  val mimeType: String,
  val encodedByteCount: Long,
  val durationMillis: Long? = null,
  val sampleRateHz: Int? = null,
  val channelCount: Int? = null,
) {
  init {
    require(displayName.isNotBlank()) { "Audio attachment display name must not be blank." }
    require(mimeType.substringBefore(';').trim().lowercase(Locale.ROOT).startsWith("audio/")) {
      "Audio Scribe attachments must use an audio MIME type."
    }
    require(encodedByteCount > 0L) { "Audio attachment must contain encoded bytes." }
    require(durationMillis == null || durationMillis > 0L) { "Known audio duration must be positive." }
    require(sampleRateHz == null || sampleRateHz > 0) { "Known sample rate must be positive." }
    require(channelCount == null || channelCount > 0) { "Known channel count must be positive." }
    require(durationMillis == null || durationMillis <= MAX_AUDIO_SCRIBE_CLIP_DURATION_MILLIS) {
      "Audio Scribe clips must not exceed 30 seconds."
    }
  }
}

/** Provider-neutral turn envelope; raw media bytes stay with the owning runtime. */
data class AudioScribeTurnRequest(
  val sessionId: String,
  val turnId: String,
  val modelIdentity: ChatModelIdentity,
  val prompt: String,
  val operation: AudioScribeOperation,
  val attachments: List<AudioScribeAttachmentDescriptor>,
  val mediaTransmissionConsentGranted: Boolean,
  val paidOrUnknownCostAcknowledged: Boolean,
) {
  init {
    require(sessionId.isNotBlank()) { "Audio Scribe session ID must not be blank." }
    require(turnId.isNotBlank()) { "Audio Scribe turn ID must not be blank." }
    require(attachments.size <= MAX_AUDIO_SCRIBE_ATTACHMENTS_PER_TURN) {
      "Audio Scribe accepts one audio clip per turn."
    }
    if (operation == AudioScribeOperation.TRANSCRIPTION) {
      require(attachments.size == 1) { "Audio transcription requires exactly one audio clip." }
      require(attachments.single().durationMillis != null) {
        "Audio clip duration could not be verified. Choose an audio file with readable duration metadata. No request was sent."
      }
    }
  }
}

/** Lists only operations that pass exact provider/model and complete Gallery adapter evidence gates. */
fun CloudModel.audioScribeOperations(): List<AudioScribeOperation> =
  AudioScribeOperation.entries.filter { supportsGalleryOperation(it.cloudOperation) }

/** Typed result boundary. Audio artifacts are reserved for a future complete generation path. */
sealed interface AudioScribeTurnResult {
  data class Transcript(val text: String) : AudioScribeTurnResult

  class AudioArtifact(mimeType: String, bytes: ByteArray) : AudioScribeTurnResult {
    val mimeType: String = mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
    private val payload: ByteArray = bytes.copyOf()
    val sizeBytes: Int get() = payload.size

    init {
      require(this.mimeType.startsWith("audio/")) { "Generated audio result must use an audio MIME type." }
      require(payload.isNotEmpty()) { "Generated audio result must not be empty." }
    }

    fun copyBytes(): ByteArray = payload.copyOf()
    fun clear() { payload.fill(0) }
    override fun toString(): String = "AudioArtifact(mimeType=$mimeType, sizeBytes=$sizeBytes)"
  }
}

enum class AudioScribeFailureKind {
  INVALID_INPUT, UNSUPPORTED_OPERATION, CONSENT_REQUIRED, COST_ACKNOWLEDGEMENT_REQUIRED,
  AUTHENTICATION, ACCOUNT_ACCESS, PROVIDER, CANCELLED, STORAGE, UNKNOWN,
}

data class AudioScribeFailure(
  val kind: AudioScribeFailureKind,
  val message: String,
  val retryable: Boolean = false,
) {
  init { require(message.isNotBlank()) { "Audio Scribe failure message must not be blank." } }
}
