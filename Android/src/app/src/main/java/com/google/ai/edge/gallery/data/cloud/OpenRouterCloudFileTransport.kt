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
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

/**
 * OpenRouter Files API transport. The API accepts one multipart request and has no documented
 * resumable-upload protocol, so Gallery never retries an interrupted upload automatically.
 * The multipart body streams bounded chunks and reports bytes actually written to the request.
 */
@Singleton
class OpenRouterCloudFileTransport @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) : CloudFileTransport {
  override val provider: CloudProvider = CloudProvider.OPENROUTER
  override val constraints: CloudFileProviderConstraints = OPENROUTER_FILE_CONSTRAINTS
  override val route = CloudFileTransportRoute(
    provider = provider,
    uploadEndpoint = FILES_ENDPOINT,
    metadataEndpoint = FILES_ENDPOINT,
    deleteEndpoint = FILES_ENDPOINT,
    uploadMethod = "POST",
    metadataMethod = "GET",
    deleteMethod = "DELETE",
    uploadProtocol = CloudFileUploadProtocol.SINGLE_REQUEST_MULTIPART,
    authenticationHeader = HttpHeaders.Authorization,
  )

  override suspend fun upload(
    source: CloudFileUploadSource,
    onProgress: (CloudFileTransferProgress) -> Unit,
  ): CloudRemoteFileReference {
    constraints.validate(source)
    val apiKey = requireApiKey()
    val boundary = "gallery-${UUID.randomUUID()}"
    val filename = safeMultipartFilename(source.displayName)
    val prefix = (
      "--$boundary\r\n" +
        "Content-Disposition: form-data; name=\"file\"; filename=\"$filename\"\r\n" +
        "Content-Type: ${normalizedCloudMimeType(source.mimeType)}\r\n\r\n"
      ).toByteArray(Charsets.UTF_8)
    val suffix = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
    val body = object : OutgoingContent.WriteChannelContent() {
      override val contentType = ContentType.MultiPart.FormData.withParameter("boundary", boundary)
      override val contentLength: Long = prefix.size.toLong() + source.sizeBytes + suffix.size

      override suspend fun writeTo(channel: ByteWriteChannel) {
        channel.writeFully(prefix)
        var transferred = 0L
        val buffer = ByteArray(UPLOAD_BUFFER_BYTES)
        source.openStream().use { input ->
          while (transferred < source.sizeBytes) {
            val expected = minOf(buffer.size.toLong(), source.sizeBytes - transferred).toInt()
            val count = withContext(Dispatchers.IO) { readChunk(input, buffer, expected) }
            if (count != expected) throw IOException("Local file ended before its declared size.")
            channel.writeFully(buffer, 0, count)
            transferred += count
            onProgress(CloudFileTransferProgress(transferred, source.sizeBytes))
          }
          if (withContext(Dispatchers.IO) { input.read() } != -1) {
            throw IOException("Local file contains more bytes than its declared size.")
          }
        }
        channel.writeFully(suffix)
      }
    }
    val response = httpClient.post(route.uploadEndpoint) {
      header(HttpHeaders.Authorization, "Bearer $apiKey")
      setBody(body)
      header(HttpHeaders.ContentType, body.contentType.toString())
    }
    val responseBody = response.bodyAsText()
    if (!response.status.isSuccess()) {
      throw openRouterFileHttpError(response.status.value, responseBody, response.headers)
    }
    return parseOpenRouterFile(responseBody, source)
  }

  override suspend fun retrieve(fileId: String): CloudRemoteFileReference {
    val apiKey = requireApiKey()
    val id = normalizeOpenRouterFileId(fileId)
    val response = httpClient.get("${route.metadataEndpoint}/$id") {
      header(HttpHeaders.Authorization, "Bearer $apiKey")
    }
    val body = response.bodyAsText()
    if (!response.status.isSuccess()) throw openRouterFileHttpError(response.status.value, body, response.headers)
    return parseOpenRouterFile(body, fallback = null)
  }

  override suspend fun delete(file: CloudRemoteFileReference) {
    require(file.provider == provider) { "Remote file belongs to a different provider." }
    require(file.ownership == CloudRemoteFileOwnership.GALLERY_MANAGED) {
      "Gallery cannot delete a remote file it does not own."
    }
    val apiKey = requireApiKey()
    val id = normalizeOpenRouterFileId(file.id)
    val response = httpClient.delete("${route.deleteEndpoint}/$id") {
      header(HttpHeaders.Authorization, "Bearer $apiKey")
    }
    if (!response.status.isSuccess()) {
      throw openRouterFileHttpError(response.status.value, response.bodyAsText(), response.headers)
    }
  }

