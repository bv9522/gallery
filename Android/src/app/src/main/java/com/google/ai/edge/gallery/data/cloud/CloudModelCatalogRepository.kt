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
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

class CloudProviderException(
  val provider: CloudProvider,
  val statusCode: Int?,
  message: String,
  retryAfterSeconds: Long? = null,
  providerRequestId: String? = null,
) : Exception(message) {
  val normalizedError: CloudProviderError =
    normalizeCloudProviderError(
      provider = provider,
      httpStatus = statusCode,
      message = message,
      retryAfterSeconds = retryAfterSeconds,
      providerRequestId = providerRequestId,
    )
}

internal fun normalizeCloudProviderError(
  provider: CloudProvider,
  httpStatus: Int?,
  message: String,
  retryAfterSeconds: Long? = null,
  providerRequestId: String? = null,
): CloudProviderError {
  val lowerMessage = message.lowercase()
  val isContentPolicyFailure =
    lowerMessage.contains("safety") ||
      lowerMessage.contains("content filter") ||
      lowerMessage.contains("content policy") ||
      lowerMessage.contains("moderation") ||
      lowerMessage.contains("blocked by policy")
  val kind = when (httpStatus) {
    401 -> CloudProviderErrorKind.AUTHENTICATION
    403 -> CloudProviderErrorKind.PERMISSION
    404 -> CloudProviderErrorKind.MODEL_UNAVAILABLE
    408 -> CloudProviderErrorKind.NETWORK
    429 -> if (lowerMessage.contains("quota") || lowerMessage.contains("credit")) {
      CloudProviderErrorKind.QUOTA_EXHAUSTED
    } else {
      CloudProviderErrorKind.RATE_LIMIT
    }
    in 500..599 -> CloudProviderErrorKind.SERVER
    else -> when {
      isContentPolicyFailure -> CloudProviderErrorKind.CONTENT_POLICY
      httpStatus == 400 || httpStatus == 422 -> CloudProviderErrorKind.INVALID_REQUEST
      lowerMessage.contains("timeout") || lowerMessage.contains("network") ->
        CloudProviderErrorKind.NETWORK
      else -> CloudProviderErrorKind.UNKNOWN
    }
  }
  return CloudProviderError(
    provider = provider,
    kind = kind,
    message = message,
    httpStatus = httpStatus,
    retryAfterSeconds = retryAfterSeconds,
    providerRequestId = providerRequestId,
  )
}

interface CloudModelCatalogSource {
  suspend fun fetchCatalog(apiKey: String): List<CloudModel>
}

@Singleton
class GeminiDeveloperCatalogSource @Inject constructor(
  private val httpClient: HttpClient,
) : CloudModelCatalogSource {
  override suspend fun fetchCatalog(apiKey: String): List<CloudModel> {
    val discovered = mutableListOf<JsonElement>()
    var pageToken: String? = null
    var pageCount = 0
    do {
      val response = httpClient.get("https://generativelanguage.googleapis.com/v1beta/models") {
        parameter("key", apiKey)
        parameter("pageSize", 100)
        pageToken?.let { parameter("pageToken", it) }
      }
      if (!response.status.isSuccess()) {
        throw CloudProviderException(
          CloudProvider.GEMINI_DEVELOPER,
          response.status.value,
          "Gemini model catalog request failed (HTTP ${response.status.value}).",
        )
      }
      val root = Json.parseToJsonElement(response.bodyAsText()) as JsonObject
      discovered += root["models"]?.jsonArray.orEmpty()
      pageToken = root.string("nextPageToken")
      pageCount++
    } while (!pageToken.isNullOrBlank() && pageCount < 10)
    if (!pageToken.isNullOrBlank()) {
      throw CloudProviderException(
        CloudProvider.GEMINI_DEVELOPER,
        null,
        "Gemini model catalog exceeded the safe pagination limit; refresh again later.",
      )
    }

    return discovered.mapNotNull { element ->
      val item = element.jsonObject
      val rawName = item.string("name") ?: return@mapNotNull null
      val id = rawName.removePrefix("models/")
      val methods = item["supportedGenerationMethods"].stringSet()
      val inputLimit = item.long("inputTokenLimit")
      val outputLimit = item.long("outputTokenLimit")
      val supportsGenerate = methods.contains("generateContent")
      CloudModel(
        provider = CloudProvider.GEMINI_DEVELOPER,
        id = id,
        displayName = item.string("displayName") ?: id,
        description = item.string("description"),
        pricing = CloudModelPricing(
          classification = PricingClass.UNKNOWN,
          notes = "Gemini's models.list response does not provide account-specific free-tier eligibility or token pricing.",
          sourceUrl = "https://ai.google.dev/gemini-api/docs/pricing",
        ),
        capabilities = CloudModelCapabilities(
          inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
          outputModalities = setOf(ModelModality.TEXT),
          streaming = if (supportsGenerate) CapabilitySupport.SUPPORTED else CapabilitySupport.UNKNOWN,
          functionCalling = if (supportsGenerate) CapabilitySupport.UNKNOWN else CapabilitySupport.UNSUPPORTED,
          contextWindowTokens = inputLimit,
          maxOutputTokens = outputLimit,
        ),
        availability = if (supportsGenerate) CloudModelAvailability.AVAILABLE else CloudModelAvailability.UNKNOWN,
      )
    }.distinctBy { it.id }
  }
}

