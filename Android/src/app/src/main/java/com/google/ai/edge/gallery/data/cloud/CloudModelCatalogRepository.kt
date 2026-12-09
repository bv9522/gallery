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
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** Provider adapter contract for retrieving a normalized model catalog. */
interface CloudModelCatalogSource {
  suspend fun fetchCatalog(apiKey: String): List<CloudModel>
}

class GeminiDeveloperCatalogSource @Inject constructor(
  private val httpClient: HttpClient,
) : CloudModelCatalogSource {
  override suspend fun fetchCatalog(apiKey: String): List<CloudModel> {
    val discovered = mutableListOf<JsonElement>()
    var pageToken: String? = null
    var pageCount = 0
    do {
      val response = httpClient.get("https://generativelanguage.googleapis.com/v1beta/models") {
        header("x-goog-api-key", apiKey)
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
          // Gemini models.list reports methods and limits but not multimodal/function-calling
          // features. Use a bounded set of officially documented stable model profiles; leave
          // unknown/future model IDs unknown rather than inferring by family name.
          inputModalities = geminiInputModalities(id),
          // models.list does not report output modalities; maintain only explicit documented IDs.
          outputModalities = geminiOutputModalities(id),
          streaming = geminiStreamingSupport(methods),
          functionCalling = geminiFunctionCallingSupport(id),
          structuredOutput = geminiStructuredOutputSupport(id),
          thinkingLevels = geminiThinkingLevels(id),
          contextWindowTokens = inputLimit,
          maxOutputTokens = outputLimit,
        ),
        availability = geminiChatAvailability(methods),
        supportedGenerationMethods = methods,
        family = geminiModelFamily(id),
        modelSeries = geminiModelSeries(id),
        modelType = geminiModelType(id),
        chatCompatibility = geminiChatCompatibility(id, methods),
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
      val inputModalities = parseCloudModelModalities(
        architecture?.get("input_modalities").stringSet()
      )
      val outputModalities = parseCloudModelModalities(
        architecture?.get("output_modalities").stringSet()
      )
      val reportedSupportedParameters = item["supported_parameters"] as? JsonArray
      val supportedParameters = reportedSupportedParameters.stringSet()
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
          outputModalities = outputModalities,
          streaming = CapabilitySupport.SUPPORTED,
          // A reported tool_choice parameter does not guarantee that the model accepts tool
          // declarations. Require the explicit `tools` capability for function calling.
          functionCalling = when {
            "tools" in supportedParameters -> CapabilitySupport.SUPPORTED
            reportedSupportedParameters != null -> CapabilitySupport.UNSUPPORTED
            else -> CapabilitySupport.UNKNOWN
          },
          structuredOutput = when {
            "response_format" in supportedParameters || "structured_outputs" in supportedParameters ->
              CapabilitySupport.SUPPORTED
            reportedSupportedParameters != null -> CapabilitySupport.UNSUPPORTED
            else -> CapabilitySupport.UNKNOWN
          },
          contextWindowTokens = contextLength,
          maxOutputTokens = topProvider?.long("max_completion_tokens"),
        ),
        availability = openRouterChatAvailability(inputModalities, outputModalities),
        modelSeries = openRouterModelSeries(id),
        modelType = openRouterModelType(id, inputModalities, outputModalities),
        chatCompatibility = openRouterChatCompatibility(inputModalities, outputModalities),
      )
    }
  }
}

@Singleton
class CloudModelCatalogRepository @Inject constructor(
  private val credentials: CloudCredentialStore,
  private val gemini: GeminiDeveloperCatalogSource,
  private val openRouter: OpenRouterCatalogSource,
  private val dataStoreRepository: com.google.ai.edge.gallery.data.DataStoreRepository,
) {
  suspend fun refresh(provider: CloudProvider): CloudCatalogSnapshot {
    val key = credentials.getApiKey(provider)
      ?: throw CloudProviderException(provider, null, "No API key is configured for this provider.")
    val models = when (provider) {
      CloudProvider.GEMINI_DEVELOPER -> gemini.fetchCatalog(key)
      CloudProvider.OPENROUTER -> openRouter.fetchCatalog(key)
    }
    // A key may be removed or rotated while the network request is in flight. Never allow
    // a response authenticated with an obsolete key to repopulate the persisted catalog.
    if (!isCloudCatalogCredentialCurrent(key, credentials.getApiKey(provider))) {
      throw CloudProviderException(provider, null, "API key changed during catalog refresh; response discarded.")
    }
    // The ViewModel cancels refresh jobs when credentials change. Check cancellation at the
    // persistence boundary too, so a completed network response cannot repopulate a cleared cache.
    currentCoroutineContext().ensureActive()
    val snapshot = CloudCatalogSnapshot(
      provider = provider,
      models = models,
      fetchedAtEpochMillis = System.currentTimeMillis(),
    )
    dataStoreRepository.saveCloudCatalogSnapshot(provider.name, snapshot.toCacheJson())
    return snapshot
  }

  /** Returns the last successful snapshot as stale; cached data is never presented as live. */
  suspend fun readCached(provider: CloudProvider): CloudCatalogSnapshot? {
    val cached = dataStoreRepository.readCloudCatalogSnapshot(provider.name) ?: return null
    return runCatching { cached.toCloudCatalogSnapshot(provider) }.getOrNull()
  }

  suspend fun clearCached(provider: CloudProvider) {
    dataStoreRepository.clearCloudCatalogSnapshot(provider.name)
  }
}

