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

import java.io.InputStream
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Provider-owned file retention is not interchangeable with Gallery's local source lifetime. */
enum class CloudFileRetentionPolicy {
  /** Provider reports an expiry time; callers must not assume a fixed lifetime. */
  PROVIDER_EXPIRING,
  /** Provider retains the object until Gallery explicitly deletes it or the workspace is removed. */
  PERSISTENT_UNTIL_DELETED,
}

/** Provider-side processing state; UNKNOWN is never treated as ready for inference. */
enum class CloudRemoteFileState {
  PROCESSING,
  ACTIVE,
  FAILED,
  UNKNOWN,
}

/** Only files uploaded by Gallery may be automatically deleted by feature cleanup. */
enum class CloudRemoteFileOwnership {
  GALLERY_MANAGED,
  EXTERNAL,
}

data class CloudFileTransferCapabilities(
  val resumableUpload: Boolean,
  val remoteMetadata: Boolean,
  val remoteDeletion: Boolean,
  /** True only when the returned handle can be placed directly in a model inference request. */
  val directModelInputReference: Boolean,
  /** True when the provider documents a separate hosted-container file attachment path. */
  val hostedContainerReference: Boolean,
  val retentionPolicy: CloudFileRetentionPolicy,
)

/**
 * Provider constraints are explicit and separate from model capability evidence.
 * MIME prefixes are used only where the provider documents a family rather than a closed list.
 */
data class CloudFileProviderConstraints(
  val maxFileBytes: Long,
  val acceptedMimeTypes: Set<String>,
  val acceptedMimePrefixes: Set<String> = emptySet(),
  val capabilities: CloudFileTransferCapabilities,
) {
  init {
    require(maxFileBytes > 0L) { "Provider file-size limit must be positive." }
  }

  fun acceptsMimeType(mimeType: String): Boolean {
    val normalized = normalizedCloudMimeType(mimeType)
    return normalized in acceptedMimeTypes ||
      acceptedMimePrefixes.any { prefix -> normalized.startsWith(prefix) }
  }

  fun validate(source: CloudFileUploadSource) {
    require(source.sizeBytes in 1L..maxFileBytes) {
      "File size must be between 1 byte and $maxFileBytes bytes for this provider."
    }
    require(acceptsMimeType(source.mimeType)) {
      "The provider Files API does not accept MIME type ${normalizedCloudMimeType(source.mimeType)}."
    }
  }
}

/**
 * Re-openable local source for bounded streaming. The adapter must not read the whole source into
 * memory; openStream is called for each attempt and must return a fresh stream at byte zero.
 */
class CloudFileUploadSource(
  val displayName: String,
  val mimeType: String,
  val sizeBytes: Long,
  val openStream: () -> InputStream,
) {
  init {
    require(displayName.isNotBlank()) { "File display name must not be blank." }
    require(sizeBytes > 0L) { "File content must not be empty." }
    require(mimeType.isNotBlank()) { "File MIME type must not be blank." }
  }
}

/** Progress is byte-based; percentage is intentionally not rounded into a false completion. */
data class CloudFileTransferProgress(
  val bytesTransferred: Long,
  val totalBytes: Long,
) {
  init {
    require(totalBytes > 0L) { "Total file size must be positive." }
    require(bytesTransferred in 0L..totalBytes) { "Transferred bytes are outside the file bounds." }
  }

  val fraction: Float
    get() = bytesTransferred.toFloat() / totalBytes.toFloat()
}

/** Normalized provider file handle; provider IDs and URIs are opaque and must not be logged. */
data class CloudRemoteFileReference(
  val provider: CloudProvider,
  val id: String,
  val uri: String? = null,
  val displayName: String,
  val mimeType: String,
  val sizeBytes: Long,
  val state: CloudRemoteFileState,
  val createdAtEpochMillis: Long? = null,
  val expiresAtEpochMillis: Long? = null,
  val ownership: CloudRemoteFileOwnership = CloudRemoteFileOwnership.EXTERNAL,
) {
  init {
    require(id.isNotBlank()) { "Remote file ID must not be blank." }
    require(sizeBytes > 0L) { "Remote file size must be positive." }
  }

  /** A processing or unknown file cannot be used by any provider file operation yet. */
  val readyForProviderUse: Boolean
    get() = state == CloudRemoteFileState.ACTIVE
}


enum class CloudFileUploadProtocol {
  RESUMABLE_CHUNKS,
  SINGLE_REQUEST_MULTIPART,
}

