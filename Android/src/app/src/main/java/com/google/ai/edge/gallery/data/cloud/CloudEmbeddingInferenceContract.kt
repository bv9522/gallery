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
import java.net.URI
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Provider-neutral input parts for native embedding endpoints.
 *
 * This is deliberately separate from CloudChatMessage: embedding requests are not conversations,
 * do not stream assistant prose, and return vectors rather than chat completions.
 */
sealed interface CloudEmbeddingInputPart {
  data class Text(val text: String) : CloudEmbeddingInputPart {
    init {
      require(text.isNotBlank()) { "Embedding text input must not be blank." }
    }
  }

  data class RemoteImage(val httpsUrl: String) : CloudEmbeddingInputPart {
    init {
      val uri = runCatching { URI(httpsUrl) }.getOrNull()
      require(
        httpsUrl.length <= 8_192 &&
          uri?.scheme.equals("https", ignoreCase = true) &&
          !uri?.host.isNullOrBlank() &&
          uri?.userInfo == null,
      ) {
        "OpenRouter remote image embedding requires a valid HTTPS URL without embedded credentials."
      }
    }
  }

  data class InlineMedia(
    val mimeType: String,
    val bytes: ByteArray,
  ) : CloudEmbeddingInputPart {
    init {
      require(mimeType.isNotBlank()) { "Embedding media MIME type must not be blank." }
      require(bytes.isNotEmpty()) { "Embedding media input must not be empty." }
      require(
        mimeType.startsWith("image/", ignoreCase = true) ||
          mimeType.startsWith("audio/", ignoreCase = true) ||
          mimeType.startsWith("video/", ignoreCase = true) ||
          mimeType.equals("application/pdf", ignoreCase = true),
      ) { "Embedding media must be an image, audio, video, or PDF input." }
    }
  }
}

/** A single native embedding operation. Multiple parts form one provider input/content object. */
data class CloudEmbeddingRequest(
  val model: CloudModel,
  val parts: List<CloudEmbeddingInputPart>,
  val semanticOperationId: String = "text-embedding",
  val routeId: String? = null,
  val outputDimensionality: Int? = null,
  /** Provider-native task hint; never translated between providers without explicit evidence. */
  val providerTaskType: String? = null,
  val providerTitle: String? = null,
  val paidOrUnknownAcknowledged: Boolean = false,
  val paidUsageEnabled: Boolean = model.paidUsageEnabled,
  val accountEntitlement: CloudAccountEntitlementSnapshot? = model.selectedAccountEntitlement,
) {
  init {
    require(parts.isNotEmpty()) { "Embedding request must contain at least one input part." }
    require(semanticOperationId in CLOUD_EMBEDDING_OPERATION_IDS) {
      "Semantic operation '$semanticOperationId' is not an embedding catalogue operation."
    }
    require(routeId == null || routeId.isNotBlank()) { "Embedding route ID must not be blank." }
    require(outputDimensionality == null || outputDimensionality > 0) {
      "Embedding output dimensionality must be positive."
    }
    require(providerTaskType == null || providerTaskType.isNotBlank())
    require(providerTitle == null || providerTitle.isNotBlank())
  }
}

/** Stable semantic operations supported by the embedding transport contract. */
val CLOUD_EMBEDDING_OPERATION_IDS: Set<String> = setOf(
  "text-embedding",
  "image-embedding",
  "audio-embedding",
  "video-embedding",
  "document-embedding",
)

/** Provider-neutral output; every returned vector is validated by CloudEmbeddingArtifact. */
data class CloudEmbeddingResult(
  val embeddings: List<CloudEmbeddingArtifact>,
  val usage: CloudTokenUsage = CloudTokenUsage(),
  val providerRequestId: String? = null,
) {
  init {
    require(embeddings.isNotEmpty()) { "Embedding provider returned no vectors." }
  }
}

/** Dedicated non-chat inference boundary for provider-native embedding APIs. */
interface CloudEmbeddingInferenceSource {
  suspend fun embed(request: CloudEmbeddingRequest): CloudEmbeddingResult

