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

import java.util.Locale

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

const val OPENROUTER_IMAGE_MODELS_URL = "https://openrouter.ai/api/v1/images/models"
const val OPENROUTER_IMAGES_URL = "https://openrouter.ai/api/v1/images"
const val OPENROUTER_IMAGE_CATALOG_MAX_AGE_MILLIS = 7L * 24L * 60L * 60L * 1000L

private const val OPENROUTER_IMAGE_CATALOG_MAX_BYTES = 4L * 1024L * 1024L
private const val OPENROUTER_IMAGE_ENDPOINT_MAX_BYTES = 2L * 1024L * 1024L
private const val OPENROUTER_IMAGE_ENDPOINT_CONCURRENCY = 4

data class OpenRouterImageCatalogSnapshot(
  val retrievedAtEpochMillis: Long,
  val totalCount: Int,
  val models: List<OpenRouterImageModel>,
  val sourceUrl: String = OPENROUTER_IMAGE_MODELS_URL,
  val isStale: Boolean = false,
  val refreshError: String? = null,
)

data class OpenRouterImageModel(
  val id: String,
  val name: String,
  val description: String?,
  val inputModalities: Set<ModelModality>,
  val outputModalities: Set<ModelModality>,
  val supportedParameters: Set<String>,
  val maxReferenceImages: Int,
  val endpointPath: String?,
  val providerEndpoints: List<OpenRouterImageProviderEndpoint> = emptyList(),
  val endpointFetchError: String? = null,
)

data class OpenRouterImageInputConstraints(
  val formats: Set<String> = emptySet(),
  val maxContentSizeBytes: Long? = null,
  val maxTotalContentSizeBytes: Long? = null,
  val minSideLength: Int? = null,
  val maxSideLength: Int? = null,
  val maxPixels: Long? = null,
)

data class OpenRouterImageProviderEndpoint(
  val providerName: String,
  val providerSlug: String,
  /** Provider routing tag; null means OpenRouter cannot pin this endpoint for Gallery. */
  val providerTag: String? = null,
  val inputModalities: Set<ModelModality>,
  val outputModalities: Set<ModelModality>,
  val supportedParameters: Set<String>,
  val maxReferenceImages: Int,
  val supportsStreaming: Boolean,
  val prices: List<OpenRouterImagePrice>,
  /** Endpoint contract: edit transforms supplied references; reference only guides generation. */
  val inputImageRole: String? = null,
  val minReferenceImages: Int = 0,
  val imageInputConstraints: OpenRouterImageInputConstraints = OpenRouterImageInputConstraints(),
)

data class OpenRouterImagePrice(
  val billable: String,
  val unit: String,
  val costUsd: Double,
)

/**
 * OpenRouter exposes a dedicated Images API catalog. Its top-level records are a model-level
 * superset; Gallery fetches each model's endpoint record before treating any provider route as
 * executable evidence. Endpoint-detail failures are retained per model and fail closed.
 */
