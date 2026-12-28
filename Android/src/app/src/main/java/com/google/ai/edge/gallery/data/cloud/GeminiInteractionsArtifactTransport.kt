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

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * Retrieves inline media returned by a stored Gemini Interaction.
 *
 * The reference is an opaque interaction/step/content locator produced by the job parser. This
 * transport never dereferences provider-supplied URLs or GCS URIs. Those require a separately
 * configured storage credential and are intentionally not supported by this API-key adapter.
 */
@Singleton
class GeminiInteractionsArtifactTransport @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) : CloudArtifactTransport {
  override suspend fun download(
    reference: CloudArtifactReference,
    maxBytes: Long,
  ): CloudArtifactContent {
    require(reference.provider == CloudProvider.GEMINI_DEVELOPER) {
      "Gemini artifact transport accepts Gemini Developer API artifacts only."
    }
    require(maxBytes in 1L..MAX_ARTIFACT_BYTES) {
      "Artifact download limit must be between 1 byte and 12 MiB."
    }
    if (reference.delivery == CloudArtifactDelivery.CLOUD_STORAGE_URI) {
      throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 501,
        "This artifact is stored in Google Cloud Storage; a separate scoped Cloud Storage credential handoff is required.",
      )
    }
    if (reference.byteLength != null && reference.byteLength > maxBytes) {
      throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 413, "Media artifact exceeds the caller's download limit.",
      )
    }
    if (reference.expiresAtEpochMillis?.let { it <= System.currentTimeMillis() } == true) {
      throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 410, "Gemini interaction artifact has expired.",
      )
    }
    val locator = parseLocator(reference.providerArtifactId)
    val apiKey = credentials.getApiKey(CloudProvider.GEMINI_DEVELOPER)
      ?.takeIf(String::isNotBlank)
      ?: throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 401, "Configure a Gemini Developer API key before downloading an artifact.",
      )
    val response = httpClient.get("$INTERACTIONS_ENDPOINT/${locator.interactionId.urlPathSegment()}") {
      header("x-goog-api-key", apiKey)
      header("Api-Revision", API_REVISION)
    }
    if (!response.status.isSuccess()) {
      throw CloudProviderException(
        provider = CloudProvider.GEMINI_DEVELOPER,
        statusCode = response.status.value,
        message = "Gemini media artifact retrieval failed (HTTP ${response.status.value}).",
      )
    }
    val body = response.readBoundedJson(maxBytes)
    val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
      ?: throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 502, "Gemini returned a malformed artifact response.",
      )
    val steps = root["steps"] as? JsonArray
      ?: throw CloudProviderException(CloudProvider.GEMINI_DEVELOPER, 502, "Gemini artifact response has no output steps.")
    val step = steps.getOrNull(locator.stepIndex) as? JsonObject
      ?: throw CloudProviderException(CloudProvider.GEMINI_DEVELOPER, 404, "Gemini media artifact is no longer available.")
    val parts = step["content"] as? JsonArray
      ?: throw CloudProviderException(CloudProvider.GEMINI_DEVELOPER, 502, "Gemini output step has no content.")
    val part = parts.getOrNull(locator.contentIndex) as? JsonObject
      ?: throw CloudProviderException(CloudProvider.GEMINI_DEVELOPER, 404, "Gemini media artifact is no longer available.")
    val type = part.string("type")
    val expectedType = when (reference.kind) {
      CloudArtifactKind.IMAGE -> "image"
      CloudArtifactKind.AUDIO -> "audio"
      CloudArtifactKind.VIDEO -> "video"
    }
    if (step.string("type") != "model_output" || type != expectedType ||
      part.string("mime_type") != reference.mimeType
    ) {
      throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 502, "Gemini artifact identity or MIME type changed; refusing the download.",
      )
    }
    val encoded = part.string("data")
      ?: throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 501, "This Gemini artifact uses URI delivery, which requires a separate storage handoff.",
      )
    val estimatedLength = decodedBase64Length(encoded)
    if (estimatedLength == null || estimatedLength > maxBytes) {
      throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 413, "Gemini media artifact exceeds the caller's download limit.",
      )
    }
    val bytes = runCatching { Base64.getDecoder().decode(encoded) }.getOrElse {
      throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 502, "Gemini returned invalid base64 media data.",
      )
    }
    if (bytes.isEmpty() || bytes.size.toLong() != estimatedLength ||
      (reference.byteLength != null && bytes.size.toLong() != reference.byteLength)
    ) {
      throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 502, "Gemini media artifact length does not match its metadata.",
      )
    }
    return CloudArtifactContent(reference.copy(byteLength = bytes.size.toLong()), bytes)
  }

  private fun parseLocator(value: String): ArtifactLocator {
    val last = value.lastIndexOf('#')
    val middle = if (last > 0) value.lastIndexOf('#', last - 1) else -1
    if (middle <= 0 || last <= middle + 1) {
      throw CloudProviderException(CloudProvider.GEMINI_DEVELOPER, 400, "Invalid Gemini artifact reference.")
    }
    val step = value.substring(middle + 1, last).toIntOrNull()
    val content = value.substring(last + 1).toIntOrNull()
    if (step == null || content == null || step < 0 || content < 0) {
      throw CloudProviderException(CloudProvider.GEMINI_DEVELOPER, 400, "Invalid Gemini artifact reference.")
    }
    return ArtifactLocator(value.substring(0, middle), step, content)
  }

  private suspend fun HttpResponse.readBoundedJson(maxArtifactBytes: Long): String {
    val responseLimit = (maxArtifactBytes * 4L / 3L + JSON_OVERHEAD_BYTES).coerceAtMost(MAX_RESPONSE_BYTES)
    val channel = bodyAsChannel()
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0L
    while (true) {
      val count = channel.readAvailable(buffer, 0, buffer.size)
      if (count < 0) break
      if (count == 0) continue
      total += count
      if (total > responseLimit) {
        throw CloudProviderException(
          CloudProvider.GEMINI_DEVELOPER, 413, "Gemini artifact response exceeded the bounded download limit.",
        )
      }
      output.write(buffer, 0, count)
    }
    return output.toByteArray().toString(Charsets.UTF_8)
  }

  private fun decodedBase64Length(value: String): Long? {
    if (value.length % 4 != 0) return null
    val padding = value.takeLastWhile { it == '=' }.length
    if (padding > 2) return null
    if (value.dropLast(padding).any {
        it !in "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
      }) return null
    return (value.length.toLong() / 4L * 3L - padding).coerceAtLeast(0L)
  }

  private data class ArtifactLocator(
    val interactionId: String,
    val stepIndex: Int,
    val contentIndex: Int,
  )

  private fun JsonObject.string(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

  private fun String.urlPathSegment(): String =
    java.net.URLEncoder.encode(this, Charsets.UTF_8.name()).replace("+", "%20")

  private companion object {
    const val INTERACTIONS_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/interactions"
    const val API_REVISION = "2026-05-20"
    const val MAX_ARTIFACT_BYTES = 12L * 1024L * 1024L
    const val MAX_RESPONSE_BYTES = 64L * 1024L * 1024L
    const val JSON_OVERHEAD_BYTES = 2L * 1024L * 1024L
  }
}