  /** Retry only transient failures; cancellation and invalid/permission requests are never retried. */
  suspend fun embedWithBoundedRetry(
    request: CloudEmbeddingRequest,
    maxAttempts: Int = 2,
  ): CloudEmbeddingResult {
    require(maxAttempts in 1..3) { "Cloud embedding retry attempts must be between 1 and 3." }
    var attempt = 0
    while (true) {
      attempt++
      try {
        return embed(request)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        val retryable = when (failure) {
          is CloudProviderException -> failure.normalizedError.kind in setOf(
            CloudProviderErrorKind.NETWORK,
            CloudProviderErrorKind.RATE_LIMIT,
            CloudProviderErrorKind.SERVER,
          )
          else -> {
            var cause: Throwable? = failure
            var transientTransportFailure = false
            while (cause != null) {
              if (cause is IOException || cause.javaClass.simpleName in setOf(
                  "ConnectTimeoutException",
                  "HttpRequestTimeoutException",
                  "SocketTimeoutException",
                )
              ) {
                transientTransportFailure = true
                break
              }
              cause = cause.cause
            }
            transientTransportFailure
          }
        }
        if (!retryable || attempt >= maxAttempts) throw failure
        val retryAfterSeconds = (failure as? CloudProviderException)
          ?.normalizedError?.retryAfterSeconds
        val waitMillis = retryAfterSeconds
          ?.coerceIn(0L, 60L)
          ?.times(1_000L)
          ?: 1_000L
        delay(waitMillis)
      }
    }
  }
}

/** Pure provider protocol functions are kept separate from HTTP and account/consent policy. */
internal object CloudEmbeddingProviderProtocol {
  fun openRouterRequest(request: CloudEmbeddingRequest): JsonObject {
    require(request.model.provider == CloudProvider.OPENROUTER)
    require(request.providerTaskType == null && request.providerTitle == null) {
      "OpenRouter input_type/title options require exact-model parameter evidence and are not yet enabled."
    }
    require(request.semanticOperationId in setOf("text-embedding", "image-embedding")) {
      "OpenRouter's current embedding adapter supports only verified text/image operation families."
    }
    require(request.parts.all { it is CloudEmbeddingInputPart.Text || it is CloudEmbeddingInputPart.RemoteImage }) {
      "OpenRouter's documented embedding adapter currently accepts text and remote image URLs only; inline media transport is not implemented."
    }
    if (request.semanticOperationId == "image-embedding") {
      require(request.parts.any { it is CloudEmbeddingInputPart.RemoteImage }) {
        "Image embedding requires at least one HTTPS remote image URL."
      }
    } else {
      require(request.parts.all { it is CloudEmbeddingInputPart.Text }) {
        "Text embedding accepts text parts only; use the image-embedding operation for image inputs."
      }
    }
    return buildJsonObject {
      put("model", request.model.id)
      put("encoding_format", "float")
      putJsonArray("input") {
        if (request.parts.all { it is CloudEmbeddingInputPart.Text }) {
          // OpenAI-compatible text batching uses an array of strings.
          request.parts.forEach { part ->
            add(kotlinx.serialization.json.JsonPrimitive((part as CloudEmbeddingInputPart.Text).text))
          }
        } else {
          // Multimodal requests use one input object containing ordered content blocks.
          add(buildJsonObject {
            putJsonArray("content") {
              request.parts.forEach { part ->
                when (part) {
                  is CloudEmbeddingInputPart.Text -> add(buildJsonObject {
                    put("type", "text")
                    put("text", part.text)
                  })
                  is CloudEmbeddingInputPart.RemoteImage -> add(buildJsonObject {
                    put("type", "image_url")
                    putJsonObject("image_url") { put("url", part.httpsUrl) }
                  })
                  is CloudEmbeddingInputPart.InlineMedia -> error("OpenRouter inline media embedding is not implemented.")
                }
              }
            }
          })
        }
      }
      request.outputDimensionality?.let { put("dimensions", it) }
    }
  }