@Singleton
class OpenRouterImageCatalogSource @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) {
  suspend fun retrieve(): OpenRouterImageCatalogSnapshot {
    val apiKey = credentials.getApiKey(CloudProvider.OPENROUTER)
      ?: throw CloudProviderException(
        CloudProvider.OPENROUTER, 401, "OpenRouter API key is not configured.",
      )
    val response = httpClient.get(OPENROUTER_IMAGE_MODELS_URL) {
      header(HttpHeaders.Authorization, "Bearer $apiKey")
      header("HTTP-Referer", "https://github.com/bv9522/gallery")
      header("X-Title", "Google AI Edge Gallery")
    }
    val body = response.readCloudBodyBounded(
      CloudProvider.OPENROUTER,
      maxBytes = OPENROUTER_IMAGE_CATALOG_MAX_BYTES,
    )
    if (!response.status.isSuccess()) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER,
        response.status.value,
        "OpenRouter Images API model catalog request failed.",
      )
    }
    val root = parseObject(body, "OpenRouter Images API catalog")
    val data = root["data"] as? JsonArray
      ?: throw CloudProviderException(
        CloudProvider.OPENROUTER, null,
        "OpenRouter Images API catalog response did not contain a data array.",
      )
    val parsed = data.map { element ->
      val item = element as? JsonObject
        ?: throw CloudProviderException(
          CloudProvider.OPENROUTER, null,
          "OpenRouter Images API catalog contained a malformed model record.",
        )
      parseModel(item)
    }
    if (parsed.map { it.id }.toSet().size != parsed.size) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER, null,
        "OpenRouter Images API catalog repeated an exact model ID.",
      )
    }
    if (parsed.isEmpty()) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER, null,
        "OpenRouter Images API catalog returned no models.",
      )
    }

    val semaphore = Semaphore(OPENROUTER_IMAGE_ENDPOINT_CONCURRENCY)
    val detailed = coroutineScope {
      parsed.map { model ->
        async {
          semaphore.withPermit {
            try {
              fetchProviderEndpoints(apiKey, model)
            } catch (cancelled: CancellationException) {
              throw cancelled
            } catch (error: Exception) {
              model.copy(
                endpointFetchError = error.message
                  ?: "Could not retrieve exact provider endpoint records for this image model.",
              )
            }
          }
        }
      }.awaitAll()
    }
    if (detailed.none { it.providerEndpoints.isNotEmpty() }) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER, null,
        "OpenRouter listed image models, but Gallery could not verify any provider endpoint records.",
      )
    }
    return OpenRouterImageCatalogSnapshot(
      retrievedAtEpochMillis = System.currentTimeMillis(),
      totalCount = detailed.size,
      models = detailed,
    )
  }

  private suspend fun fetchProviderEndpoints(
    apiKey: String,
    model: OpenRouterImageModel,
  ): OpenRouterImageModel {
    val path = model.endpointPath ?: return model.copy(
      endpointFetchError = "The Images API catalog did not provide a valid per-model endpoint URL.",
    )
    val response = httpClient.get("https://openrouter.ai$path") {
      header(HttpHeaders.Authorization, "Bearer $apiKey")
      header("HTTP-Referer", "https://github.com/bv9522/gallery")
      header("X-Title", "Google AI Edge Gallery")
    }
    val body = response.readCloudBodyBounded(
      CloudProvider.OPENROUTER,
      maxBytes = OPENROUTER_IMAGE_ENDPOINT_MAX_BYTES,
    )
    if (!response.status.isSuccess()) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER,
        response.status.value,
        "OpenRouter provider endpoint details failed for " + model.id + ".",
      )
    }
    val root = parseObject(body, "OpenRouter image endpoint details")
    if (root.stringValue("id") != model.id) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER, null,
        "OpenRouter endpoint details did not match the exact image model ID.",
      )
    }
    val endpoints = root["endpoints"] as? JsonArray
      ?: throw CloudProviderException(
        CloudProvider.OPENROUTER, null,
        "OpenRouter image endpoint details did not contain an endpoints array.",
      )
    val parsed = endpoints.mapNotNull { element ->
      (element as? JsonObject)?.let(::parseProviderEndpoint)
    }
    if (parsed.isEmpty()) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER, null,
        "OpenRouter image model " + model.id + " has no usable provider endpoint records.",
      )
    }
    return model.copy(providerEndpoints = parsed, endpointFetchError = null)
  }

  private fun parseModel(item: JsonObject): OpenRouterImageModel {
    val id = item.stringValue("id").takeIf(String::isNotBlank)
      ?: throw CloudProviderException(
        CloudProvider.OPENROUTER, null,
        "OpenRouter Images API catalog contained a model without an exact ID.",
      )
    val architecture = item["architecture"] as? JsonObject
    val rawInputs = architecture?.get("input_modalities") ?: item["input_modalities"]
    val rawOutputs = architecture?.get("output_modalities") ?: item["output_modalities"]
    val rawEndpoint = item.stringValue("endpoints")
    val endpointPath = normalizeEndpointPath(rawEndpoint, id)
    return OpenRouterImageModel(
      id = id,
      name = item.stringValue("name").ifBlank { id },
      description = item.stringValueOrNull("description"),
      inputModalities = parseModalities(rawInputs),
      outputModalities = parseModalities(rawOutputs),
      supportedParameters = parseSupportedParameters(item["supported_parameters"]),
      maxReferenceImages = parseMaxReferenceImages(rawInputs),
      endpointPath = endpointPath,
      endpointFetchError = if (endpointPath == null) {
        "The Images API catalog endpoint URL did not match the exact model ID."
      } else null,
    )
  }

  private fun parseProviderEndpoint(item: JsonObject): OpenRouterImageProviderEndpoint? {
    val slug = item.stringValue("provider_slug").ifBlank {
      item.stringValue("slug")
    }.takeIf(String::isNotBlank) ?: return null
    val name = item.stringValue("provider_name").ifBlank {
      item.stringValue("name")
    }.ifBlank { slug }
    return OpenRouterImageProviderEndpoint(
      providerName = name,
      providerSlug = slug,
      providerTag = item.stringValue("provider_tag").takeIf(String::isNotBlank),
      inputModalities = parseModalities(item["input_modalities"]),
      outputModalities = parseModalities(item["output_modalities"]),
      supportedParameters = parseSupportedParameters(item["supported_parameters"]),
      maxReferenceImages = parseMaxReferenceImages(item["input_modalities"]),
      supportsStreaming = item.booleanValue("supports_streaming") ?: false,
      prices = parsePrices(item["pricing"]),
      inputImageRole = item.stringValue("input_image_role")
        .lowercase(Locale.ROOT).takeIf(String::isNotBlank),
      minReferenceImages = parseMinReferenceImages(item["input_modalities"]),
      imageInputConstraints = parseImageInputConstraints(item["input_modalities"]),
    )
  }
}

