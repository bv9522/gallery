/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingCapabilities
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingItem
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingNormalization
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingProvider
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingRequest
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingResult
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingSpaceIdentity
import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingVector
import com.google.ai.edge.gallery.services.semanticretrieval.EmbedPart
import java.io.IOException

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put

const val OPENROUTER_EMBEDDING_MODELS_URL = "https://openrouter.ai/api/v1/embeddings/models"
const val OPENROUTER_EMBEDDINGS_URL = "https://openrouter.ai/api/v1/embeddings"
private const val OPENROUTER_EMBEDDING_PAGE_SIZE = 1000

data class OpenRouterEmbeddingModel(
  val id: String,
  val canonicalSlug: String?,
  val name: String,
  val description: String?,
  val contextLength: Long?,
  /** Provider-reported modalities. Gallery execution support is narrower and separately derived. */
  val providerInputModalities: Set<EmbeddingModality>,
  val promptPricePerToken: String?,
  val endpointPaths: Set<String>,
) {
  /** Modalities Gallery can submit through documented URL/text JSON parts (not local media bytes). */
  val galleryExecutableInputModalities: Set<EmbeddingModality>
    get() = providerInputModalities.intersect(
      setOf(EmbeddingModality.TEXT, EmbeddingModality.IMAGE),
    )
}

data class OpenRouterEmbeddingCatalogSnapshot(
  val retrievedAtEpochMillis: Long,
  val totalCount: Int,
  val models: List<OpenRouterEmbeddingModel>,
  val sourceUrl: String = OPENROUTER_EMBEDDING_MODELS_URL,
  val isStale: Boolean = false,
  val refreshError: String? = null,
) {
  init {
    require(totalCount >= 0)
    require(models.size == totalCount)
    require(models.map { it.id }.toSet().size == models.size)
  }
}