private fun CloudCatalogSnapshot.toCacheJson(): String {
  val root = JSONObject().put("fetchedAtEpochMillis", fetchedAtEpochMillis)
  val modelsJson = JSONArray()
  models.forEach { model ->
    val pricing = JSONObject()
      .put("classification", model.pricing.classification.name)
      .put("inputUsdPerMillionTokens", model.pricing.inputUsdPerMillionTokens ?: JSONObject.NULL)
      .put("outputUsdPerMillionTokens", model.pricing.outputUsdPerMillionTokens ?: JSONObject.NULL)
      .put("notes", model.pricing.notes ?: JSONObject.NULL)
      .put("sourceUrl", model.pricing.sourceUrl ?: JSONObject.NULL)
      .put("requiresFundedAccount", model.pricing.requiresFundedAccount ?: JSONObject.NULL)
    val capabilities = JSONObject()
      .put("inputModalities", JSONArray(model.capabilities.inputModalities.map { it.name }))
      .put("outputModalities", JSONArray(model.capabilities.outputModalities.map { it.name }))
      .put("streaming", model.capabilities.streaming.name)
      .put("functionCalling", model.capabilities.functionCalling.name)
      .put("structuredOutput", model.capabilities.structuredOutput.name)
      .put("thinkingLevels", JSONArray(model.capabilities.thinkingLevels.map { it.name }.sorted()))
      .put("contextWindowTokens", model.capabilities.contextWindowTokens ?: JSONObject.NULL)
      .put("maxOutputTokens", model.capabilities.maxOutputTokens ?: JSONObject.NULL)
    modelsJson.put(JSONObject()
      .put("id", model.id)
      .put("displayName", model.displayName)
      .put("description", model.description ?: JSONObject.NULL)
      .put("providerAttribution", model.providerAttribution ?: JSONObject.NULL)
      .put("pricing", pricing)
      .put("capabilities", capabilities)
      .put("availability", model.availability.name)
      .put("supportedGenerationMethods", JSONArray(model.supportedGenerationMethods.sorted()))
      .put("family", model.family ?: JSONObject.NULL)
      .put("modelSeries", model.modelSeries ?: JSONObject.NULL)
      .put("modelType", model.modelType.name)
      .put("chatCompatibility", model.chatCompatibility.name))
  }
  return root.put("models", modelsJson).toString()
}