private fun parseImageInputConstraints(element: JsonElement?): OpenRouterImageInputConstraints {
  val array = element as? JsonArray ?: return OpenRouterImageInputConstraints()
  val image = array.filterIsInstance<JsonObject>().firstOrNull {
    it.stringValue("type").equals("image", ignoreCase = true)
  } ?: return OpenRouterImageInputConstraints()
  val supported = image["supported_inputs"] as? JsonObject ?: return OpenRouterImageInputConstraints()
  fun longValue(key: String): Long? =
    (supported[key] as? JsonPrimitive)?.content?.toLongOrNull()?.takeIf { it > 0L }
  val side = supported["side_length"] as? JsonObject
  fun sideValue(key: String): Int? =
    (side?.get(key) as? JsonPrimitive)?.content?.toIntOrNull()?.takeIf { it > 0 }
  val formats = (supported["formats"] as? JsonArray).orEmpty()
    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.lowercase(Locale.ROOT) }
    .toSet()
  return OpenRouterImageInputConstraints(
    formats = formats,
    maxContentSizeBytes = longValue("max_content_size_bytes"),
    maxTotalContentSizeBytes = longValue("max_total_content_size_bytes"),
    minSideLength = sideValue("min"),
    maxSideLength = sideValue("max"),
    maxPixels = longValue("max_pixels"),
  )
}

private fun normalizeEndpointPath(raw: String, modelId: String): String? {
  val path = when {
    raw.startsWith("https://openrouter.ai/") -> raw.removePrefix("https://openrouter.ai")
    raw.startsWith("/") -> raw
    else -> return null
  }
  val expected = "/api/v1/images/models/" + modelId + "/endpoints"
  return path.takeIf { it == expected && '?' !in it && '#' !in it }
}

private fun parseObject(body: String, label: String): JsonObject =
  try {
    Json.parseToJsonElement(body) as? JsonObject
      ?: throw IllegalArgumentException("$label response must be a JSON object.")
  } catch (error: Exception) {
    throw CloudProviderException(
      CloudProvider.OPENROUTER, null,
      "$label response was malformed JSON.",
    )
  }

private fun parseModalities(element: JsonElement?): Set<ModelModality> {
  val array = element as? JsonArray ?: return emptySet()
  return array.mapNotNull { value ->
    val type = when (value) {
      is JsonPrimitive -> value.contentOrNull
      is JsonObject -> value.stringValue("type")
      else -> null
    }?.lowercase()
    when (type) {
      "text" -> ModelModality.TEXT
      "image" -> ModelModality.IMAGE
      "audio" -> ModelModality.AUDIO
      "video" -> ModelModality.VIDEO
      "file" -> ModelModality.FILE
      "embeddings" -> ModelModality.EMBEDDING
      else -> null
    }
  }.toSet()
}

private fun parseSupportedParameters(element: JsonElement?): Set<String> = when (element) {
  is JsonArray -> element.mapNotNull {
    (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
  }.toSet()
  is JsonObject -> element.keys
  else -> emptySet()
}

private fun imageReferenceLimits(element: JsonElement?): Pair<Int, Int> {
  val array = element as? JsonArray ?: return 0 to 0
  val image = array.filterIsInstance<JsonObject>().firstOrNull {
    it.stringValue("type").equals("image", ignoreCase = true)
  } ?: return 0 to 0
  val supportedInputs = image["supported_inputs"] as? JsonObject ?: return 0 to 0
  val references = supportedInputs["references"] as? JsonObject ?: return 0 to 0
  val minimum = references.intValue("min")?.coerceAtLeast(0) ?: 0
  val maximum = references.intValue("max")?.coerceAtLeast(0) ?: 0
  return minimum to maximum
}

private fun parseMinReferenceImages(element: JsonElement?): Int =
  imageReferenceLimits(element).first

private fun parseMaxReferenceImages(element: JsonElement?): Int =
  imageReferenceLimits(element).second

private fun parsePrices(element: JsonElement?): List<OpenRouterImagePrice> {
  val entries = when (element) {
    is JsonArray -> element.mapNotNull { it as? JsonObject }
    is JsonObject -> element.mapNotNull { (billable, value) ->
      val item = value as? JsonObject ?: return@mapNotNull null
      buildMap<String, JsonElement> {
        putAll(item)
        put("billable", JsonPrimitive(billable))
      }.let(::JsonObject)
    }
    else -> emptyList()
  }
  return entries.mapNotNull { item ->
    val billable = item.stringValue("billable")
    val unit = item.stringValue("unit")
    val cost = item.doubleValue("cost_usd") ?: return@mapNotNull null
    if (billable.isBlank() || unit.isBlank() || !cost.isFinite() || cost < 0.0) {
      null
    } else {
      OpenRouterImagePrice(billable, unit, cost)
    }
  }
}

private fun JsonObject.stringValue(key: String): String =
  (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()

private fun JsonObject.stringValueOrNull(key: String): String? =
  (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonObject.intValue(key: String): Int? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

private fun JsonObject.doubleValue(key: String): Double? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()

private fun JsonObject.booleanValue(key: String): Boolean? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
