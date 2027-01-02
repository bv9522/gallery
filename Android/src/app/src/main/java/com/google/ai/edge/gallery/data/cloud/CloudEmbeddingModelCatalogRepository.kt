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
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

private const val OPENROUTER_EMBEDDING_CATALOG_URL =
  "https://openrouter.ai/api/v1/embeddings/models"
private const val OPENROUTER_EMBEDDING_CATALOG_PAGE_SIZE = 500

/** Dedicated catalog record; intentionally separate from the standard chat-model catalog. */
data class CloudEmbeddingModel(
  val id: String,
  val displayName: String,
  val canonicalSlug: String?,
  val description: String?,
  val contextLength: Long?,
  val inputModalities: Set<ModelModality>,
  val outputModalities: Set<ModelModality>,
  val endpoints: Set<String>,
  val supportedParameters: Set<String>,
  val pricing: CloudModelPricing,
  val createdAtEpochSeconds: Long?,
  val sourceRecord: JsonObject,
) {
  init {
    require(id.isNotBlank())
    require(displayName.isNotBlank())
    require(inputModalities.isNotEmpty())
    require(ModelModality.EMBEDDING in outputModalities) {
      "An embedding catalog record must declare embedding output."
    }
  }
}

data class CloudEmbeddingModelCatalogSnapshot(
  val provider: CloudProvider,
  val models: List<CloudEmbeddingModel>,
  val fetchedAtEpochMillis: Long,
  val sourceUrl: String,
) {
  init {
    require(provider == CloudProvider.OPENROUTER)
    require(sourceUrl == OPENROUTER_EMBEDDING_CATALOG_URL)
    require(models.map { it.id }.distinct().size == models.size)
  }
}

/**
 * OpenRouter's embedding catalog is a separate API surface. The normal /models catalog omits
 * embedding models by default, so this repository never derives its contents from chat rows.
 */
@Singleton
class OpenRouterEmbeddingModelCatalogRepository @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) {
  suspend fun fetch(): CloudEmbeddingModelCatalogSnapshot {
    val apiKey = credentials.getApiKey(CloudProvider.OPENROUTER)
      ?: throw CloudProviderException(
        CloudProvider.OPENROUTER, null,
        "Configure an OpenRouter credential before refreshing the embedding-model catalog.",
      )
    val observedAt = System.currentTimeMillis()
    val models = mutableListOf<CloudEmbeddingModel>()
    val seenIds = mutableSetOf<String>()
    var offset = 0
    var expectedTotal: Int? = null
    while (true) {
      currentCoroutineContext().ensureActive()
      val response = try {
        httpClient.get(OPENROUTER_EMBEDDING_CATALOG_URL) {
          header(HttpHeaders.Authorization, "Bearer $apiKey")
          header("HTTP-Referer", "https://github.com/bv9522/gallery")
          header("X-Title", "Google AI Edge Gallery")
          parameter("limit", OPENROUTER_EMBEDDING_CATALOG_PAGE_SIZE)
          parameter("offset", offset)
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Throwable) {
        throw CloudProviderException(
          CloudProvider.OPENROUTER, null,
          "OpenRouter embedding-model catalog retrieval failed before a complete snapshot was received.",
        )
      }
      if (!response.status.isSuccess()) {
        throw CloudProviderException(
          CloudProvider.OPENROUTER, response.status.value,
          "OpenRouter embedding-model catalog request failed (HTTP ${response.status.value}).",
          parseCloudRetryAfterSeconds(response.headers["Retry-After"]),
          response.headers["x-request-id"] ?: response.headers["request-id"],
        )
      }
      val page = parseOpenRouterEmbeddingCatalogPage(response.bodyAsText(), observedAt)
      if (expectedTotal != null && expectedTotal != page.totalCount) {
        throw CloudProviderException(
          CloudProvider.OPENROUTER, null,
          "OpenRouter embedding-model catalog pagination changed during retrieval; refresh was discarded.",
        )
      }
      expectedTotal = page.totalCount
      val expectedPageSize = minOf(OPENROUTER_EMBEDDING_CATALOG_PAGE_SIZE, page.totalCount - offset)
      if (page.models.size != expectedPageSize || page.totalCount < 0) {
        throw CloudProviderException(
          CloudProvider.OPENROUTER, null,
          "OpenRouter embedding-model catalog returned an incomplete page; refresh was discarded.",
        )
      }
      page.models.forEach { model ->
        if (!seenIds.add(model.id)) {
          throw CloudProviderException(
            CloudProvider.OPENROUTER, null,
            "OpenRouter embedding-model catalog contained a duplicate model identity; refresh was discarded.",
          )
        }
        models += model
      }
      if (offset + page.models.size == page.totalCount) break
      if (page.models.isEmpty()) {
        throw CloudProviderException(
          CloudProvider.OPENROUTER, null,
          "OpenRouter embedding-model catalog pagination stopped before the declared total.",
        )
      }
      offset += page.models.size
    }
    if (!isCloudCatalogCredentialCurrent(apiKey, credentials.getApiKey(CloudProvider.OPENROUTER))) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER, null,
        "OpenRouter credential changed during embedding-model catalog retrieval; response discarded.",
      )
    }
    return CloudEmbeddingModelCatalogSnapshot(
      provider = CloudProvider.OPENROUTER,
      models = models,
      fetchedAtEpochMillis = observedAt,
      sourceUrl = OPENROUTER_EMBEDDING_CATALOG_URL,
    )
  }
}