private fun String.toCloudCatalogSnapshot(provider: CloudProvider): CloudCatalogSnapshot {
  val root = JSONObject(this)
  val models = root.optJSONArray("models") ?: JSONArray()
  val decoded = buildList {
    for (index in 0 until models.length()) {
      val item = models.optJSONObject(index) ?: continue
      val pricing = item.optJSONObject("pricing") ?: JSONObject()
      val capabilities = item.optJSONObject("capabilities") ?: JSONObject()
      fun enumValue(value: String?, fallback: String): String = value ?: fallback
      fun modalities(key: String): Set<ModelModality> {
        val values = capabilities.optJSONArray(key) ?: JSONArray()
        return buildSet {
          for (i in 0 until values.length()) {
            runCatching { ModelModality.valueOf(values.optString(i)) }.getOrNull()?.let(::add)
          }
        }
      }
      val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
      add(CloudModel(
        provider = provider,
        id = id,
        displayName = item.optString("displayName", id),
        description = item.optNullableString("description"),
        providerAttribution = item.optNullableString("providerAttribution"),
        pricing = CloudModelPricing(
          classification = runCatching { PricingClass.valueOf(pricing.optString("classification")) }.getOrDefault(PricingClass.UNKNOWN),
          inputUsdPerMillionTokens = pricing.optNullableDouble("inputUsdPerMillionTokens"),
          outputUsdPerMillionTokens = pricing.optNullableDouble("outputUsdPerMillionTokens"),
          notes = pricing.optNullableString("notes"),
          sourceUrl = pricing.optNullableString("sourceUrl"),
          requiresFundedAccount = pricing.optNullableBoolean("requiresFundedAccount"),
        ),
        capabilities = CloudModelCapabilities(
          inputModalities = modalities("inputModalities"),
          outputModalities = modalities("outputModalities"),
          streaming = runCatching { CapabilitySupport.valueOf(enumValue(capabilities.optString("streaming").takeIf { it.isNotBlank() }, "UNKNOWN")) }.getOrDefault(CapabilitySupport.UNKNOWN),
          functionCalling = runCatching { CapabilitySupport.valueOf(enumValue(capabilities.optString("functionCalling").takeIf { it.isNotBlank() }, "UNKNOWN")) }.getOrDefault(CapabilitySupport.UNKNOWN),
          structuredOutput = runCatching { CapabilitySupport.valueOf(enumValue(capabilities.optString("structuredOutput").takeIf { it.isNotBlank() }, "UNKNOWN")) }.getOrDefault(CapabilitySupport.UNKNOWN),
          thinkingLevels = buildSet {
            val values = capabilities.optJSONArray("thinkingLevels") ?: JSONArray()
            for (index in 0 until values.length()) {
              runCatching { CloudThinkingLevel.valueOf(values.optString(index)) }.getOrNull()?.let(::add)
            }
          },
          contextWindowTokens = capabilities.optNullableLong("contextWindowTokens"),
          maxOutputTokens = capabilities.optNullableLong("maxOutputTokens"),
        ),
        availability = runCatching { CloudModelAvailability.valueOf(item.optString("availability")) }.getOrDefault(CloudModelAvailability.UNKNOWN),
        supportedGenerationMethods = item.optJSONArray("supportedGenerationMethods")?.let { values ->
          buildSet { for (index in 0 until values.length()) values.optString(index).takeIf { it.isNotBlank() }?.let(::add) }
        }.orEmpty(),
        family = item.optNullableString("family"),
        modelSeries = item.optNullableString("modelSeries"),
        modelType = runCatching { CloudModelType.valueOf(item.optString("modelType")) }
          .getOrDefault(CloudModelType.UNKNOWN),
        chatCompatibility = runCatching {
          CloudChatCompatibility.valueOf(item.optString("chatCompatibility"))
        }.getOrDefault(CloudChatCompatibility.UNKNOWN),
      ))
    }
  }
  return CloudCatalogSnapshot(
    provider = provider,
    models = decoded,
    fetchedAtEpochMillis = root.optLong("fetchedAtEpochMillis"),
    isStale = true,
  )
}

private fun JSONObject.optNullableString(key: String): String? =
  if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

private fun JSONObject.optNullableDouble(key: String): Double? =
  if (!has(key) || isNull(key)) null else optDouble(key).takeIf { it.isFinite() }

private fun JSONObject.optNullableLong(key: String): Long? =
  if (!has(key) || isNull(key)) null else optLong(key)

private fun JSONObject.optNullableBoolean(key: String): Boolean? =
  if (!has(key) || isNull(key)) null else optBoolean(key)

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

/** Provider modality metadata is explicit; absent or unknown values remain unreported. */
internal fun parseCloudModelModalities(values: Set<String>): Set<ModelModality> =
  values.mapNotNull { modality ->
    when (modality.lowercase()) {
      "text" -> ModelModality.TEXT
      "image" -> ModelModality.IMAGE
      "audio" -> ModelModality.AUDIO
      "video" -> ModelModality.VIDEO
      "file" -> ModelModality.FILE
      else -> null
    }
  }.toSet()

internal fun geminiStreamingSupport(methods: Set<String>): CapabilitySupport = when {
  "streamGenerateContent" in methods -> CapabilitySupport.SUPPORTED
  methods.isNotEmpty() -> CapabilitySupport.UNSUPPORTED
  else -> CapabilitySupport.UNKNOWN
}

internal fun geminiChatAvailability(methods: Set<String>): CloudModelAvailability = when {
  "generateContent" in methods -> CloudModelAvailability.AVAILABLE
  methods.isNotEmpty() -> CloudModelAvailability.UNAVAILABLE
  else -> CloudModelAvailability.UNKNOWN
}

