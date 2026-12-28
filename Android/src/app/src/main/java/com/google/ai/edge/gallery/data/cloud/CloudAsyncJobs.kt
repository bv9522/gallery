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

package com.google.ai.edge.gallery.data.cloud

/**
 * Provider-neutral lifecycle for work that outlives the HTTP submission request.
 *
 * A handle is a durable locator, not permission to replay the original request. Persist it before
 * polling so a process restart can reconcile the existing provider job without duplicate billing.
 */
enum class CloudJobState {
  ACCEPTED,
  QUEUED,
  RUNNING,
  SUCCEEDED,
  FAILED,
  CANCEL_REQUESTED,
  CANCELLED,
  EXPIRED,
  UNKNOWN;

  val isTerminal: Boolean
    get() = this in setOf(SUCCEEDED, FAILED, CANCELLED, EXPIRED)
}

data class CloudJobHandle(
  val provider: CloudProvider,
  val operation: CloudOperation,
  val providerJobId: String,
  val modelId: String,
  val createdAtEpochMillis: Long,
  /** Provider-reported expiry; null means the provider did not establish one. */
  val expiresAtEpochMillis: Long? = null,
  /** Safe correlation ID only. Never store API keys, prompts, or media in a handle. */
  val providerRequestId: String? = null,
) {
  init {
    require(providerJobId.isNotBlank()) { "Provider job ID is required." }
    require(modelId.isNotBlank()) { "Exact model ID is required." }
    require(createdAtEpochMillis >= 0L) { "Job creation time cannot be negative." }
    require(expiresAtEpochMillis == null || expiresAtEpochMillis >= createdAtEpochMillis) {
      "Job expiry cannot precede job creation."
    }
  }
}

data class CloudJobFailure(
  val kind: CloudProviderErrorKind,
  val safeMessage: String,
  val providerCode: String? = null,
  val retryable: Boolean = false,
) {
  init {
    require(safeMessage.isNotBlank()) { "A safe job failure message is required." }
  }
}

data class CloudJobSnapshot(
  val handle: CloudJobHandle,
  val state: CloudJobState,
  val progressPercent: Int? = null,
  val safeStatusMessage: String? = null,
  val artifacts: List<CloudArtifactReference> = emptyList(),
  val failure: CloudJobFailure? = null,
  val updatedAtEpochMillis: Long,
) {
  init {
    require(progressPercent == null || progressPercent in 0..100) {
      "Job progress must be between 0 and 100."
    }
    require(updatedAtEpochMillis >= handle.createdAtEpochMillis) {
      "Job update time cannot precede creation."
    }
    require(state != CloudJobState.FAILED || failure != null) {
      "Failed jobs must carry a normalized failure."
    }
    require(state == CloudJobState.FAILED || state == CloudJobState.CANCELLED || failure == null) {
      "Only failed or cancelled jobs may carry failure metadata."
    }
    require(state == CloudJobState.SUCCEEDED || artifacts.isEmpty()) {
      "Artifacts cannot be exposed before the job succeeds."
    }
  }
}

/** Backoff is bounded and caller-driven; transports never spin or poll indefinitely. */
data class CloudJobPollPolicy(
  val initialDelayMillis: Long = 2_000L,
  val multiplier: Double = 1.6,
  val maxDelayMillis: Long = 15_000L,
  val maxPollAttempts: Int = 120,
) {
  init {
    require(initialDelayMillis in 250L..60_000L)
    require(multiplier in 1.0..3.0)
    require(maxDelayMillis in initialDelayMillis..120_000L)
    require(maxPollAttempts in 1..10_000)
  }

  fun delayAfter(attempt: Int): Long {
    require(attempt >= 0)
    var delay = initialDelayMillis.toDouble()
    repeat(attempt.coerceAtMost(64)) { delay = (delay * multiplier).coerceAtMost(maxDelayMillis.toDouble()) }
    return delay.toLong().coerceIn(initialDelayMillis, maxDelayMillis)
  }
}

/**
 * Submit exactly once, then reconcile by the returned handle. Implementations must not silently
 * resubmit after an ambiguous network failure because generation/processing may already be billed.
 */
interface CloudJobTransport {
  suspend fun submit(request: CloudJobSubmission): CloudJobSnapshot
  suspend fun get(handle: CloudJobHandle): CloudJobSnapshot
  suspend fun cancel(handle: CloudJobHandle): CloudJobSnapshot
  /** Deletes only a terminal server-stored job; this is not cancellation. */
  suspend fun delete(handle: CloudJobHandle)
}

data class CloudJobSubmission(
  val provider: CloudProvider,
  val operation: CloudOperation,
  val modelId: String,
  val requestJson: String,
  /** Explicit user consent and cost acknowledgement must be completed by the caller first. */
  val consentGranted: Boolean,
  val paidOrUnknownCostAcknowledged: Boolean,
  val costAcknowledgementRequired: Boolean = true,
) {
  init {
    require(modelId.isNotBlank())
    require(requestJson.isNotBlank())
    require(requestJson.toByteArray(Charsets.UTF_8).size <= MAX_CLOUD_JOB_REQUEST_BYTES) {
      "Cloud background-job request exceeds Gallery's 2 MiB serialized request limit."
    }
    require(consentGranted) { "Explicit user consent is required before job submission." }
    require(!costAcknowledgementRequired || paidOrUnknownCostAcknowledged) {
      "Cost acknowledgement is required before asynchronous job submission."
    }
  }
}