@Singleton
class OpenRouterCatalogSource @Inject constructor(
  private val httpClient: HttpClient,
) : CloudModelCatalogSource {
  override suspend fun fetchCatalog(apiKey: String): List<CloudModel> {
    val response = httpClient.get("https://openrouter.ai/api/v1/models") {
      header(HttpHeaders.Authorization, "Bearer $apiKey")
      header("HTTP-Referer", "https://github.com/bv9522/gallery")
      header("X-Title", "Google AI Edge Gallery")
    }
    if (!response.status.isSuccess()) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER,
        response.status.value,
        "OpenRouter model catalog request failed (HTTP ${response.status.value}).",
      )
    }
    val root = Json.parseToJsonElement(response.bodyAsText()) as JsonObject
    return root["data"]?.jsonArray.orEmpty().mapNotNull { element ->
      val item = element.jsonObject
      val id = item.string("id") ?: return@mapNotNull null
      val pricingObject = item["pricing"] as? JsonObject
      val promptPrice = pricingObject?.decimal("prompt")
      val completionPrice = pricingObject?.decimal("completion")
      val priceClass = classifyOpenRouterPricing(promptPrice, completionPrice)
      val architecture = item["architecture"] as? JsonObject
      val inputModalities = architecture?.get("input_modalities").stringSet()
        .mapNotNull { modality ->
          when (modality.lowercase()) {
            "text" -> ModelModality.TEXT
            "image" -> ModelModality.IMAGE
            "audio" -> ModelModality.AUDIO
            "video" -> ModelModality.VIDEO
            else -> null
          }
        }.toSet().ifEmpty { setOf(ModelModality.TEXT) }
      val supportedParameters = item["supported_parameters"].stringSet()
      val contextLength = item.long("context_length")
      val topProvider = item["top_provider"] as? JsonObject
      CloudModel(
        provider = CloudProvider.OPENROUTER,
        id = id,
        displayName = item.string("name") ?: id,
        description = item.string("description"),
        providerAttribution = architecture?.string("provider") ?: id.substringBefore('/'),
        pricing = CloudModelPricing(
          classification = priceClass,
          inputUsdPerMillionTokens = promptPrice?.times(1_000_000.0),
          outputUsdPerMillionTokens = completionPrice?.times(1_000_000.0),
          notes = when {
            priceClass == PricingClass.UNKNOWN -> "Provider pricing metadata was incomplete."
            priceClass == PricingClass.FREE && id.endsWith(":free") ->
              "Zero-priced free variant; the provider's daily free-variant quota applies."
            priceClass == PricingClass.FREE ->
              "Zero model price. OpenRouter notes that some \$0 endpoints without the :free suffix may require a funded account."
            else -> null
          },
          sourceUrl = "https://openrouter.ai/models",
          requiresFundedAccount = if (id.endsWith(":free")) false else null,
        ),
        capabilities = CloudModelCapabilities(
          inputModalities = inputModalities,
          outputModalities = setOf(ModelModality.TEXT),
          streaming = CapabilitySupport.SUPPORTED,
          functionCalling = if ("tools" in supportedParameters || "tool_choice" in supportedParameters)
            CapabilitySupport.SUPPORTED else CapabilitySupport.UNKNOWN,
          structuredOutput = if ("response_format" in supportedParameters)
            CapabilitySupport.SUPPORTED else CapabilitySupport.UNKNOWN,
          contextWindowTokens = contextLength,
          maxOutputTokens = topProvider?.long("max_completion_tokens"),
        ),
        availability = CloudModelAvailability.AVAILABLE,
      )
    }
  }
}

@Singleton
class CloudModelCatalogRepository @Inject constructor(
  private val credentials: CloudCredentialStore,
  private val gemini: GeminiDeveloperCatalogSource,
  private val openRouter: OpenRouterCatalogSource,
) {
  suspend fun refresh(provider: CloudProvider): CloudCatalogSnapshot {
    val key = credentials.getApiKey(provider)
      ?: throw CloudProviderException(provider, null, "No API key is configured for this provider.")
    val models = when (provider) {
      CloudProvider.GEMINI_DEVELOPER -> gemini.fetchCatalog(key)
      CloudProvider.OPENROUTER -> openRouter.fetchCatalog(key)
    }
    return CloudCatalogSnapshot(
      provider = provider,
      models = models,
      fetchedAtEpochMillis = System.currentTimeMillis(),
    )
  }
}

private fun JsonObject.string(name: String): String? =
  (this[name] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.long(name: String): Long? =
  (this[name] as? JsonPrimitive)?.content?.toLongOrNull()

private fun JsonObject.decimal(name: String): Double? =
  (this[name] as? JsonPrimitive)?.content?.toDoubleOrNull()

private fun JsonElement?.stringSet(): Set<String> =
  (this as? JsonArray)?.mapNotNull {
    (it as? JsonPrimitive)?.contentOrNull
  }?.toSet().orEmpty()

/** Conservative pricing classification: missing or invalid rates are Unknown, never Free. */
internal fun classifyOpenRouterPricing(inputPrice: Double?, outputPrice: Double?): PricingClass {
  if (inputPrice == null || outputPrice == null || inputPrice < 0.0 || outputPrice < 0.0) {
    return PricingClass.UNKNOWN
  }
  return if (inputPrice == 0.0 && outputPrice == 0.0) PricingClass.FREE else PricingClass.PAID
}