internal fun geminiChatCompatibility(
  modelId: String,
  methods: Set<String>,
): CloudChatCompatibility {
  if (methods.isEmpty()) return CloudChatCompatibility.UNKNOWN
  val type = geminiModelType(modelId)
  if (type != CloudModelType.CONVERSATIONAL_GENERAL) {
    return if (type == CloudModelType.UNKNOWN) CloudChatCompatibility.UNKNOWN else CloudChatCompatibility.SPECIALIZED
  }
  if ("generateContent" !in methods) return CloudChatCompatibility.UNKNOWN
  val hasExplicitTextWorkflow = modelId.lowercase() in geminiTextChatModelIds &&
    ModelModality.TEXT in geminiInputModalities(modelId) &&
    ModelModality.TEXT in geminiOutputModalities(modelId)
  return if (hasExplicitTextWorkflow) CloudChatCompatibility.CHAT_COMPATIBLE else CloudChatCompatibility.UNKNOWN
}

/** Recognize only stable, explicit catalog-ID family prefixes; future names remain unclassified. */
internal fun geminiModelFamily(modelId: String): String? = when {
  modelId.startsWith("gemini-embedding-", ignoreCase = true) -> "Gemini Embedding"
  modelId.startsWith("gemini-robotics-", ignoreCase = true) -> "Gemini Robotics"
  modelId.startsWith("gemini-", ignoreCase = true) -> "Gemini"
  modelId.startsWith("gemma-", ignoreCase = true) -> "Gemma"
  modelId.startsWith("imagen-", ignoreCase = true) -> "Imagen"
  modelId.startsWith("veo-", ignoreCase = true) -> "Veo"
  modelId.startsWith("lyria-", ignoreCase = true) -> "Lyria"
  else -> null
}

private val geminiTextChatModelIds = setOf(
  "gemini-2.0-flash", "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro",
  "gemini-3.1-flash-lite", "gemini-3.1-pro-preview", "gemini-3.5-flash", "gemini-3.5-flash-lite",
  "gemini-3.8-flash",
)

internal fun geminiModelSeries(modelId: String): String? = when {
  Regex("(?:^|[-:])flash(?:[-:]|$)", RegexOption.IGNORE_CASE).containsMatchIn(modelId) -> "Flash"
  Regex("(?:^|[-:])pro(?:[-:]|$)", RegexOption.IGNORE_CASE).containsMatchIn(modelId) -> "Pro"
  Regex("(?:^|[-:])lite(?:[-:]|$)", RegexOption.IGNORE_CASE).containsMatchIn(modelId) -> "Lite"
  Regex("(?:^|[-:])ultra(?:[-:]|$)", RegexOption.IGNORE_CASE).containsMatchIn(modelId) -> "Ultra"
  else -> null
}

internal fun geminiModelType(modelId: String): CloudModelType = when {
  modelId.startsWith("gemini-embedding-", true) -> CloudModelType.EMBEDDING
  modelId.startsWith("imagen-", true) -> CloudModelType.IMAGE
  modelId.startsWith("veo-", true) -> CloudModelType.VIDEO
  modelId.startsWith("lyria-", true) -> CloudModelType.AUDIO_MUSIC
  modelId.startsWith("gemini-robotics-", true) -> CloudModelType.OTHER_SPECIALIZED
  modelId.startsWith("gemini-", true) && modelId.lowercase() in geminiTextChatModelIds ->
    CloudModelType.CONVERSATIONAL_GENERAL
  modelId.startsWith("gemma-", true) -> CloudModelType.UNKNOWN
  else -> CloudModelType.UNKNOWN
}

internal fun geminiOutputModalities(modelId: String): Set<ModelModality> =
  if (modelId.lowercase() in geminiTextChatModelIds) setOf(ModelModality.TEXT) else emptySet()

internal fun openRouterChatCompatibility(
  input: Set<ModelModality>,
  output: Set<ModelModality>,
): CloudChatCompatibility = when {
  ModelModality.IMAGE in output || ModelModality.AUDIO in output || ModelModality.VIDEO in output ->
    CloudChatCompatibility.SPECIALIZED
  ModelModality.TEXT !in input || ModelModality.TEXT !in output -> CloudChatCompatibility.UNKNOWN
  else -> CloudChatCompatibility.CHAT_COMPATIBLE
}

internal fun openRouterModelType(
  modelId: String,
  input: Set<ModelModality>,
  output: Set<ModelModality>,
): CloudModelType = when {
  ModelModality.IMAGE in output -> CloudModelType.IMAGE
  ModelModality.AUDIO in output -> CloudModelType.AUDIO_MUSIC
  ModelModality.VIDEO in output -> CloudModelType.VIDEO
  modelId.contains("embedding", ignoreCase = true) -> CloudModelType.EMBEDDING
  ModelModality.TEXT in input && ModelModality.TEXT in output -> CloudModelType.CONVERSATIONAL_GENERAL
  input.isNotEmpty() || output.isNotEmpty() -> CloudModelType.OTHER_SPECIALIZED
  else -> CloudModelType.UNKNOWN
}

