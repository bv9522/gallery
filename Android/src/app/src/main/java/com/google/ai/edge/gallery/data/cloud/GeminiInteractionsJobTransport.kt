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
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.HttpResponse
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import java.time.Instant
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Gemini Developer API Interactions background-job transport.
 *
 * This adapter handles the exact Gemini Developer API Interactions job lifecycle. Media outputs
 * remain typed references and are retrieved only by the separately bounded artifact transport.
 */
internal object GeminiInteractionsOperationPolicy {
  const val VIDEO_GENERATION_MODEL_ID = "gemini-omni-1.2-flash"
  const val BACKGROUND_TEXT_MODEL_ID = "gemini-3.8-flash"

  fun validate(request: CloudJobSubmission, input: JsonObject) {
    require(request.provider == CloudProvider.GEMINI_DEVELOPER) {
      "Gemini Interactions policy accepts Gemini Developer API jobs only."
    }
    when (request.operation) {
      CloudOperation.VIDEO_GENERATION -> {
        require(request.modelId == VIDEO_GENERATION_MODEL_ID) {
          "Gemini video generation requires the exact gemini-omni-1.2-flash model."
        }
        require(textOnlyInput(input)) {
          "This Gallery Interactions adapter currently accepts text-only video-generation prompts."
        }
        val generationConfig = input["generation_config"] as? JsonObject
        val videoConfig = generationConfig?.get("video_config") as? JsonObject
        val task = videoConfig?.stringValue("task")
        require(task == null || task == "text_to_video") {
          "This Gallery route currently implements text_to_video only."
        }
        val format = input["response_format"] as? JsonObject
          ?: throw IllegalArgumentException("Gemini video generation requires an explicit video response_format object.")
        require(format.stringValue("type") == "video") {
          "Gemini video generation response_format.type must be video."
        }
        val delivery = format.stringValue("delivery") ?: "inline"
        require(delivery == "inline") {
          "Gemini video generation currently requires inline delivery; Cloud Storage delivery needs a separate credential handoff."
        }
        val duration = format.stringValue("duration") ?: throw IllegalArgumentException("Gemini video generation requires an explicit duration.")
        require(duration.matches(Regex("(?:[3-9]|10)s"))) { "Gallery currently bounds Gemini Omni video duration to 3–10 seconds." }
        val resolution = format.stringValue("resolution") ?: throw IllegalArgumentException("Gemini video generation requires an explicit resolution.")
        require(resolution in setOf("360p", "720p")) { "Gallery currently bounds Gemini Omni video output to 360p or 720p." }
        val aspect = format.stringValue("aspect_ratio") ?: throw IllegalArgumentException("Gemini video generation requires an explicit aspect ratio.")
        require(aspect in setOf("16:9", "9:16")) { "Gemini Omni video aspect ratio must be 16:9 or 9:16." }
      }
      CloudOperation.TEXT_CONVERSATION,
      CloudOperation.TEXT_ANALYSIS,
      CloudOperation.TEXT_GENERATION -> {
        require(request.modelId == BACKGROUND_TEXT_MODEL_ID) {
          "Gemini background text jobs require the exact documented gemini-3.8-flash model."
        }
        require(textOnlyInput(input)) {
          "Gemini background text jobs currently accept text-only input."
        }
      }
      else -> throw IllegalArgumentException(
        "Gemini Interactions background transport does not implement ${request.operation.name}.",
      )
    }
  }

  private fun textOnlyInput(input: JsonObject): Boolean {
    val value = input["input"] ?: return false
    return when (value) {
      is kotlinx.serialization.json.JsonPrimitive ->
        value.isString && value.contentOrNull?.isNotBlank() == true
      is JsonArray -> value.isNotEmpty() && value.all { element ->
        val part = element as? JsonObject ?: return@all false
        part.stringValue("type") == "text" && part.stringValue("text")?.isNotBlank() == true
      }
      else -> false
    }
  }

