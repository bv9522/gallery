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

import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.Headers
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gemini Files API transport. Upload chunks are bounded to 4 MiB; the complete source is never
 * buffered. The resumable upload URL is treated as a short-lived bearer capability and is kept
 * only in this call's local state.
 */
@Singleton
class GeminiCloudFileTransport @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) : CloudFileTransport {
  override val provider: CloudProvider = CloudProvider.GEMINI_DEVELOPER
  override val constraints: CloudFileProviderConstraints = GEMINI_FILE_CONSTRAINTS
  override val route = CloudFileTransportRoute(
    provider = provider,
    uploadEndpoint = UPLOAD_ENDPOINT,
    metadataEndpoint = FILES_ENDPOINT,
    deleteEndpoint = FILES_ENDPOINT,
    uploadMethod = "POST",
    metadataMethod = "GET",
    deleteMethod = "DELETE",
    uploadProtocol = CloudFileUploadProtocol.RESUMABLE_CHUNKS,
    authenticationHeader = GEMINI_API_KEY_HEADER,
  )

  override suspend fun upload(
    source: CloudFileUploadSource,
    onProgress: (CloudFileTransferProgress) -> Unit,
  ): CloudRemoteFileReference {
    constraints.validate(source)
    val apiKey = credentials.getApiKey(provider)?.takeIf(String::isNotBlank)
      ?: throw CloudProviderException(
        provider, 401, "Configure a Gemini API key before uploading a cloud file.",
        errorKindOverride = CloudProviderErrorKind.AUTHENTICATION,
      )
    val uploadUrl = startUpload(source, apiKey)
    var offset = 0L
    var finalized: JsonObject? = null
    var recoveries = 0
    while (finalized == null) {
      try {
        finalized = uploadFromOffset(uploadUrl, source, offset, onProgress)
      } catch (cancelled: CancellationException) {
        withContext(NonCancellable) { runCatching { cleanupUploadSession(uploadUrl) } }
        throw cancelled
      } catch (failure: Exception) {
        if (!failure.isResumableGeminiUploadFailure() || recoveries >= MAX_UPLOAD_RECOVERIES) {
          withContext(NonCancellable) { runCatching { cleanupUploadSession(uploadUrl) } }
          throw failure
        }
        recoveries++
        try {
          offset = queryUploadOffset(uploadUrl)
          onProgress(CloudFileTransferProgress(offset, source.sizeBytes))
        } catch (alreadyFinalized: GeminiUploadAlreadyFinalized) {
          finalized = alreadyFinalized.file
        }
      }
    }
    val initial = parseGeminiFile(finalized, source)
    return try {
      awaitReadyFile(initial, apiKey)
    } catch (cancelled: CancellationException) {
      withContext(NonCancellable) { runCatching { delete(initial) } }
      throw cancelled
    } catch (failure: Exception) {
      withContext(NonCancellable) { runCatching { delete(initial) } }
      throw failure
    }
  }

  override suspend fun retrieve(fileId: String): CloudRemoteFileReference {
    val apiKey = requireApiKey()
    val resourceName = normalizeFileId(fileId)
    val response = httpClient.get("${route.metadataEndpoint}/$resourceName") {
      header(GEMINI_API_KEY_HEADER, apiKey)
    }
    val body = response.bodyAsText()
    if (!response.status.isSuccess()) {
      throw geminiFileHttpError(response.status.value, body, response.headers)
    }
    val root = parseGeminiFileObject(body)
    return parseGeminiFile(root, fallback = null)
  }

  override suspend fun delete(file: CloudRemoteFileReference) {
    require(file.provider == provider) { "Remote file belongs to a different provider." }
    require(file.ownership == CloudRemoteFileOwnership.GALLERY_MANAGED) {
      "Gallery cannot delete a remote file it does not own."
    }
    val apiKey = requireApiKey()
    val resourceName = normalizeFileId(file.id)
    val response = httpClient.delete("${route.deleteEndpoint}/$resourceName") {
      header(GEMINI_API_KEY_HEADER, apiKey)
    }
    if (!response.status.isSuccess()) {
      val body = response.bodyAsText()
      throw geminiFileHttpError(response.status.value, body, response.headers)
    }
  }