/**
 * Projects a dedicated embedding catalog row into the shared provider/model identity type.
 * The generated Registry evidence is scoped to this exact catalog snapshot and only grants the
 * semantic embedding operations whose input modality the row explicitly advertises.
 */
fun CloudEmbeddingModel.toCloudModel(): CloudModel {
  val observedAt = pricing.observedAtEpochMillis ?: 0L
  val source = OPENROUTER_EMBEDDING_CATALOG_URL
  val operations = buildMap {
    if (ModelModality.TEXT in inputModalities) {
      put("operation:text-embedding", CloudRegistryFieldEvidence(
        status = "VERIFIED",
        confidence = "HIGH",
        sources = listOf(source),
        note = "The dedicated OpenRouter embedding catalog lists this exact model with text input and embedding output.",
        observedAtEpochMillis = observedAt,
      ))
    }
    if (ModelModality.IMAGE in inputModalities) {
      put("operation:image-embedding", CloudRegistryFieldEvidence(
        status = "VERIFIED",
        confidence = "HIGH",
        sources = listOf(source, "https://openrouter.ai/docs/api_reference/embeddings"),
        note = "The dedicated OpenRouter embedding catalog lists image input for this exact model; the provider documents image content on the embeddings endpoint.",
        observedAtEpochMillis = observedAt,
      ))
    }
  }
  val fields = buildMap {
    put("canonical_model_id", CloudRegistryFieldEvidence(
      status = "EXACT_SNAPSHOT_ID",
      confidence = "HIGH",
      sources = listOf(source),
      note = "Exact model ID from the dedicated OpenRouter embedding catalog.",
      observedAtEpochMillis = observedAt,
    ))
    put("input_modalities", CloudRegistryFieldEvidence(
      status = "VERIFIED",
      confidence = "HIGH",
      sources = listOf(source),
      note = "Input modalities are copied from this exact model's architecture record.",
      observedAtEpochMillis = observedAt,
    ))
    put("output_modalities", CloudRegistryFieldEvidence(
      status = "VERIFIED",
      confidence = "HIGH",
      sources = listOf(source),
      note = "Embedding output modality is copied from this exact model's architecture record.",
      observedAtEpochMillis = observedAt,
    ))
    put("supported_parameters_and_endpoints", CloudRegistryFieldEvidence(
      status = "OPENROUTER_CURRENT_CATALOG",
      confidence = "HIGH",
      sources = listOf(source),
      note = "The dedicated embedding catalog lists /api/v1/embeddings for this exact model.",
      observedAtEpochMillis = observedAt,
    ))
    put("pricing", CloudRegistryFieldEvidence(
      status = "VERIFIED",
      confidence = "HIGH",
      sources = listOf(source),
      note = "Published pricing is copied from this exact model's dedicated embedding catalog record.",
      observedAtEpochMillis = observedAt,
    ))
    putAll(operations)
  }
  val apiCapabilities = buildJsonObject {
    putJsonArray("api_methods") { endpoints.sorted().forEach { add(JsonPrimitive(it)) } }
    putJsonArray("supported_parameters") { supportedParameters.sorted().forEach { add(JsonPrimitive(it)) } }
  }
  val metadata = CloudRegistryPickerMetadata(
    stableRecordId = "openrouter-embedding:$id",
    exactModelId = id,
    confidence = "HIGH",
    reviewStatus = "PROVIDER_CATALOG",
    catalogListingState = "LISTED",
    providerApiCapabilitiesJson = apiCapabilities.toString(),
    galleryAdapterSupport = "NOT_ACCEPTED",
    accountAccess = "UNKNOWN",
    observedAtEpochMillis = observedAt,
    fieldEvidence = fields,
    unresolvedFields = setOf(
      "free_tier_availability",
      "requires_funded_account",
      "account_access",
      "gallery_adapter_acceptance",
    ),
  )
  return CloudModel(
    provider = CloudProvider.OPENROUTER,
    id = id,
    displayName = displayName,
    providerCatalogObservedAtEpochMillis = observedAt.takeIf { it > 0L },
    description = description,
    pricing = pricing,
    pricingObservedAtEpochMillis = pricing.observedAtEpochMillis,
    pricingEvidenceSource = CloudPricingEvidenceSource.PROVIDER_CATALOG,
    capabilities = CloudModelCapabilities(
      inputModalities = inputModalities,
      outputModalities = outputModalities,
      streaming = CapabilitySupport.UNSUPPORTED,
      functionCalling = CapabilitySupport.UNSUPPORTED,
    ),
    availability = CloudModelAvailability.AVAILABLE,
    availabilityObservedAtEpochMillis = observedAt.takeIf { it > 0L },
    capabilitySourceUrl = source,
    availabilitySourceUrl = source,
    modelType = CloudModelType.EMBEDDING,
    chatCompatibility = CloudChatCompatibility.SPECIALIZED,
    registryMetadata = metadata,
    operationEvidenceModelIdentity = "OPENROUTER:$id",
  )
}