  private fun parseOpenRouterFile(
    body: String,
    fallback: CloudFileUploadSource?,
  ): CloudRemoteFileReference {
    val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
      ?: throw CloudProviderException(
        provider, null, "OpenRouter Files API returned malformed JSON.",
        errorKindOverride = CloudProviderErrorKind.SERVER,
      )
    val id = root.stringValue("id")?.takeIf { it.startsWith("or_file_") }
      ?: throw CloudProviderException(
        provider, null, "OpenRouter Files API response did not include a valid file ID.",
        errorKindOverride = CloudProviderErrorKind.SERVER,
      )
    val size = root.longValue("size_bytes") ?: fallback?.sizeBytes
      ?: throw CloudProviderException(
        provider, null, "OpenRouter Files API response did not include a valid file size.",
        errorKindOverride = CloudProviderErrorKind.SERVER,
      )
    return CloudRemoteFileReference(
      provider = provider,
      id = id,
      displayName = root.stringValue("filename") ?: fallback?.displayName.orEmpty(),
      mimeType = root.stringValue("mime_type") ?: fallback?.mimeType.orEmpty(),
      sizeBytes = size,
      state = CloudRemoteFileState.ACTIVE,
      createdAtEpochMillis = root.stringValue("created_at")?.let {
        runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull()
      },
      ownership = if (fallback != null) {
        CloudRemoteFileOwnership.GALLERY_MANAGED
      } else {
        CloudRemoteFileOwnership.EXTERNAL
      },
    )
  }

  private fun requireApiKey(): String = credentials.getApiKey(provider)?.takeIf(String::isNotBlank)
    ?: throw CloudProviderException(
      provider, 401, "Configure an OpenRouter API key before managing cloud files.",
      errorKindOverride = CloudProviderErrorKind.AUTHENTICATION,
    )

  private fun normalizeOpenRouterFileId(fileId: String): String {
    val id = fileId.trim()
    require(Regex("^or_file_[A-Za-z0-9_-]+$").matches(id)) {
      "OpenRouter file ID has an invalid format."
    }
    return id
  }

  private fun openRouterFileHttpError(status: Int, body: String, headers: Headers): CloudProviderException {
    val providerMessage = openRouterProviderErrorMessage(body)
    val errorObject = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
      ?.get("error") as? JsonObject
    val kind = openRouterProviderErrorKind(
      status,
      providerMessage,
      errorObject?.get("type")?.let { (it as? JsonPrimitive)?.content },
    ) ?: when (status) {
      401 -> CloudProviderErrorKind.AUTHENTICATION
      403 -> CloudProviderErrorKind.PERMISSION
      404 -> CloudProviderErrorKind.MODEL_UNAVAILABLE
      408 -> CloudProviderErrorKind.NETWORK
      413, 415, 422 -> CloudProviderErrorKind.INVALID_REQUEST
      429 -> CloudProviderErrorKind.RATE_LIMIT
      in 500..599 -> CloudProviderErrorKind.SERVER
      else -> CloudProviderErrorKind.UNKNOWN
    }
    return CloudProviderException(
      provider, status,
      providerMessage ?: "OpenRouter Files API request failed (HTTP $status).",
      retryAfterSeconds = parseCloudRetryAfterSeconds(headers["Retry-After"]),
      providerRequestId = headers["x-request-id"] ?: headers["request-id"],
      rateLimit = parseOpenRouterRateLimitMetadata(headers, body),
      errorKindOverride = kind,
    )
  }

  private fun safeMultipartFilename(value: String): String =
    value.map { character ->
      if (character.code < 0x20 || character in "<>:\"|?*/\\\\") '_' else character
    }.joinToString("").take(255).ifBlank { "upload.bin" }

  private fun readChunk(input: java.io.InputStream, buffer: ByteArray, expected: Int): Int {
    var total = 0
    while (total < expected) {
      val count = input.read(buffer, total, expected - total)
      if (count < 0) break
      if (count == 0) continue
      total += count
    }
    return total
  }

  private fun JsonObject.stringValue(key: String): String? =
    (this[key] as? JsonPrimitive)?.content

  private fun JsonObject.longValue(key: String): Long? =
    stringValue(key)?.toLongOrNull()

  companion object {
    private const val FILES_ENDPOINT = "https://openrouter.ai/api/v1/files"
    private const val UPLOAD_BUFFER_BYTES = 256 * 1024
  }
}