/** Explicit file-route metadata, separate from model inference operation routes. */
data class CloudFileTransportRoute(
  val provider: CloudProvider,
  val uploadEndpoint: String,
  val metadataEndpoint: String,
  val deleteEndpoint: String,
  val uploadMethod: String,
  val metadataMethod: String,
  val deleteMethod: String,
  val uploadProtocol: CloudFileUploadProtocol,
  val authenticationHeader: String,
) {
  init {
    require(uploadEndpoint.startsWith("https://"))
    require(metadataEndpoint.startsWith("https://"))
    require(deleteEndpoint.startsWith("https://"))
    require(uploadMethod == "POST")
    require(metadataMethod == "GET")
    require(deleteMethod == "DELETE")
    require(authenticationHeader.isNotBlank())
  }
}

/**
 * Provider-neutral file lifecycle. Implementations own provider-specific upload framing,
 * authentication, retry/resume rules, metadata parsing, and deletion semantics.
 */
interface CloudFileTransport {
  val provider: CloudProvider
  val constraints: CloudFileProviderConstraints
  val route: CloudFileTransportRoute

  suspend fun upload(
    source: CloudFileUploadSource,
    onProgress: (CloudFileTransferProgress) -> Unit = {},
  ): CloudRemoteFileReference

  suspend fun retrieve(fileId: String): CloudRemoteFileReference

  /** Deletes only a Gallery-managed remote file; externally supplied IDs are never deleted. */
  suspend fun delete(file: CloudRemoteFileReference)
}

/**
 * Scope an upload to one operation. The provider object is deleted on success, failure, or
 * cancellation. A cleanup failure is propagated after success and suppressed onto the original
 * operation failure otherwise.
 */
suspend fun <T> CloudFileTransport.withTemporaryUpload(
  source: CloudFileUploadSource,
  onProgress: (CloudFileTransferProgress) -> Unit = {},
  block: suspend (CloudRemoteFileReference) -> T,
): T {
  val file = upload(source, onProgress)
  var operationFailure: Throwable? = null
  try {
    return block(file)
  } catch (failure: Throwable) {
    operationFailure = failure
    throw failure
  } finally {
    if (file.ownership == CloudRemoteFileOwnership.GALLERY_MANAGED) {
      try {
        withContext(NonCancellable) { delete(file) }
      } catch (cleanupFailure: Throwable) {
        if (operationFailure != null) {
          operationFailure.addSuppressed(cleanupFailure)
        } else {
          throw cleanupFailure
        }
      }
    }
  }
}

/** Gemini Files API constraints and lifecycle, documented independently of inline request limits. */
internal val GEMINI_FILE_CONSTRAINTS = CloudFileProviderConstraints(
  maxFileBytes = 2L * 1024L * 1024L * 1024L,
  acceptedMimeTypes = setOf("application/pdf"),
  acceptedMimePrefixes = setOf("image/", "audio/", "video/"),
  capabilities = CloudFileTransferCapabilities(
    resumableUpload = true,
    remoteMetadata = true,
    remoteDeletion = true,
    directModelInputReference = true,
    hostedContainerReference = false,
    retentionPolicy = CloudFileRetentionPolicy.PROVIDER_EXPIRING,
  ),
)

/** OpenRouter Files API constraints; notably no MOV/WebM and no resumable upload protocol. */
internal val OPENROUTER_FILE_CONSTRAINTS = CloudFileProviderConstraints(
  maxFileBytes = 100L * 1024L * 1024L,
  acceptedMimeTypes = setOf(
    "application/pdf",
    "image/png", "image/jpeg", "image/gif", "image/webp",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "audio/mpeg", "audio/wav", "audio/flac", "audio/ogg",
    "video/mp4",
    "text/plain", "text/markdown", "text/csv", "application/json",
    "application/x-ndjson",
  ),
  capabilities = CloudFileTransferCapabilities(
    resumableUpload = false,
    remoteMetadata = true,
    remoteDeletion = true,
    directModelInputReference = false,
    hostedContainerReference = true,
    retentionPolicy = CloudFileRetentionPolicy.PERSISTENT_UNTIL_DELETED,
  ),
)

/** Injectable lookup for provider-specific file transports; duplicate providers fail closed. */
class CloudFileTransportRegistry(transports: Collection<CloudFileTransport>) {
  private val byProvider = transports.associateBy { it.provider }.also { indexed ->
    require(indexed.size == transports.size) { "Cloud file transport registry contains duplicate providers." }
    transports.forEach { transport ->
      require(transport.route.provider == transport.provider) {
        "Cloud file route provider does not match its transport."
      }
      val expectedProtocol = if (transport.constraints.capabilities.resumableUpload) {
        CloudFileUploadProtocol.RESUMABLE_CHUNKS
      } else {
        CloudFileUploadProtocol.SINGLE_REQUEST_MULTIPART
      }
      require(transport.route.uploadProtocol == expectedProtocol) {
        "Cloud file upload protocol does not match the transport's declared capabilities."
      }
    }
  }

  fun transport(provider: CloudProvider): CloudFileTransport? = byProvider[provider]

  fun all(): List<CloudFileTransport> = byProvider.values.toList()
}