const val MAX_CLOUD_JOB_REQUEST_BYTES = 2 * 1024 * 1024

enum class CloudJobSubmissionIntentState { SUBMITTING, OUTCOME_UNKNOWN, ACCEPTED, NOT_DISPATCHED, REJECTED }

/** A definitive local preflight failure; the provider POST was never started. */
class CloudJobSubmissionNotDispatchedException(message: String, cause: Throwable? = null) :
  Exception(message, cause)

/** A definitive provider HTTP rejection after dispatch; the provider did not accept the job. */
class CloudJobSubmissionRejectedException(message: String, cause: Throwable) : Exception(message, cause)

/** Cancellation during preflight is still cancellation, but cannot have reached the provider POST. */
class CloudJobSubmissionCancelledBeforeDispatchException(cause: kotlinx.coroutines.CancellationException) :
  kotlinx.coroutines.CancellationException("Cloud job submission was cancelled before provider dispatch.") {
  init { initCause(cause) }
}

/** Durable marker written before provider submission; contains no prompt or request body. */
data class CloudJobSubmissionIntent(
  val id: String,
  val provider: CloudProvider,
  val operation: CloudOperation,
  val modelId: String,
  val createdAtEpochMillis: Long,
  val state: CloudJobSubmissionIntentState = CloudJobSubmissionIntentState.SUBMITTING,
  val providerJobId: String? = null,
) {
  init {
    require(id.isNotBlank() && modelId.isNotBlank())
    require(createdAtEpochMillis >= 0L)
    require((state == CloudJobSubmissionIntentState.ACCEPTED) == !providerJobId.isNullOrBlank())
  }
}

enum class CloudArtifactKind { IMAGE, AUDIO, VIDEO }

/** How the provider represents the bytes behind a typed artifact reference. */
enum class CloudArtifactDelivery { INLINE_BASE64, CLOUD_STORAGE_URI }

data class CloudArtifactReference(
  val provider: CloudProvider,
  val kind: CloudArtifactKind,
  /** Opaque provider-issued identity. Never accept an arbitrary caller-supplied URL here. */
  val providerArtifactId: String,
  val mimeType: String,
  val byteLength: Long? = null,
  val expiresAtEpochMillis: Long? = null,
  val suggestedFileName: String? = null,
  val providerRequestId: String? = null,
  val delivery: CloudArtifactDelivery = CloudArtifactDelivery.INLINE_BASE64,
  /** Only gs:// references are accepted; they are never fetched by the API-key transport. */
  val providerStorageUri: String? = null,
) {
  init {
    require(providerArtifactId.isNotBlank())
    require(mimeType.isNotBlank() && mimeType.contains('/'))
    require(mimeType.substringBefore('/').lowercase() == when (kind) {
      CloudArtifactKind.IMAGE -> "image"
      CloudArtifactKind.AUDIO -> "audio"
      CloudArtifactKind.VIDEO -> "video"
    }) { "Artifact kind and MIME type do not match." }
    require(byteLength == null || byteLength >= 0L)
    require(expiresAtEpochMillis == null || expiresAtEpochMillis >= 0L)
    require(suggestedFileName == null || suggestedFileName.none { it == '/' || it == '\\' })
    when (delivery) {
      CloudArtifactDelivery.INLINE_BASE64 -> require(providerStorageUri == null) {
        "Inline artifacts cannot also carry a provider storage URI."
      }
      CloudArtifactDelivery.CLOUD_STORAGE_URI -> require(
        providerStorageUri?.startsWith("gs://") == true &&
          providerStorageUri.none(Char::isWhitespace) &&
          !providerStorageUri.contains('?') &&
          !providerStorageUri.contains('#')
      ) { "Only an opaque Google Cloud Storage URI is accepted for URI-delivered artifacts." }
    }
  }
}

/** A bounded artifact payload ready for feature-owned safe storage and delivery. */
data class CloudArtifactContent(
  val reference: CloudArtifactReference,
  val bytes: ByteArray,
) {
  init {
    require(reference.delivery == CloudArtifactDelivery.INLINE_BASE64) {
      "Cloud Storage URI references must be resolved by a configured storage transport before content is created."
    }
    require(bytes.isNotEmpty()) { "Empty media artifacts are rejected." }
    require(reference.byteLength == null || reference.byteLength == bytes.size.toLong()) {
      "Downloaded artifact length does not match provider metadata."
    }
    require(reference.mimeType.substringBefore('/').lowercase() == when (reference.kind) {
      CloudArtifactKind.IMAGE -> "image"
      CloudArtifactKind.AUDIO -> "audio"
      CloudArtifactKind.VIDEO -> "video"
    }) { "Artifact kind and MIME type do not match." }
  }

  override fun equals(other: Any?): Boolean =
    other is CloudArtifactContent && reference == other.reference && bytes.contentEquals(other.bytes)

  override fun hashCode(): Int = 31 * reference.hashCode() + bytes.contentHashCode()
}

interface CloudArtifactTransport {
  /**
   * Implementations must enforce maxBytes while streaming, not after allocating an unbounded body.
   * Provider-specific URI resolution remains inside the transport.
   */
  suspend fun download(reference: CloudArtifactReference, maxBytes: Long): CloudArtifactContent
}