  private suspend fun startUpload(source: CloudFileUploadSource, apiKey: String): String {
    val metadata = buildJsonObject {
      putJsonObject("file") { put("display_name", source.displayName) }
    }
    val response = httpClient.post(route.uploadEndpoint) {
      header(GEMINI_API_KEY_HEADER, apiKey)
      header("X-Goog-Upload-Protocol", "resumable")
      header("X-Goog-Upload-Command", "start")
      header("X-Goog-Upload-Header-Content-Length", source.sizeBytes.toString())
      header("X-Goog-Upload-Header-Content-Type", normalizedCloudMimeType(source.mimeType))
      contentType(ContentType.Application.Json)
      setBody(metadata.toString())
    }
    if (!response.status.isSuccess()) {
      throw geminiFileHttpError(response.status.value, response.bodyAsText(), response.headers)
    }
    val uploadUrl = response.headers["X-Goog-Upload-URL"]
      ?: throw CloudProviderException(
        provider, null, "Gemini did not return a resumable upload session.",
        errorKindOverride = CloudProviderErrorKind.SERVER,
      )
    val parsed = runCatching { URI(uploadUrl) }.getOrNull()
    if (parsed?.scheme != "https" ||
      parsed?.host != GEMINI_UPLOAD_HOST ||
      (parsed?.port != -1 && parsed?.port != 443) ||
      parsed?.userInfo != null ||
      parsed?.fragment != null
    ) {
      throw CloudProviderException(
        provider, null, "Gemini returned an invalid resumable upload endpoint.",
        errorKindOverride = CloudProviderErrorKind.SERVER,
      )
    }
    return uploadUrl
  }

  private suspend fun uploadFromOffset(
    uploadUrl: String,
    source: CloudFileUploadSource,
    startOffset: Long,
    onProgress: (CloudFileTransferProgress) -> Unit,
  ): JsonObject {
    require(startOffset in 0L..source.sizeBytes) { "Gemini upload offset is outside the source file." }
    withContext(Dispatchers.IO) { source.openStream() }.use { input ->
      withContext(Dispatchers.IO) { skipExactly(input, startOffset) }
      var offset = startOffset
      val buffer = ByteArray(UPLOAD_CHUNK_BYTES)
      while (offset < source.sizeBytes) {
        val expected = minOf(buffer.size.toLong(), source.sizeBytes - offset).toInt()
        val count = withContext(Dispatchers.IO) { readChunk(input, buffer, expected) }
        if (count != expected) {
          throw IOException("Local file ended before its declared size.")
        }
        val finalChunk = offset + count == source.sizeBytes
        if (finalChunk && withContext(Dispatchers.IO) { input.read() } != -1) {
          throw IOException("Local file contains more bytes than its declared size.")
        }
        val response = httpClient.post(uploadUrl) {
          header(HttpHeaders.ContentLength, count.toString())
          header("X-Goog-Upload-Offset", offset.toString())
          header("X-Goog-Upload-Command", if (finalChunk) "upload, finalize" else "upload")
          setBody(buffer.copyOf(count))
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) throw geminiFileHttpError(response.status.value, body, response.headers)
        offset += count
        onProgress(CloudFileTransferProgress(offset, source.sizeBytes))
        if (finalChunk) return parseGeminiFileObject(body)
      }
    }
    throw IOException("Gemini upload ended without a finalized file response.")
  }

  private suspend fun cancelUploadSession(uploadUrl: String) {
    httpClient.post(uploadUrl) { header("X-Goog-Upload-Command", "cancel") }
  }

  /** Cancels an unfinished session, or deletes the file if cancellation raced with finalization. */
  private suspend fun cleanupUploadSession(uploadUrl: String) {
    val finalized = try {
      queryUploadOffset(uploadUrl)
      null
    } catch (alreadyFinalized: GeminiUploadAlreadyFinalized) {
      alreadyFinalized.file
    } catch (_: Exception) {
      null
    }
    if (finalized != null) {
      val file = runCatching { parseGeminiFile(finalized, fallback = null) }.getOrNull()
      if (file != null) delete(file.copy(ownership = CloudRemoteFileOwnership.GALLERY_MANAGED))
      else cancelUploadSession(uploadUrl)
    } else {
      cancelUploadSession(uploadUrl)
    }
  }