  private fun JsonObject.stringValue(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
      ?.takeIf(String::isNotBlank)
}

@Singleton
class GeminiInteractionsJobTransport @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) : CloudJobTransport {
  override suspend fun submit(request: CloudJobSubmission): CloudJobSnapshot {
    val (apiKey, body) = try {
      require(request.provider == CloudProvider.GEMINI_DEVELOPER) {
        "Gemini Interactions transport accepts Gemini Developer API jobs only."
      }
      val key = credentials.getApiKey(CloudProvider.GEMINI_DEVELOPER)
        ?.takeIf(String::isNotBlank)
        ?: throw CloudProviderException(
          CloudProvider.GEMINI_DEVELOPER, 401, "Configure a Gemini Developer API key before submitting a background job.",
        )
      val input = runCatching { Json.parseToJsonElement(request.requestJson) as? JsonObject }.getOrNull()
        ?: throw CloudProviderException(
          CloudProvider.GEMINI_DEVELOPER, 400, "Background job request must be a valid JSON object.",
        )
      GeminiInteractionsOperationPolicy.validate(request, input)
      val accountAccess = ProviderCloudRuntimeAccountEligibilityChecker(httpClient).check(
        CloudProvider.GEMINI_DEVELOPER, request.modelId, key, request.operation,
      )
      if (accountAccess != CapabilitySupport.SUPPORTED ||
        credentials.getApiKey(CloudProvider.GEMINI_DEVELOPER) != key
      ) throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 403,
        "The current Gemini account has not been verified for this exact model and operation. No background job was submitted.",
        errorKindOverride = CloudProviderErrorKind.PERMISSION,
      )
      require(input["input"] != null) { "Gemini Interactions request must include input." }
      require(input["background"] == null || input["background"].toString() == "true") {
        "Gemini Interactions background must be enabled for asynchronous jobs."
      }
      require(input["store"] == null || input["store"].toString() == "true") {
        "Gemini Interactions background jobs require stateful storage for reconciliation."
      }
      val requestBody = buildJsonObject {
        input.forEach { (keyName, value) ->
          if (keyName != "model" && keyName != "background" && keyName != "store") put(keyName, value)
        }
        put("model", request.modelId)
        put("background", true)
        put("store", true)
      }
      key to requestBody
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
      throw CloudJobSubmissionCancelledBeforeDispatchException(cancelled)
    } catch (failure: Exception) {
      throw CloudJobSubmissionNotDispatchedException(
        "Gemini Interactions submission failed before the provider POST was started.", failure,
      )
    }
    val response = httpClient.post(INTERACTIONS_ENDPOINT) {
      header("x-goog-api-key", apiKey)
      header("Api-Revision", API_REVISION)
      contentType(ContentType.Application.Json)
      setBody(body.toString())
    }
    val responseBody = response.readBodyBounded()
    if (!response.status.isSuccess()) {
      val providerFailure = failure(response.status.value, response.headers[REQUEST_ID_HEADER], responseBody)
      if (response.status.value in 400..499 && response.status.value != 408) {
        throw CloudJobSubmissionRejectedException(
          "Gemini rejected the background-job submission.", providerFailure,
        )
      }
      throw providerFailure
    }
    val json = parseResponse(responseBody)
    return snapshot(json, request, response.headers[REQUEST_ID_HEADER])
  }

  override suspend fun get(handle: CloudJobHandle): CloudJobSnapshot {
    require(handle.provider == CloudProvider.GEMINI_DEVELOPER) { "Job handle belongs to another provider." }
    val apiKey = requireApiKey()
    val response = httpClient.get("$INTERACTIONS_ENDPOINT/${handle.providerJobId.urlPathSegment()}") {
      header("x-goog-api-key", apiKey)
      header("Api-Revision", API_REVISION)
    }
    val body = response.readBodyBounded()
    if (!response.status.isSuccess()) throw failure(response.status.value, response.headers[REQUEST_ID_HEADER], body)
    return snapshot(parseResponse(body), handle, response.headers[REQUEST_ID_HEADER])
  }

  override suspend fun cancel(handle: CloudJobHandle): CloudJobSnapshot {
    require(handle.provider == CloudProvider.GEMINI_DEVELOPER) { "Job handle belongs to another provider." }
    val apiKey = requireApiKey()
    val response = httpClient.post("$INTERACTIONS_ENDPOINT/${handle.providerJobId.urlPathSegment()}/cancel") {
      header("x-goog-api-key", apiKey)
      header("Api-Revision", API_REVISION)
    }
    val body = response.readBodyBounded()
    if (!response.status.isSuccess()) throw failure(response.status.value, response.headers[REQUEST_ID_HEADER], body)
    return snapshot(parseResponse(body), handle, response.headers[REQUEST_ID_HEADER])
  }

  override suspend fun delete(handle: CloudJobHandle) {
    require(handle.provider == CloudProvider.GEMINI_DEVELOPER) { "Job handle belongs to another provider." }
    val current = get(handle)
    if (!current.state.isTerminal) {
      throw CloudProviderException(
        provider = CloudProvider.GEMINI_DEVELOPER,
        statusCode = 409,
        message = "Only a terminal Gemini Interaction can be deleted; cancel it first if it is still running.",
      )
    }
    val apiKey = requireApiKey()
    val response = httpClient.delete("$INTERACTIONS_ENDPOINT/${handle.providerJobId.urlPathSegment()}") {
      header("x-goog-api-key", apiKey)
      header("Api-Revision", API_REVISION)
    }
    if (!response.status.isSuccess()) {
      throw failure(response.status.value, response.headers[REQUEST_ID_HEADER], response.readBodyBounded())
    }
  }

  private fun requireApiKey(): String = credentials.getApiKey(CloudProvider.GEMINI_DEVELOPER)
    ?.takeIf(String::isNotBlank)
    ?: throw CloudProviderException(
      CloudProvider.GEMINI_DEVELOPER, 401, "Configure a Gemini Developer API key before managing a background job.",
    )

  private fun snapshot(
    json: JsonObject,
    request: CloudJobSubmission,
    requestId: String?,
  ): CloudJobSnapshot {
    val id = json.string("id") ?: throw CloudProviderException(
      CloudProvider.GEMINI_DEVELOPER, 502, "Gemini Interactions response did not contain a job ID.",
    )
    val createdAt = json.epochMillis("created") ?: System.currentTimeMillis()
    val handle = CloudJobHandle(
      provider = CloudProvider.GEMINI_DEVELOPER,
      operation = request.operation,
      providerJobId = id,
      modelId = request.modelId,
      createdAtEpochMillis = createdAt,
      // Gemini retention varies by tier and the user's AI Studio setting. Never invent an expiry.
      expiresAtEpochMillis = json.epochMillis("expires_at") ?: json.epochMillis("expiresAt"),
      providerRequestId = requestId,
    )
    return snapshot(json, handle, requestId)
  }

  private fun snapshot(
    json: JsonObject,
    handle: CloudJobHandle,
    requestId: String?,
  ): CloudJobSnapshot {
    val rawStatus = json.string("status")?.lowercase()
      ?: throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 502, "Gemini Interactions response did not contain a job status.",
      )
    val state = when (rawStatus) {
      "in_progress" -> CloudJobState.RUNNING
      "requires_action" -> CloudJobState.UNKNOWN
      "completed" -> CloudJobState.SUCCEEDED
      "failed", "incomplete" -> CloudJobState.FAILED
      "cancelled" -> CloudJobState.CANCELLED
      else -> CloudJobState.UNKNOWN
    }
    val failure = if (state == CloudJobState.FAILED) interactionFailure(json) else null
    return CloudJobSnapshot(
      handle = handle.copy(providerRequestId = requestId ?: handle.providerRequestId),
      state = state,
      safeStatusMessage = when (state) {
        CloudJobState.RUNNING -> "Gemini background job is running."
        CloudJobState.SUCCEEDED -> "Gemini background job completed."
        CloudJobState.CANCELLED -> "Gemini background job was cancelled."
        CloudJobState.FAILED -> "Gemini background job failed."
        else -> null
      },
      artifacts = if (state == CloudJobState.SUCCEEDED) extractArtifactReferences(json, handle, requestId) else emptyList(),
      failure = failure,
      updatedAtEpochMillis = json.epochMillis("updated") ?: System.currentTimeMillis().coerceAtLeast(handle.createdAtEpochMillis),
    )
  }

  private fun interactionFailure(json: JsonObject): CloudJobFailure {
    val firstError = (json["errors"] as? JsonArray)?.firstOrNull() as? JsonObject
    val rawCode = firstError?.string("code")
      ?: firstError?.string("status")
      ?: "interaction_failed"
    val providerCode = rawCode.filter { it.isLetterOrDigit() || it in "._-" }.take(80)
      .ifBlank { "interaction_failed" }
    val normalized = providerCode.lowercase()
    val kind = when {
      normalized.contains("resource_exhausted") || normalized.contains("quota_exceeded") ->
        CloudProviderErrorKind.QUOTA_EXHAUSTED
      normalized.contains("rate_limit") || normalized.contains("too_many_requests") ->
        CloudProviderErrorKind.RATE_LIMIT
      normalized.contains("content_blocked") || normalized.contains("prohibited_content") ||
        normalized.contains("safety") -> CloudProviderErrorKind.CONTENT_POLICY
      normalized.contains("invalid_argument") || normalized.contains("invalid_request") ->
        CloudProviderErrorKind.INVALID_REQUEST
      normalized.contains("unauthenticated") -> CloudProviderErrorKind.AUTHENTICATION
      normalized.contains("permission_denied") -> CloudProviderErrorKind.PERMISSION
      normalized.contains("unavailable") || normalized.contains("deadline_exceeded") ||
        normalized.contains("internal") -> CloudProviderErrorKind.SERVER
      else -> CloudProviderErrorKind.SERVER
    }
    val message = when (kind) {
      CloudProviderErrorKind.QUOTA_EXHAUSTED -> "Gemini background job exhausted the available project quota."
      CloudProviderErrorKind.RATE_LIMIT -> "Gemini background job was rate limited."
      CloudProviderErrorKind.CONTENT_POLICY -> "Gemini blocked the generated output under its content-safety policy."
      CloudProviderErrorKind.INVALID_REQUEST -> "Gemini rejected the background job request."
      CloudProviderErrorKind.AUTHENTICATION -> "Gemini background job authentication failed."
      CloudProviderErrorKind.PERMISSION -> "Gemini background job is not permitted for this account or model."
      else -> "Gemini background job failed."
    }
    val retryable = normalized.contains("unavailable") ||
      normalized.contains("deadline_exceeded") || normalized.contains("internal")
    return CloudJobFailure(
      kind = kind,
      safeMessage = message,
      providerCode = providerCode,
      retryable = retryable,
    )
  }

  private fun extractArtifactReferences(
    json: JsonObject,
    handle: CloudJobHandle,
    requestId: String?,
  ): List<CloudArtifactReference> {
    val steps = json["steps"] as? JsonArray ?: return emptyList()
    return buildList {
      steps.forEachIndexed stepLoop@ { stepIndex, stepElement ->
        val step = stepElement as? JsonObject ?: return@stepLoop
        if (step.string("type") != "model_output") return@stepLoop
        val parts = step["content"] as? JsonArray ?: return@stepLoop
        parts.forEachIndexed partLoop@ { contentIndex, partElement ->
          val part = partElement as? JsonObject ?: return@partLoop
          val kind = when (part.string("type")) {
            "image" -> CloudArtifactKind.IMAGE
            "audio" -> CloudArtifactKind.AUDIO
            "video" -> CloudArtifactKind.VIDEO
            else -> return@partLoop
          }
          val mimeType = part.string("mime_type")
            ?: throw CloudProviderException(
              CloudProvider.GEMINI_DEVELOPER, 502, "Gemini media output omitted its MIME type.",
            )
          val expectedMimePrefix = when (kind) {
            CloudArtifactKind.IMAGE -> "image"
            CloudArtifactKind.AUDIO -> "audio"
            CloudArtifactKind.VIDEO -> "video"
          }
          if (mimeType.substringBefore('/').lowercase() != expectedMimePrefix) {
            throw CloudProviderException(
              CloudProvider.GEMINI_DEVELOPER, 502, "Gemini media output MIME type does not match its artifact kind.",
            )
          }
          val encoded = part.string("data")
          val storageUri = part.string("uri") ?: part.string("gcs_uri")
          if ((encoded == null) == (storageUri == null)) {
            throw CloudProviderException(
              CloudProvider.GEMINI_DEVELOPER, 502,
              "Gemini media output must contain exactly one inline data field or Cloud Storage URI.",
            )
          }
          val delivery = if (storageUri != null) {
            if (!storageUri.startsWith("gs://") || storageUri.any(Char::isWhitespace) ||
              storageUri.contains('?') || storageUri.contains('#')
            ) {
              throw CloudProviderException(
                CloudProvider.GEMINI_DEVELOPER, 502, "Gemini returned an unsupported media URI; only gs:// references are retained.",
              )
            }
            CloudArtifactDelivery.CLOUD_STORAGE_URI
          } else {
            CloudArtifactDelivery.INLINE_BASE64
          }
          val byteLength = encoded?.let { value ->
            val padding = value.takeLastWhile { it == '=' }.length
            val base64Characters = value.dropLast(padding)
            if (value.length % 4 != 0 || padding > 2 ||
              base64Characters.any { it !in "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/" }
            ) {
              throw CloudProviderException(
                CloudProvider.GEMINI_DEVELOPER, 502, "Gemini returned a malformed inline media artifact.",
              )
            }
            (value.length.toLong() / 4L * 3L - padding).coerceAtLeast(0L)
          }
          if (byteLength == 0L) {
            throw CloudProviderException(
              CloudProvider.GEMINI_DEVELOPER, 502, "Gemini returned an empty inline media artifact.",
            )
          }
          add(
            CloudArtifactReference(
              provider = CloudProvider.GEMINI_DEVELOPER,
              kind = kind,
              providerArtifactId = handle.providerJobId + "#" + stepIndex + "#" + contentIndex,
              mimeType = mimeType,
              byteLength = byteLength,
              expiresAtEpochMillis = handle.expiresAtEpochMillis,
              providerRequestId = requestId ?: handle.providerRequestId,
              delivery = delivery,
              providerStorageUri = storageUri,
            ),
          )
        }
      }
    }
  }

  private suspend fun HttpResponse.readBodyBounded(maxBytes: Long = MAX_INTERACTION_RESPONSE_BYTES): String {
    val channel = bodyAsChannel()
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0L
    while (true) {
      val count = channel.readAvailable(buffer, 0, buffer.size)
      if (count < 0) break
      if (count == 0) continue
      total += count
      if (total > maxBytes) {
        throw CloudProviderException(
          CloudProvider.GEMINI_DEVELOPER, 413,
          "Gemini background-job response exceeded Gallery's bounded response limit.",
        )
      }
      output.write(buffer, 0, count)
    }
    return output.toByteArray().toString(Charsets.UTF_8)
  }

  private fun parseResponse(body: String): JsonObject =
    runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
      ?: throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER, 502, "Gemini Interactions returned a malformed job response.",
      )

  private fun failure(status: Int, requestId: String?, body: String): CloudProviderException {
    val message = runCatching {
      val root = Json.parseToJsonElement(body) as? JsonObject
      val error = root?.get("error") as? JsonObject
      error?.string("message")
    }.getOrNull()?.let(::sanitizeProviderMessage)
      ?: "Gemini background-job request failed (HTTP $status)."
    return CloudProviderException(
      provider = CloudProvider.GEMINI_DEVELOPER,
      statusCode = status,
      message = message,
      providerRequestId = requestId,
    )
  }

  private fun sanitizeProviderMessage(value: String): String =
    value.replace(Regex("[\\r\\n\\t]+"), " ")
      .replace(Regex("(?i)Bearer\\s+[^\\s,;]+"), "Bearer [redacted]")
      .replace(Regex("\\bAIza[A-Za-z0-9_-]{8,}\\b"), "[redacted]")
      .take(240).ifBlank { "Gemini background job failed." }

  private fun JsonObject.string(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

  private fun JsonObject.epochMillis(key: String): Long? {
    val value = string(key) ?: return null
    return try { Instant.parse(value).toEpochMilli() } catch (_: DateTimeParseException) { null }
  }

  private fun String.urlPathSegment(): String =
    java.net.URLEncoder.encode(this, Charsets.UTF_8.name()).replace("+", "%20")

  private companion object {
    const val INTERACTIONS_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/interactions"
    const val API_REVISION = "2026-05-20"
    const val REQUEST_ID_HEADER = "x-goog-request-id"
    const val MAX_INTERACTION_RESPONSE_BYTES = 64L * 1024L * 1024L
  }
}