class OpenRouterEmbeddingCatalogException(
  val httpStatus: Int?,
  val code: String,
  message: String,
  cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Dedicated embedding catalog. It deliberately does not reuse /api/v1/models or the chat
 * Registry's provider snapshot: OpenRouter excludes embedding models from the default chat list.
 */
@Singleton
class OpenRouterEmbeddingCatalogSource @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) {
  suspend fun retrieve(): OpenRouterEmbeddingCatalogSnapshot {
    val apiKey = credentials.getApiKey(CloudProvider.OPENROUTER)
    val models = mutableListOf<OpenRouterEmbeddingModel>()
    val seenIds = mutableSetOf<String>()
    var offset = 0
    var expectedTotal: Int? = null

    while (true) {
      currentCoroutineContext().ensureActive()
      val response = try {
        httpClient.get(OPENROUTER_EMBEDDING_MODELS_URL) {
          apiKey?.let { header(HttpHeaders.Authorization, "Bearer $it") }
          parameter("limit", OPENROUTER_EMBEDDING_PAGE_SIZE)
          parameter("offset", offset)
        }
      } catch (failure: CancellationException) {
        throw failure
      } catch (failure: Throwable) {
        throw OpenRouterEmbeddingCatalogException(null, "NETWORK_ERROR",
          "OpenRouter embedding catalog retrieval failed.", failure)
      }

      if (!response.status.isSuccess()) {
        throw OpenRouterEmbeddingCatalogException(
          response.status.value,
          if (response.status.value == 401 || response.status.value == 403) "AUTHENTICATION_FAILED" else "HTTP_ERROR",
          "OpenRouter embedding catalog returned HTTP ${response.status.value}.",
        )
      }

      val root = parseObject(response.readBoundedCloudResponseText(CloudProvider.OPENROUTER), "MALFORMED_RESPONSE")
      val data = root["data"] as? JsonArray
        ?: throw OpenRouterEmbeddingCatalogException(null, "MALFORMED_RESPONSE",
          "OpenRouter embedding catalog response did not contain a data array.")
      val total = (root["total_count"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        ?: throw OpenRouterEmbeddingCatalogException(null, "INCOMPLETE_CATALOG",
          "OpenRouter embedding catalog response did not contain total_count.")
      if (total < 0 || (expectedTotal != null && expectedTotal != total)) {
        throw OpenRouterEmbeddingCatalogException(null, "INCOMPLETE_CATALOG",
          "OpenRouter embedding catalog total_count changed during pagination.")
      }
      expectedTotal = total

      data.forEach { element ->
        val model = element as? JsonObject
          ?: throw OpenRouterEmbeddingCatalogException(null, "MALFORMED_RESPONSE",
            "OpenRouter embedding catalog contained a non-object model.")
        val id = model.string("id")?.takeIf(String::isNotBlank)
          ?: throw OpenRouterEmbeddingCatalogException(null, "MALFORMED_RESPONSE",
            "OpenRouter embedding catalog contained a model without an exact ID.")
        if (!seenIds.add(id)) {
          throw OpenRouterEmbeddingCatalogException(null, "DUPLICATE_MODEL",
            "OpenRouter embedding catalog repeated model ID $id.")
        }
        models += parseEmbeddingModel(model, id)
      }

      val links = root["links"] as? JsonObject
        ?: throw OpenRouterEmbeddingCatalogException(null, "INCOMPLETE_PAGINATION",
          "OpenRouter embedding catalog response did not contain pagination links.")
      val nextElement = links["next"]
      if (nextElement == null) {
        throw OpenRouterEmbeddingCatalogException(null, "MALFORMED_RESPONSE",
          "OpenRouter embedding catalog pagination link was missing.")
      }
      val next = (nextElement as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
      if (nextElement !is kotlinx.serialization.json.JsonNull && next == null) {
        throw OpenRouterEmbeddingCatalogException(null, "MALFORMED_RESPONSE",
          "OpenRouter embedding catalog next link was malformed.")
      }
      if (next == null) {
        if (models.size != total) {
          throw OpenRouterEmbeddingCatalogException(null, "INCOMPLETE_CATALOG",
            "OpenRouter embedding catalog ended before all advertised models were retrieved.")
        }
        if (models.isEmpty() && total != 0) {
          throw OpenRouterEmbeddingCatalogException(null, "EMPTY_CATALOG",
            "OpenRouter embedding catalog returned no models.")
        }
        return OpenRouterEmbeddingCatalogSnapshot(System.currentTimeMillis(), total, models)
      }

      val nextOffset = Regex("[?&]offset=(\\d+)(?:&|$)").find(next)?.groupValues?.get(1)?.toIntOrNull()
      if (!next.startsWith("/api/v1/embeddings/models?") ||
        !next.contains("limit=$OPENROUTER_EMBEDDING_PAGE_SIZE") ||
        nextOffset != offset + data.size || data.isEmpty()
      ) {
        throw OpenRouterEmbeddingCatalogException(null, "INVALID_PAGINATION",
          "OpenRouter embedding catalog returned an unexpected or non-progressing next link.")
      }
      offset += data.size
      if (offset >= total) {
        throw OpenRouterEmbeddingCatalogException(null, "INVALID_PAGINATION",
          "OpenRouter embedding catalog advertised another page after total_count was reached.")
      }
    }
  }

  private fun parseEmbeddingModel(model: JsonObject, id: String): OpenRouterEmbeddingModel {
    val architecture = model["architecture"] as? JsonObject
    val rawInputModalities = architecture?.get("input_modalities")?.takeUnless { it == kotlinx.serialization.json.JsonNull }
      ?: model["input_modalities"]?.takeUnless { it == kotlinx.serialization.json.JsonNull }
    if (rawInputModalities != null && rawInputModalities !is JsonArray) {
      throw OpenRouterEmbeddingCatalogException(null, "INVALID_MODEL_RECORD",
        "OpenRouter embedding model $id has malformed input modality metadata.")
    }
    val modalityValues = rawInputModalities as? JsonArray
    val modalities = modalityValues.orEmpty().mapNotNull { value ->
      val raw = when (value) {
        is JsonPrimitive -> value.contentOrNull
        is JsonObject -> value.string("type")
        else -> null
      }?.lowercase()
      when (raw) {
        "text" -> EmbeddingModality.TEXT
        "image" -> EmbeddingModality.IMAGE
        "audio" -> EmbeddingModality.AUDIO
        else -> null
      }
    }.toSet()
    val rawOutputModalities = architecture?.get("output_modalities")?.takeUnless { it == kotlinx.serialization.json.JsonNull }
      ?: model["output_modalities"]?.takeUnless { it == kotlinx.serialization.json.JsonNull }
    if (rawOutputModalities != null && rawOutputModalities !is JsonArray) {
      throw OpenRouterEmbeddingCatalogException(null, "INVALID_MODEL_RECORD",
        "OpenRouter embedding model $id has malformed output modality metadata.")
    }
    val outputModalities = rawOutputModalities as? JsonArray
    val hasEmbeddingOutput = outputModalities?.any { value ->
      val raw = when (value) {
        is JsonPrimitive -> value.contentOrNull
        is JsonObject -> value.string("type")
        else -> null
      }
      raw.equals("embeddings", ignoreCase = true)
    }
    if (hasEmbeddingOutput == false) {
      throw OpenRouterEmbeddingCatalogException(null, "INVALID_MODEL_RECORD",
        "OpenRouter embedding model $id explicitly excludes embedding output.")
    }
    val rawEndpoints = model["endpoints"]?.takeUnless { it == kotlinx.serialization.json.JsonNull }
    if (rawEndpoints != null && rawEndpoints !is JsonArray) {
      throw OpenRouterEmbeddingCatalogException(null, "INVALID_MODEL_RECORD",
        "OpenRouter embedding model $id has malformed endpoint metadata.")
    }
    val endpoints = (rawEndpoints as? JsonArray)?.mapNotNull {
      (it as? JsonPrimitive)?.contentOrNull
    }?.toSet() ?: setOf("/api/v1/embeddings")
    if ("/api/v1/embeddings" !in endpoints) {
      throw OpenRouterEmbeddingCatalogException(null, "INVALID_MODEL_RECORD",
        "OpenRouter embedding model $id does not list the dedicated embeddings endpoint.")
    }
    val pricing = model["pricing"] as? JsonObject
    return OpenRouterEmbeddingModel(
      id = id,
      canonicalSlug = model.string("canonical_slug"),
      name = model.string("name")?.takeIf(String::isNotBlank) ?: id,
      description = model.string("description"),
      contextLength = (model["context_length"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull(),
      providerInputModalities = modalities,
      promptPricePerToken = pricing?.string("prompt"),
      endpointPaths = endpoints,
    )
  }
}

/**
 * Dedicated OpenRouter embedding transport. Gallery supports text and documented remote image
 * URLs. Local image bytes are intentionally not converted into URLs or uploaded by this adapter.
 */
@Singleton
class OpenRouterEmbeddingProviderFactory @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) {
  fun create(model: OpenRouterEmbeddingModel): EmbeddingProvider {
    require("/api/v1/embeddings" in model.endpointPaths) {
      "The selected OpenRouter model does not have exact dedicated embeddings endpoint evidence."
    }
    require(EmbeddingModality.TEXT in model.galleryExecutableInputModalities) {
      "The selected OpenRouter embedding model does not have verified text input support."
    }
    return OpenRouterEmbeddingProvider(httpClient, credentials, model)
  }
}

private class OpenRouterEmbeddingProvider(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
  private val model: OpenRouterEmbeddingModel,
) : EmbeddingProvider {
  private val baseSpace = EmbeddingSpaceIdentity(
    providerId = "openrouter",
    modelId = model.id,
    modelVersion = model.canonicalSlug,
    dimensions = null,
    taskType = "semantic_retrieval",
    normalization = EmbeddingNormalization.NONE,
    preprocessingVersion = "gallery-openrouter-text-and-remote-image-url-v1",
    configurationFingerprint = "openrouter-embeddings-float-default-remote-image-url-v1",
    modalityProfile = if (EmbeddingModality.IMAGE in model.galleryExecutableInputModalities) {
      "text-remote-image-url-v1"
    } else {
      "text-only-v1"
    },
  )
  @Volatile private var resolvedDimensions: Int? = null
  private val dimensionLock = Any()

  override val space: EmbeddingSpaceIdentity
    get() = baseSpace.copy(dimensions = resolvedDimensions)

  override val capabilities = EmbeddingCapabilities(
    inputModalities = model.galleryExecutableInputModalities,
    supportsMixedModalities = EmbeddingModality.IMAGE in model.galleryExecutableInputModalities,
    supportsBatchRequests = true,
    supportsLocalImageBytes = false,
    supportsRemoteImageUrls = EmbeddingModality.IMAGE in model.galleryExecutableInputModalities,
  )

  override suspend fun embed(request: EmbeddingRequest): EmbeddingResult {
    require(request.items.size in 1..MAX_CLOUD_EMBEDDING_BATCH_ITEMS) { "Gallery limits OpenRouter embedding batches to 32 items per request." }
    val apiKey = credentials.getApiKey(CloudProvider.OPENROUTER)
      ?: throw CloudProviderException(CloudProvider.OPENROUTER, 401,
        "OpenRouter API key is not configured.")
    val inputs = request.items.map { item -> item.toOpenRouterInput() }
    val body = buildJsonObject {
      put("model", model.id)
      put("input", buildJsonArray { inputs.forEach { add(it) } })
      put("encoding_format", "float")
    }
    val bodyText = body.toString()
    require(bodyText.toByteArray(Charsets.UTF_8).size.toLong() <= MAX_CLOUD_EMBEDDING_REQUEST_BYTES) { "OpenRouter embedding request exceeds Gallery's 16 MiB serialized request limit." }
    val startedAt = System.nanoTime()
    var responseBody: String? = null
    var responseRequestId: String? = null
    var attempt = 0
    while (responseBody == null) {
      attempt++
      currentCoroutineContext().ensureActive()
      val response = try {
        httpClient.post(OPENROUTER_EMBEDDINGS_URL) {
          contentType(ContentType.Application.Json)
          header(HttpHeaders.Authorization, "Bearer $apiKey")
          header("HTTP-Referer", "https://github.com/bv9522/gallery")
          header("X-Title", "Google AI Edge Gallery")
          setBody(bodyText)
        }
      } catch (failure: CancellationException) {
        throw failure
      } catch (failure: Throwable) {
        if (attempt < OPENROUTER_EMBEDDING_MAX_ATTEMPTS && failure.isRetryableOpenRouterNetworkFailure()) {
          delay(OPENROUTER_EMBEDDING_RETRY_DELAY_MILLIS)
          continue
        }
        throw CloudProviderException(
          CloudProvider.OPENROUTER,
          null,
          "OpenRouter embedding request failed before a response was received.",
          errorKindOverride = CloudProviderErrorKind.NETWORK,
          requestDurationMillis = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(0L),
        )
      }

      responseRequestId = response.headers["x-request-id"] ?: response.headers["request-id"]
      val body = try {
        response.readBoundedCloudResponseText(CloudProvider.OPENROUTER)
      } catch (failure: CancellationException) {
        throw failure
      } catch (failure: Throwable) {
        if (attempt < OPENROUTER_EMBEDDING_MAX_ATTEMPTS && failure.isRetryableOpenRouterNetworkFailure()) {
          delay(OPENROUTER_EMBEDDING_RETRY_DELAY_MILLIS)
          continue
        }
        throw CloudProviderException(
          CloudProvider.OPENROUTER,
          null,
          "OpenRouter embedding response could not be read completely.",
          errorKindOverride = CloudProviderErrorKind.NETWORK,
          providerRequestId = responseRequestId,
          requestDurationMillis = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(0L),
        )
      }
      if (!response.status.isSuccess()) {
        val rateLimit = parseOpenRouterRateLimitMetadata(response.headers, body)
        val retryableStatus = response.status.value == 429 || response.status.value in 500..599
        val retryAfter = rateLimit?.retryAfterSeconds
        val normalizedErrorKind = openRouterProviderErrorKind(
          response.status.value,
          openRouterProviderErrorMessage(body),
        )
        val retryPermitted =
          rateLimit?.shouldRetry != false &&
            normalizedErrorKind != CloudProviderErrorKind.QUOTA_EXHAUSTED &&
            (retryAfter == null || retryAfter <= OPENROUTER_EMBEDDING_MAX_RETRY_AFTER_SECONDS)
        if (attempt < OPENROUTER_EMBEDDING_MAX_ATTEMPTS && retryableStatus && retryPermitted) {
          delay((retryAfter ?: 1L).coerceIn(0L, OPENROUTER_EMBEDDING_MAX_RETRY_AFTER_SECONDS) * 1_000L)
          continue
        }
        throw CloudProviderException(
          CloudProvider.OPENROUTER,
          response.status.value,
          "OpenRouter embedding request returned HTTP ${response.status.value}.",
          retryAfterSeconds = retryAfter,
          providerRequestId = responseRequestId,
          errorKindOverride = normalizedErrorKind,
          rateLimit = rateLimit,
          requestDurationMillis = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(0L),
        )
      }
      responseBody = body
    }
    currentCoroutineContext().ensureActive()
    val duration = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(0L)
    val root = try {
      parseObject(checkNotNull(responseBody), "MALFORMED_EMBEDDING_RESPONSE")
    } catch (failure: OpenRouterEmbeddingCatalogException) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER,
        null,
        "OpenRouter embedding response was malformed.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
        providerRequestId = responseRequestId,
        requestDurationMillis = duration,
      )
    }
    val returnedModel = root.string("model")
    if (returnedModel != null && returnedModel != model.id) {
      throw CloudProviderException(CloudProvider.OPENROUTER, null,
        "OpenRouter embedding response model did not match the requested exact model ID.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
        requestDurationMillis = duration)
    }
    val data = root["data"] as? JsonArray
      ?: throw CloudProviderException(CloudProvider.OPENROUTER, null,
        "OpenRouter embedding response did not contain a data array.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
        requestDurationMillis = duration)
    if (data.size != request.items.size) {
      throw CloudProviderException(CloudProvider.OPENROUTER, null,
        "OpenRouter embedding response count did not match the request batch.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
        requestDurationMillis = duration)
    }
    val indexed = data.map { element ->
      val item = element as? JsonObject
        ?: throw CloudProviderException(CloudProvider.OPENROUTER, null,
          "OpenRouter embedding response contained a malformed item.",
          errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
          requestDurationMillis = duration)
      val index = (item["index"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        ?: throw CloudProviderException(CloudProvider.OPENROUTER, null,
          "OpenRouter embedding response item omitted its index.",
          errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
          requestDurationMillis = duration)
      val values = (item["embedding"] as? JsonArray)?.map { value ->
        (value as? JsonPrimitive)?.doubleOrNull?.toFloat()
          ?: throw CloudProviderException(CloudProvider.OPENROUTER, null,
            "OpenRouter embedding response contained a non-numeric vector value.",
            errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
            requestDurationMillis = duration)
      }?.toFloatArray() ?: throw CloudProviderException(CloudProvider.OPENROUTER, null,
        "OpenRouter embedding response omitted a vector.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
        requestDurationMillis = duration)
      index to values
    }.sortedBy { it.first }
    if (indexed.map { it.first } != request.items.indices.toList()) {
      throw CloudProviderException(CloudProvider.OPENROUTER, null,
        "OpenRouter embedding response indices were missing, duplicated, or out of range.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
        requestDurationMillis = duration)
    }
    val dimensions = indexed.first().second.size
    if (dimensions <= 0 || indexed.any { it.second.size != dimensions || it.second.any { value -> !value.isFinite() } }) {
      throw CloudProviderException(CloudProvider.OPENROUTER, null,
        "OpenRouter embedding vectors had inconsistent dimensions or non-finite values.",
        errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
        requestDurationMillis = duration)
    }
    synchronized(dimensionLock) {
      val previousDimensions = resolvedDimensions
      if (previousDimensions != null && previousDimensions != dimensions) {
        throw CloudProviderException(
          CloudProvider.OPENROUTER,
          null,
          "OpenRouter embedding model changed vector dimensions from $previousDimensions to $dimensions; a new embedding space is required.",
          errorKindOverride = CloudProviderErrorKind.INVALID_REQUEST,
          providerRequestId = responseRequestId,
          requestDurationMillis = duration,
        )
      }
      resolvedDimensions = dimensions
    }
    return EmbeddingResult(
      space = space,
      vectors = indexed.map { (index, values) -> EmbeddingVector(index, values) },
      requestDurationMillis = duration,
    )
  }

  private fun EmbeddingItem.toOpenRouterInput(): kotlinx.serialization.json.JsonElement {
    require(parts.all {
      it is EmbedPart.Text || it is EmbedPart.RemoteImageUrl
    }) {
      "OpenRouter embeddings accepts text and documented remote image URLs; local image bytes, audio, and video are not supported by this Gallery adapter."
    }
    require(parts.none { it is EmbedPart.RemoteImageUrl } ||
      EmbeddingModality.IMAGE in model.galleryExecutableInputModalities) {
      "The selected OpenRouter embedding model does not advertise image input support."
    }
    require(parts.none { it is EmbedPart.Text } ||
      EmbeddingModality.TEXT in model.galleryExecutableInputModalities) {
      "The selected OpenRouter embedding model does not advertise text input support."
    }
    val textParts = parts.filterIsInstance<EmbedPart.Text>()
    val imageParts = parts.filterIsInstance<EmbedPart.RemoteImageUrl>()
    require(textParts.all { it.text.isNotBlank() }) {
      "Embedding text input cannot be blank."
    }
    if (imageParts.isEmpty()) {
      require(textParts.isNotEmpty()) { "Embedding item must contain text or an image." }
      return JsonPrimitive(textParts.joinToString("\n") { it.text })
    }
    return buildJsonObject {
      put("content", buildJsonArray {
        textParts.forEach { part ->
          add(buildJsonObject {
            put("type", "text")
            put("text", part.text)
          })
        }
        imageParts.forEach { part ->
          add(buildJsonObject {
            put("type", "image_url")
            put("image_url", buildJsonObject { put("url", part.url) })
          })
        }
      })
    }
  }
}

private const val OPENROUTER_EMBEDDING_MAX_ATTEMPTS = 2
private const val OPENROUTER_EMBEDDING_RETRY_DELAY_MILLIS = 1_000L
private const val OPENROUTER_EMBEDDING_MAX_RETRY_AFTER_SECONDS = 60L

private fun Throwable.isRetryableOpenRouterNetworkFailure(): Boolean {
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

private fun parseObject(body: String, code: String): JsonObject = try {
  Json.parseToJsonElement(body) as? JsonObject
    ?: throw OpenRouterEmbeddingCatalogException(null, code, "Provider response was not a JSON object.")
} catch (failure: OpenRouterEmbeddingCatalogException) {
  throw failure
} catch (failure: Throwable) {
  throw OpenRouterEmbeddingCatalogException(null, code, "Provider response was not valid JSON.", failure)
}

private fun JsonObject.string(name: String): String? =
  (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