  private suspend fun queryUploadOffset(uploadUrl: String): Long {
    val response = httpClient.post(uploadUrl) {
      header("X-Goog-Upload-Command", "query")
    }
    if (!response.status.isSuccess()) {
      throw geminiFileHttpError(response.status.value, response.bodyAsText(), response.headers)
    }
    val status = response.headers["X-Goog-Upload-Status"]?.lowercase(Locale.ROOT)
    if (status == "final") {
      val body = response.bodyAsText()
      val file = runCatching { parseGeminiFileObject(body) }.getOrNull()
        ?: throw CloudProviderException(
          provider, null, "Gemini finalized the upload but did not return recoverable file metadata.",
          errorKindOverride = CloudProviderErrorKind.SERVER,
        )
      throw GeminiUploadAlreadyFinalized(file)
    }
    if (status != null && status != "active") {
      throw IOException("Gemini resumable upload session is no longer active.")
    }
    return response.headers["X-Goog-Upload-Size-Received"]?.toLongOrNull()
      ?: throw IOException("Gemini did not report the resumable upload offset.")
  }

  private suspend fun awaitReadyFile(
    initial: CloudRemoteFileReference,
    apiKey: String,
  ): CloudRemoteFileReference {
    if (initial.state == CloudRemoteFileState.ACTIVE) return initial
    if (initial.state == CloudRemoteFileState.FAILED) {
      throw CloudProviderException(
        provider, null, "Gemini failed to process the uploaded file.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
      )
    }
    var current = initial
    repeat(FILE_READY_POLL_ATTEMPTS) {
      delay(FILE_READY_POLL_INTERVAL_MILLIS)
      val response = httpClient.get("${route.metadataEndpoint}/${normalizeFileId(current.id)}") {
        header(GEMINI_API_KEY_HEADER, apiKey)
      }
      if (!response.status.isSuccess()) {
        throw geminiFileHttpError(response.status.value, response.bodyAsText(), response.headers)
      }
      current = parseGeminiFile(parseGeminiFileObject(response.bodyAsText()), fallback = null)
        .copy(ownership = initial.ownership)
      when (current.state) {
        CloudRemoteFileState.ACTIVE -> return current
        CloudRemoteFileState.FAILED -> throw CloudProviderException(
          provider, null, "Gemini failed to process the uploaded file.",
          errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
        )
        CloudRemoteFileState.PROCESSING, CloudRemoteFileState.UNKNOWN -> Unit
      }
    }
    throw CloudProviderException(
      provider, null, "Gemini file processing did not reach an active state before the polling deadline.",
      errorKindOverride = CloudProviderErrorKind.SERVER,
    )
  }

  private fun parseGeminiFileObject(body: String): JsonObject {
    val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
      ?: throw CloudProviderException(
        provider, null, "Gemini Files API returned malformed JSON.",
        errorKindOverride = CloudProviderErrorKind.SERVER,
      )
    return root["file"] as? JsonObject ?: root
  }

  private fun parseGeminiFile(
    root: JsonObject,
    fallback: CloudFileUploadSource?,
  ): CloudRemoteFileReference {
    val name = root.stringValue("name")?.takeIf(String::isNotBlank)
      ?: throw CloudProviderException(
        provider, null, "Gemini Files API response did not include a file resource name.",
        errorKindOverride = CloudProviderErrorKind.SERVER,
      )
    val uri = root.stringValue("uri")?.takeIf(String::isNotBlank)
      ?: throw CloudProviderException(
        provider, null, "Gemini Files API response did not include a file URI.",
        errorKindOverride = CloudProviderErrorKind.SERVER,
      )
    val state = when (root.stringValue("state")?.uppercase(Locale.ROOT)) {
      "ACTIVE" -> CloudRemoteFileState.ACTIVE
      "PROCESSING" -> CloudRemoteFileState.PROCESSING
      "FAILED" -> CloudRemoteFileState.FAILED
      else -> CloudRemoteFileState.UNKNOWN
    }
    val size = root.stringValue("sizeBytes")?.toLongOrNull()
      ?: fallback?.sizeBytes
      ?: throw CloudProviderException(
        provider, null, "Gemini Files API response did not include a valid file size.",
        errorKindOverride = CloudProviderErrorKind.SERVER,
      )
    return CloudRemoteFileReference(
      provider = provider,
      id = name,
      uri = uri,
      displayName = root.stringValue("displayName") ?: fallback?.displayName.orEmpty(),
      mimeType = root.stringValue("mimeType") ?: fallback?.mimeType.orEmpty(),
      sizeBytes = size,
      state = state,
      createdAtEpochMillis = root.stringValue("createTime")?.let(::parseEpochMillis),
      expiresAtEpochMillis = root.stringValue("expirationTime")?.let(::parseEpochMillis),
      ownership = if (fallback != null) {
        CloudRemoteFileOwnership.GALLERY_MANAGED
      } else {
        CloudRemoteFileOwnership.EXTERNAL
      },
    )
  }