internal data class ParsedOpenRouterEmbeddingCatalogPage(
  val models: List<CloudEmbeddingModel>,
  val totalCount: Int,
)

internal fun parseOpenRouterEmbeddingCatalogPage(
  body: String,
  observedAtEpochMillis: Long,
): ParsedOpenRouterEmbeddingCatalogPage {
  val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
    ?: throw CloudProviderException(
      CloudProvider.OPENROUTER, null, "OpenRouter embedding-model catalog returned malformed JSON.",
    )
  val data = root["data"] as? JsonArray
    ?: throw CloudProviderException(
      CloudProvider.OPENROUTER, null, "OpenRouter embedding-model catalog omitted its data array.",
    )
  val totalCount = root.intValue("total_count")
    ?: throw CloudProviderException(
      CloudProvider.OPENROUTER, null, "OpenRouter embedding-model catalog omitted total_count.",
    )
  val models = data.map { element ->
    val record = element as? JsonObject
      ?: throw CloudProviderException(CloudProvider.OPENROUTER, null, "Embedding catalog contained a malformed model record.")
    val id = record.stringValue("id")?.takeIf { it.isNotBlank() }
      ?: throw CloudProviderException(CloudProvider.OPENROUTER, null, "Embedding catalog contained a model without an exact ID.")
    val name = record.stringValue("name")?.takeIf { it.isNotBlank() } ?: id
    val architecture = record["architecture"] as? JsonObject
      ?: throw CloudProviderException(CloudProvider.OPENROUTER, null, "Embedding catalog record '$id' omitted architecture metadata.")
    val inputModalities = architecture.stringSet("input_modalities").mapNotNull(::embeddingCatalogModality).toSet()
    val outputModalities = architecture.stringSet("output_modalities").mapNotNull(::embeddingCatalogModality).toSet()
    val endpoints = record.stringSet("endpoints").toSet()
    if (inputModalities.isEmpty() || ModelModality.EMBEDDING !in outputModalities ||
      "/api/v1/embeddings" !in endpoints
    ) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER, null,
        "Embedding catalog record '$id' does not establish the required input, embedding output, and embeddings endpoint.",
      )
    }
    val pricingObject = record["pricing"] as? JsonObject
      ?: throw CloudProviderException(CloudProvider.OPENROUTER, null, "Embedding catalog record '$id' omitted pricing metadata.")
    val prompt = pricingObject.doubleValue("prompt")
    val completion = pricingObject.doubleValue("completion")
    val pricingClass = classifyOpenRouterPricing(prompt, completion)
    CloudEmbeddingModel(
      id = id,
      displayName = name,
      canonicalSlug = record.stringValue("canonical_slug"),
      description = record.stringValue("description"),
      contextLength = record.longValue("context_length")?.takeIf { it > 0L },
      inputModalities = inputModalities,
      outputModalities = outputModalities,
      endpoints = endpoints,
      supportedParameters = record.stringSet("supported_parameters").toSet(),
      pricing = CloudModelPricing(
        classification = pricingClass,
        inputUsdPerMillionTokens = prompt?.times(1_000_000.0),
        outputUsdPerMillionTokens = completion?.times(1_000_000.0),
        sourceUrl = OPENROUTER_EMBEDDING_CATALOG_URL,
        observedAtEpochMillis = observedAtEpochMillis,
        pricingMode = "per-token",
        otherRatesJson = JsonObject(pricingObject.filterKeys { it !in setOf("prompt", "completion") }).toString(),
        sourceDetailsJson = pricingObject.toString(),
      ),
      createdAtEpochSeconds = record.longValue("created"),
      sourceRecord = record,
    )
  }
  return ParsedOpenRouterEmbeddingCatalogPage(models, totalCount)
}

private fun embeddingCatalogModality(value: String): ModelModality? = when (value.lowercase()) {
  "text" -> ModelModality.TEXT
  "image" -> ModelModality.IMAGE
  "audio" -> ModelModality.AUDIO
  "video" -> ModelModality.VIDEO
  "file", "document", "pdf" -> ModelModality.FILE
  "embeddings", "embedding" -> ModelModality.EMBEDDING
  else -> null
}

private fun JsonObject.stringValue(name: String): String? =
  (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonObject.longValue(name: String): Long? =
  (this[name] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

private fun JsonObject.intValue(name: String): Int? =
  longValue(name)?.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()

private fun JsonObject.doubleValue(name: String): Double? =
  (this[name] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }

private fun JsonObject.stringSet(name: String): List<String> =
  (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }.orEmpty()