  fun geminiRequest(request: CloudEmbeddingRequest): JsonObject {
    require(request.model.provider == CloudProvider.GEMINI_DEVELOPER)
    when (request.semanticOperationId) {
      "text-embedding" -> require(request.parts.all { it is CloudEmbeddingInputPart.Text }) {
        "Text embedding accepts text parts only."
      }
      "image-embedding" -> require(request.parts.any {
        it is CloudEmbeddingInputPart.InlineMedia && it.mimeType.startsWith("image/", ignoreCase = true)
      }) {
        "Image embedding requires at least one image input."
      }
      "audio-embedding" -> require(request.parts.any { it is CloudEmbeddingInputPart.InlineMedia && it.mimeType.startsWith("audio/", ignoreCase = true) }) {
        "Audio embedding requires at least one audio input."
      }
      "video-embedding" -> require(request.parts.any { it is CloudEmbeddingInputPart.InlineMedia && it.mimeType.startsWith("video/", ignoreCase = true) }) {
        "Video embedding requires at least one video input."
      }
      "document-embedding" -> require(request.parts.any { it is CloudEmbeddingInputPart.InlineMedia && it.mimeType.equals("application/pdf", ignoreCase = true) }) {
        "Document embedding requires at least one PDF input."
      }
    }
    if (request.providerTaskType != null || request.providerTitle != null) {
      require(request.model.id.substringAfterLast('/') == "gemini-embedding-001") {
        "Gemini taskType/title options are supported only by gemini-embedding-001; Gemini Embedding 2 uses task instructions in the input."
      }
    }
    return buildJsonObject {
      putJsonObject("content") {
        putJsonArray("parts") {
          request.parts.forEach { part ->
            when (part) {
              is CloudEmbeddingInputPart.Text -> add(buildJsonObject { put("text", part.text) })
              is CloudEmbeddingInputPart.InlineMedia -> add(buildJsonObject {
                putJsonObject("inlineData") {
                  put("mimeType", part.mimeType)
                  put("data", Base64.getEncoder().encodeToString(part.bytes))
                }
              })
              is CloudEmbeddingInputPart.RemoteImage -> error("Gemini embedding requests require inline media bytes, not remote image URLs.")
            }
          }
        }
      }
      request.providerTaskType?.let { put("taskType", it) }
      request.providerTitle?.let { put("title", it) }
      request.outputDimensionality?.let { put("outputDimensionality", it) }
    }
  }

  fun parseOpenRouterResponse(
    body: String,
    requestedModelId: String,
  ): CloudEmbeddingResult {
    val root = Json.parseToJsonElement(body) as? JsonObject
      ?: error("OpenRouter embedding response must be a JSON object.")
    val data = root["data"] as? JsonArray
      ?: error("OpenRouter embedding response is missing data.")
    val indexedItems = data.mapIndexed { position, item ->
      val record = item as? JsonObject
        ?: error("OpenRouter embedding item must be a JSON object.")
      val index = (record["index"] as? kotlinx.serialization.json.JsonPrimitive)
        ?.content?.toIntOrNull() ?: position
      index to record
    }
    require(indexedItems.map { it.first }.distinct().size == indexedItems.size) {
      "OpenRouter returned duplicate embedding indexes."
    }
    val vectors = indexedItems.sortedBy { it.first }.map { (_, record) ->
      val embedding = record["embedding"] as? JsonArray
        ?: error("OpenRouter embedding item is missing its vector.")
      CloudEmbeddingArtifact(
        values = embedding.map { value ->
          value.toString().trim('"').toDoubleOrNull()
            ?: error("OpenRouter returned a non-numeric embedding value.")
        },
        modelId = root.stringValue("model") ?: requestedModelId,
      )
    }
    val usage = (root["usage"] as? JsonObject)
    return CloudEmbeddingResult(
      embeddings = vectors,
      usage = CloudTokenUsage(
        inputTokens = usage?.longValue("prompt_tokens"),
        totalTokens = usage?.longValue("total_tokens"),
      ),
    )
  }

  fun parseGeminiResponse(
    body: String,
    requestedModelId: String,
  ): CloudEmbeddingResult {
    val root = Json.parseToJsonElement(body) as? JsonObject
      ?: error("Gemini embedding response must be a JSON object.")
    // embedContent returns one 'embedding'; batchEmbedContents returns 'embeddings'.
    val vectorElements = when (val singular = root["embedding"]) {
      is JsonObject -> listOf(singular)
      else -> (root["embeddings"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    }
    require(vectorElements.isNotEmpty()) { "Gemini embedding response contains no vectors." }
    val vectors = vectorElements.map { vector ->
      val values = vector["values"] as? JsonArray
        ?: error("Gemini embedding vector is missing values.")
      CloudEmbeddingArtifact(
        values = values.map { value ->
          value.toString().trim('"').toDoubleOrNull()
            ?: error("Gemini returned a non-numeric embedding value.")
        },
        modelId = requestedModelId,
      )
    }
    val metadata = root["usageMetadata"] as? JsonObject
    return CloudEmbeddingResult(
      embeddings = vectors,
      usage = CloudTokenUsage(inputTokens = metadata?.longValue("promptTokenCount")),
    )
  }

  private fun JsonObject.stringValue(name: String): String? =
    (this[name] as? kotlinx.serialization.json.JsonPrimitive)?.content

  private fun JsonObject.longValue(name: String): Long? =
    (this[name] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
}