  private fun requireApiKey(): String = credentials.getApiKey(provider)?.takeIf(String::isNotBlank)
    ?: throw CloudProviderException(
      provider, 401, "Configure a Gemini API key before managing cloud files.",
      errorKindOverride = CloudProviderErrorKind.AUTHENTICATION,
    )

  private fun geminiFileHttpError(status: Int, body: String, headers: Headers): CloudProviderException {
    val kind = when (status) {
      401 -> CloudProviderErrorKind.AUTHENTICATION
      403 -> CloudProviderErrorKind.PERMISSION
      402 -> CloudProviderErrorKind.QUOTA_EXHAUSTED
      404 -> CloudProviderErrorKind.MODEL_UNAVAILABLE
      408 -> CloudProviderErrorKind.NETWORK
      413, 415, 422, 400 -> CloudProviderErrorKind.INVALID_REQUEST
      429 -> CloudProviderErrorKind.RATE_LIMIT
      in 500..599 -> CloudProviderErrorKind.SERVER
      else -> CloudProviderErrorKind.UNKNOWN
    }
    return CloudProviderException(
      provider, status, "Gemini Files API request failed (HTTP $status).",
      retryAfterSeconds = parseCloudRetryAfterSeconds(headers["Retry-After"]),
      providerRequestId = headers["x-request-id"] ?: headers["request-id"],
      errorKindOverride = kind,
    )
  }

  /** Accepts the Files API resource name and returns only its path-safe opaque ID. */
  private fun normalizeFileId(fileId: String): String {
    val value = fileId.trim().removePrefix("files/")
    require(Regex("^[A-Za-z0-9_-]{1,128}$").matches(value)) {
      "Gemini file ID must be a files/{id} resource name or ID."
    }
    return value
  }

  private fun Throwable.isResumableGeminiUploadFailure(): Boolean {
    if (this is CloudProviderException) {
      return normalizedError.kind in setOf(
        CloudProviderErrorKind.NETWORK,
        CloudProviderErrorKind.RATE_LIMIT,
        CloudProviderErrorKind.SERVER,
      )
    }
    var current: Throwable? = this
    while (current != null) {
      if (current is IOException) return true
      if (current.javaClass.simpleName in setOf(
          "ConnectTimeoutException",
          "HttpRequestTimeoutException",
          "SocketTimeoutException",
        )
      ) return true
      current = current.cause
    }
    return false
  }

  private fun skipExactly(input: InputStream, byteCount: Long) {
    var remaining = byteCount
    while (remaining > 0L) {
      val skipped = input.skip(remaining)
      if (skipped > 0L) {
        remaining -= skipped
      } else {
        if (input.read() == -1) throw IOException("Local file ended before the resume offset.")
        remaining--
      }
    }
  }

  private fun readChunk(input: InputStream, buffer: ByteArray, expected: Int): Int {
    var total = 0
    while (total < expected) {
      val count = input.read(buffer, total, expected - total)
      if (count < 0) break
      if (count == 0) continue
      total += count
    }
    return total
  }

  private fun parseEpochMillis(value: String): Long? =
    runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()

  private fun JsonObject.stringValue(key: String): String? =
    this[key]?.let { value ->
      (value as? kotlinx.serialization.json.JsonPrimitive)?.content
    }

  private class GeminiUploadAlreadyFinalized(val file: JsonObject) : IOException()

  companion object {
    private const val FILES_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/files"
    private const val UPLOAD_ENDPOINT = "https://generativelanguage.googleapis.com/upload/v1beta/files"
    private const val GEMINI_UPLOAD_HOST = "generativelanguage.googleapis.com"
    private const val GEMINI_API_KEY_HEADER = "x-goog-api-key"
    private const val UPLOAD_CHUNK_BYTES = 4 * 1024 * 1024
    private const val MAX_UPLOAD_RECOVERIES = 2
    private const val FILE_READY_POLL_ATTEMPTS = 40
    private const val FILE_READY_POLL_INTERVAL_MILLIS = 3_000L
  }
}