internal fun openRouterModelSeries(modelId: String): String? = geminiModelSeries(modelId)

internal fun isCloudCatalogCredentialCurrent(requestedKey: String, currentKey: String?): Boolean =
  currentKey == requestedKey

/** Conservative pricing classification: missing or invalid rates are Unknown, never Free. */
internal fun classifyOpenRouterPricing(inputPrice: Double?, outputPrice: Double?): PricingClass {
  if (inputPrice == null || outputPrice == null || inputPrice < 0.0 || outputPrice < 0.0) {
    return PricingClass.UNKNOWN
  }
  return if (inputPrice == 0.0 && outputPrice == 0.0) PricingClass.FREE else PricingClass.PAID
}


/**
 * Gemini models.list omits advanced capability fields. These explicit model-ID entries are
 * sourced from the public Gemini model and function-calling documentation. Unknown/new IDs stay
 * UNKNOWN; do not infer support from a family prefix or generateContent availability.
 */
internal fun geminiFunctionCallingSupport(modelId: String): CapabilitySupport = when (modelId.lowercase()) {
  "gemini-3.8-flash" -> CapabilitySupport.SUPPORTED
  "gemini-2.0-flash-lite",
  "gemini-2.0-flash-lite-001" -> CapabilitySupport.UNSUPPORTED
  "gemini-2.0-flash",
  "gemini-2.5-flash",
  "gemini-2.5-flash-lite",
  "gemini-2.5-pro",
  "gemini-3.1-flash-lite",
  "gemini-3.1-pro-preview",
  "gemini-3.5-flash",
  "gemini-3.5-flash-lite" -> CapabilitySupport.SUPPORTED
  else -> CapabilitySupport.UNKNOWN
}

/** Stable documented structured-output subset; unsupported is not inferred for other IDs. */
internal fun geminiStructuredOutputSupport(modelId: String): CapabilitySupport = when (modelId.lowercase()) {
  "gemini-3.8-flash",
  "gemini-2.0-flash",
  "gemini-2.5-flash",
  "gemini-2.5-flash-lite",
  "gemini-2.5-pro",
  "gemini-3.1-flash-lite",
  "gemini-3.1-pro-preview",
  "gemini-3.5-flash",
  "gemini-3.5-flash-lite" -> CapabilitySupport.SUPPORTED
  else -> CapabilitySupport.UNKNOWN
}

/** Explicit model documentation; `models.list` itself does not report thinking levels. */
internal fun geminiThinkingLevels(modelId: String): Set<CloudThinkingLevel> = when (modelId.lowercase()) {
  "gemini-3.8-flash" -> setOf(
    CloudThinkingLevel.LOW, CloudThinkingLevel.MEDIUM, CloudThinkingLevel.HIGH,
  )
  else -> emptySet()
}

/** Documented Gemini multimodal profile; no prefix matching or method-based guessing. */
internal fun geminiInputModalities(modelId: String): Set<ModelModality> = when (modelId.lowercase()) {
  "gemini-3.8-flash",
  "gemini-2.5-flash",
  "gemini-2.5-flash-lite",
  "gemini-2.5-pro",
  "gemini-3.1-flash-lite",
  "gemini-3.1-pro-preview",
  "gemini-3.5-flash",
  "gemini-3.5-flash-lite" -> setOf(
    ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO,
    ModelModality.VIDEO, ModelModality.FILE,
  )
  "gemini-2.0-flash" -> setOf(
    ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO,
  )
  else -> emptySet()
}

/** Text chat requires an explicitly reported text input modality. */
internal fun openRouterChatAvailability(
  inputModalities: Set<ModelModality>,
  outputModalities: Set<ModelModality>,
): CloudModelAvailability = when {
  ModelModality.TEXT !in inputModalities && inputModalities.isNotEmpty() ->
    CloudModelAvailability.UNAVAILABLE
  ModelModality.TEXT !in outputModalities && outputModalities.isNotEmpty() ->
    CloudModelAvailability.UNAVAILABLE
  ModelModality.TEXT in inputModalities && ModelModality.TEXT in outputModalities ->
    CloudModelAvailability.AVAILABLE
  else -> CloudModelAvailability.UNKNOWN
}
