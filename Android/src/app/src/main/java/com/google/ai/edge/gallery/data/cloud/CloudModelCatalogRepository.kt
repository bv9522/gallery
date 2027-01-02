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

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** Derive the Picker DTOs from the same exact identities and raw objects used by the resolver. */
internal fun CloudCatalogFetchResult.toPickerCatalog(): CloudCatalogSnapshot {
  require(isComplete)
  val catalogModels = observations.map { observation ->
    val item = Json.parseToJsonElement(observation.rawModelJson) as JsonObject
    val normalized = when (provider) {
      CloudProvider.GEMINI_DEVELOPER -> normalizeGeminiPickerModel(observation.exactModelId, item)
      CloudProvider.OPENROUTER -> normalizeOpenRouterPickerModel(observation.exactModelId, item)
    }
    normalized.copy(
      providerCatalogObservedAtEpochMillis = retrievedAtEpochMillis,
      pricing = normalized.pricing.copy(
        observedAtEpochMillis = retrievedAtEpochMillis,
        freeTierEvidence = normalized.pricing.freeTierEvidence.copy(
          observedAtEpochMillis = normalized.pricing.freeTierEvidence.observedAtEpochMillis
            ?: retrievedAtEpochMillis.takeIf {
              normalized.pricing.freeTierEvidence.availability != CloudFreeTierAvailability.UNKNOWN
            },
        ),
      ),
      pricingObservedAtEpochMillis = retrievedAtEpochMillis,
      pricingEvidenceSource = CloudPricingEvidenceSource.PROVIDER_CATALOG,
      availabilityObservedAtEpochMillis = retrievedAtEpochMillis,
    )
  }
  val withFreeRouter = if (
    provider == CloudProvider.OPENROUTER && catalogModels.none { it.id.equals("openrouter/free", ignoreCase = true) }
  ) {
    catalogModels + openRouterFreeRouterPickerModel(retrievedAtEpochMillis)
  } else catalogModels
  return CloudCatalogSnapshot(provider, withFreeRouter, retrievedAtEpochMillis)
}

/** Dynamic provider router; it is not a static catalog model and has text-chat-only Gallery eligibility. */
private fun openRouterFreeRouterPickerModel(observedAtEpochMillis: Long) = CloudModel(
  provider = CloudProvider.OPENROUTER,
  id = "openrouter/free",
  displayName = "OpenRouter Free Models Router",
  description = "Dynamically selects an available free model compatible with a text-chat request. The responding model can vary between requests.",
  pricing = CloudModelPricing(
    classification = PricingClass.UNKNOWN,
    notes = "Dynamic Free Models Router. Gallery enforces the Free route and current reported free-model quota.",
    sourceUrl = "https://openrouter.ai/docs/guides/routing/routers/free-router",
    freeTierEvidence = CloudFreeTierEvidence(
      availability = CloudFreeTierAvailability.AVAILABLE,
      qualification = "OpenRouter Free Models Router selects only free model variants; paid fallbacks and add-ons are disabled by Gallery.",
      sourceUrl = "https://openrouter.ai/docs/guides/routing/routers/free-router",
      observedAtEpochMillis = observedAtEpochMillis,
      confidence = "HIGH",
    ),
  ),
  pricingObservedAtEpochMillis = observedAtEpochMillis,
  pricingEvidenceSource = CloudPricingEvidenceSource.PROVIDER_CATALOG,
  capabilities = CloudModelCapabilities(
    inputModalities = setOf(ModelModality.TEXT),
    outputModalities = setOf(ModelModality.TEXT),
    streaming = CapabilitySupport.SUPPORTED,
    functionCalling = CapabilitySupport.UNKNOWN,
    structuredOutput = CapabilitySupport.UNKNOWN,
  ),
  availability = CloudModelAvailability.AVAILABLE,
  availabilityObservedAtEpochMillis = observedAtEpochMillis,
  capabilitySourceUrl = "https://openrouter.ai/docs/guides/routing/routers/free-router",
  availabilitySourceUrl = "https://openrouter.ai/docs/guides/routing/routers/free-router",
  modelType = CloudModelType.TEXT,
  chatCompatibility = CloudChatCompatibility.CHAT_COMPATIBLE,
)

private fun normalizeGeminiPickerModel(id: String, item: JsonObject): CloudModel {
      val methodsElement = item["supportedGenerationMethods"]
      val methods = methodsElement.stringSet()
      val generationMethodsReported = methodsElement is JsonArray
      val inputLimit = item.long("inputTokenLimit")
      val outputLimit = item.long("outputTokenLimit")
      return CloudModel(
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
          // features. Use bounded exact-ID profiles sourced from official model pages; unmatched
          // and future IDs remain unknown rather than inheriting by name or family.
          inputModalities = geminiInputModalities(id),
          outputModalities = geminiOutputModalities(id),
          streaming = geminiStreamingSupport(methods),
          functionCalling = geminiFunctionCallingSupport(id),
          structuredOutput = geminiStructuredOutputSupport(id),
          thinkingLevels = geminiThinkingLevels(id),
          contextWindowTokens = inputLimit,
          maxOutputTokens = outputLimit,
        ),
        availability = geminiModelAvailability(id, methods, generationMethodsReported),
        availabilityNotes = geminiAvailabilityNotes(id, methods, generationMethodsReported),
        supportedGenerationMethods = methods,
        generationMethodsReported = generationMethodsReported,
        capabilitySourceUrl = geminiCapabilitySourceUrl(id),
        availabilitySourceUrl = geminiAvailabilitySourceUrl(id, generationMethodsReported),
        family = geminiModelFamily(id),
        modelSeries = geminiModelSeries(id),
        modelType = geminiModelType(id),
        chatCompatibility = geminiChatCompatibility(id, methods),
      )
}

internal fun normalizeOpenRouterPickerModel(id: String, item: JsonObject): CloudModel {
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
      return CloudModel(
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
          freeTierEvidence = if (id.endsWith(":free")) CloudFreeTierEvidence(
            availability = CloudFreeTierAvailability.AVAILABLE,
            qualification = "OpenRouter :free variant; account quota and paid add-on/fallback rules still apply.",
            sourceUrl = "https://openrouter.ai/docs/guides/routing/model-variants/free",
          ) else CloudFreeTierEvidence(),
          pricingMode = if (pricingObject?.keys?.any { it !in setOf("prompt", "completion") } == true) {
            "MULTI_UNIT"
          } else {
            "PER_TOKEN"
          },
          currencyCode = "USD",
          otherRatesJson = pricingObject?.filterKeys { it !in setOf("prompt", "completion") }
            ?.takeIf { it.isNotEmpty() }?.let(::JsonObject)?.toString(),
          sourceDetailsJson = pricingObject?.toString(),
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
        // A model present in OpenRouter's catalog is provider-listed, but this does not prove
        // account access or Gallery chat compatibility. Keep those dimensions separate.
        availability = CloudModelAvailability.AVAILABLE,
        availabilityNotes = "Listed in OpenRouter's catalog; account access can still vary by provider and account.",
        availabilitySourceUrl = "https://openrouter.ai/models",
        capabilitySourceUrl = "https://openrouter.ai/api/v1/models",
        modelSeries = openRouterModelSeries(id, item.string("name") ?: id),
        modelType = openRouterModelType(id, inputModalities, outputModalities),
        chatCompatibility = openRouterChatCompatibility(id, inputModalities, outputModalities),
      )
}

@Singleton
class CloudModelCatalogRepository @Inject constructor(
  private val credentials: CloudCredentialStore,
  private val dataStoreRepository: com.google.ai.edge.gallery.data.DataStoreRepository,
  private val registry: CloudModelRegistryRepository,
  private val resolver: CloudCatalogResolverRepository,
) {
  suspend fun refresh(provider: CloudProvider): CloudCatalogSnapshot {
    val key = credentials.getApiKey(provider)
      ?: throw CloudProviderException(provider, null, "No API key is configured for this provider.")
    fun requireCurrentCredential() {
      if (!isCloudCatalogCredentialCurrent(key, credentials.getApiKey(provider))) {
        throw CloudCatalogFetchException(provider, null, "CREDENTIAL_CHANGED", "API key changed during catalog refresh; response discarded.")
      }
    }
    var catalogSnapshot: CloudCatalogSnapshot? = null
    val report = resolver.runProviderForPicker(provider, key) { fetched ->
      requireCurrentCredential()
      catalogSnapshot = fetched.toPickerCatalog()
    }
    val outcome = report.providers.single()
    if (outcome.retrievalStatus != CloudResolverRetrievalStatus.SUCCEEDED) {
      throw CloudProviderException(provider, null, outcome.errorMessage ?: "Catalog retrieval failed.")
    }
    val refreshManifestId = findRefreshManifestForAutomaticPresentation(
      registry.recentPickerManifests(), report.runId, provider,
    )?.manifestId
    val resolved = registry.pickerProjectionInputs()
    requireCurrentCredential()
    currentCoroutineContext().ensureActive()
    val providerSnapshot = checkNotNull(catalogSnapshot).copy(changeManifestId = refreshManifestId)
      .currentAt(System.currentTimeMillis())
    // Persist only provider-derived catalog facts. Registry projection is recalculated from the
    // canonical Registry on every read so Registry corrections cannot be mistaken for live facts.
    dataStoreRepository.saveCloudCatalogSnapshot(provider.name, providerSnapshot.toCacheJson())
    return CloudRegistryPickerProjection.project(providerSnapshot, resolved)
  }

  /** Returns the last successful snapshot as stale; cached data is never presented as live. */
  suspend fun readCached(provider: CloudProvider): CloudCatalogSnapshot? {
    val cached = dataStoreRepository.readCloudCatalogSnapshot(provider.name) ?: return null
    val snapshot = runCatching { cached.toCloudCatalogSnapshot(provider) }.getOrNull() ?: return null
    val inputs = runCatching { registry.pickerProjectionInputs() }.getOrNull()
    return projectCloudCatalogWithRegistryFallback(snapshot, inputs).currentAt(System.currentTimeMillis())
  }

  suspend fun clearCached(provider: CloudProvider) {
    dataStoreRepository.clearCloudCatalogSnapshot(provider.name)
  }
}

internal fun CloudRegistryPickerMetadata.toCacheJsonObject(modelId: String): JsonObject = buildJsonObject {
  put("stableRecordId", stableRecordId)
  put("exactModelId", exactModelId ?: modelId)
  put("confidence", confidence)
  put("reviewStatus", reviewStatus)
  put("catalogListingState", catalogListingState)
  put("providerApiCapabilitiesJson", providerApiCapabilitiesJson)
  put("galleryAdapterSupport", galleryAdapterSupport)
  put("accountAccess", accountAccess)
  put("observedAtEpochMillis", observedAtEpochMillis)
  putJsonArray("fieldEvidence") {
    fieldEvidence.forEach { (field, proof) ->
      add(buildJsonObject {
        put("field", field)
        put("status", proof.status)
        put("confidence", proof.confidence)
        putJsonArray("sources") { proof.sources.forEach { add(JsonPrimitive(it)) } }
        put("note", proof.note)
        put("observedAtEpochMillis", proof.observedAtEpochMillis?.let(::JsonPrimitive) ?: JsonNull)
      })
    }
  }
  putJsonArray("unresolvedFields") { unresolvedFields.forEach { add(JsonPrimitive(it)) } }
}

private fun JSONObject.toRegistryPickerMetadata(): CloudRegistryPickerMetadata {
  val evidence = linkedMapOf<String, CloudRegistryFieldEvidence>()
  val array = optJSONArray("fieldEvidence") ?: JSONArray()
  for (index in 0 until array.length()) {
    val item = array.optJSONObject(index) ?: continue
    val field = item.optString("field").takeIf(String::isNotBlank) ?: continue
    val sources = item.optJSONArray("sources") ?: JSONArray()
    evidence[field] = CloudRegistryFieldEvidence(
      item.optString("status"), item.optString("confidence"),
      (0 until sources.length()).mapNotNull { sources.optString(it).takeIf(String::isNotBlank) },
      item.optString("note"),
      item.optLong("observedAtEpochMillis").takeIf { it > 0L },
    )
  }
  val unresolved = optJSONArray("unresolvedFields") ?: JSONArray()
  return CloudRegistryPickerMetadata(
    stableRecordId = optString("stableRecordId"),
    exactModelId = optString("exactModelId").takeIf(String::isNotBlank),
    confidence = optString("confidence"),
    reviewStatus = optString("reviewStatus"),
    catalogListingState = optString("catalogListingState"),
    providerApiCapabilitiesJson = optString("providerApiCapabilitiesJson"),
    galleryAdapterSupport = optString("galleryAdapterSupport"),
    accountAccess = optString("accountAccess"),
    observedAtEpochMillis = optLong("observedAtEpochMillis"),
    fieldEvidence = evidence,
    unresolvedFields = (0 until unresolved.length()).mapNotNull { unresolved.optString(it).takeIf(String::isNotBlank) }.toSet(),
  )
}

internal fun CloudCatalogSnapshot.toCacheJson(): String = buildJsonObject {
  put("cacheSchemaVersion", 4)
  put("fetchedAtEpochMillis", fetchedAtEpochMillis)
  put("changeManifestId", changeManifestId?.let(::JsonPrimitive) ?: JsonNull)
  putJsonArray("models") {
    models.forEach { model ->
      add(buildJsonObject {
        put("id", model.id)
        put("displayName", model.displayName)
        put("description", model.description?.let(::JsonPrimitive) ?: JsonNull)
        put("providerAttribution", model.providerAttribution?.let(::JsonPrimitive) ?: JsonNull)
        put("pricing", buildJsonObject {
          put("classification", model.pricing.classification.name)
          put("inputUsdPerMillionTokens", model.pricing.inputUsdPerMillionTokens?.let(::JsonPrimitive) ?: JsonNull)
          put("outputUsdPerMillionTokens", model.pricing.outputUsdPerMillionTokens?.let(::JsonPrimitive) ?: JsonNull)
          put("notes", model.pricing.notes?.let(::JsonPrimitive) ?: JsonNull)
          put("sourceUrl", model.pricing.sourceUrl?.let(::JsonPrimitive) ?: JsonNull)
          put("requiresFundedAccount", model.pricing.requiresFundedAccount?.let(::JsonPrimitive) ?: JsonNull)
          put("observedAtEpochMillis", model.pricing.observedAtEpochMillis?.let(::JsonPrimitive) ?: JsonNull)
          put("freeTierEvidence", buildJsonObject {
            put("availability", model.pricing.freeTierEvidence.availability.name)
            put("qualification", model.pricing.freeTierEvidence.qualification?.let(::JsonPrimitive) ?: JsonNull)
            put("sourceUrl", model.pricing.freeTierEvidence.sourceUrl?.let(::JsonPrimitive) ?: JsonNull)
            put("observedAtEpochMillis", model.pricing.freeTierEvidence.observedAtEpochMillis?.let(::JsonPrimitive) ?: JsonNull)
            put("confidence", model.pricing.freeTierEvidence.confidence?.let(::JsonPrimitive) ?: JsonNull)
          })
          put("pricingMode", model.pricing.pricingMode?.let(::JsonPrimitive) ?: JsonNull)
          put("currencyCode", model.pricing.currencyCode?.let(::JsonPrimitive) ?: JsonNull)
          put("otherRatesJson", model.pricing.otherRatesJson?.let(::JsonPrimitive) ?: JsonNull)
          put("effectiveFrom", model.pricing.effectiveFrom?.let(::JsonPrimitive) ?: JsonNull)
          put("effectiveUntil", model.pricing.effectiveUntil?.let(::JsonPrimitive) ?: JsonNull)
          put("evidenceConfidence", model.pricing.evidenceConfidence?.let(::JsonPrimitive) ?: JsonNull)
          put("sourceDetailsJson", model.pricing.sourceDetailsJson?.let(::JsonPrimitive) ?: JsonNull)
        })
        put("pricingObservedAtEpochMillis", model.pricingEvidenceObservedAtEpochMillis()?.let(::JsonPrimitive) ?: JsonNull)
        put("pricingEvidenceSource", model.pricingEvidenceSource.name)
        put("capabilities", buildJsonObject {
          putJsonArray("inputModalities") {
            model.capabilities.inputModalities.map { it.name }.sorted().forEach { add(JsonPrimitive(it)) }
          }
          putJsonArray("outputModalities") {
            model.capabilities.outputModalities.map { it.name }.sorted().forEach { add(JsonPrimitive(it)) }
          }
          put("streaming", model.capabilities.streaming.name)
          put("functionCalling", model.capabilities.functionCalling.name)
          put("structuredOutput", model.capabilities.structuredOutput.name)
          putJsonArray("thinkingLevels") {
            model.capabilities.thinkingLevels.map { it.name }.sorted().forEach { add(JsonPrimitive(it)) }
          }
          put("contextWindowTokens", model.capabilities.contextWindowTokens?.let(::JsonPrimitive) ?: JsonNull)
          put("maxOutputTokens", model.capabilities.maxOutputTokens?.let(::JsonPrimitive) ?: JsonNull)
        })
        put("availability", model.availability.name)
        put("availabilityObservedAtEpochMillis", model.availabilityObservedAtEpochMillis?.let(::JsonPrimitive) ?: JsonNull)
        put("providerCatalogObservedAtEpochMillis", model.providerCatalogObservedAtEpochMillis?.let(::JsonPrimitive) ?: JsonNull)
        putJsonArray("supportedGenerationMethods") {
          model.supportedGenerationMethods.sorted().forEach { add(JsonPrimitive(it)) }
        }
        put("generationMethodsReported", model.generationMethodsReported)
        put("capabilitySourceUrl", model.capabilitySourceUrl?.let(::JsonPrimitive) ?: JsonNull)
        put("availabilitySourceUrl", model.availabilitySourceUrl?.let(::JsonPrimitive) ?: JsonNull)
        put("availabilityNotes", model.availabilityNotes?.let(::JsonPrimitive) ?: JsonNull)
        put("registryMetadata", model.registryMetadata?.toCacheJsonObject(model.id) ?: JsonNull)
        put("family", model.family?.let(::JsonPrimitive) ?: JsonNull)
        put("modelSeries", model.modelSeries?.let(::JsonPrimitive) ?: JsonNull)
        put("modelType", model.modelType.name)
        put("chatCompatibility", model.chatCompatibility.name)
      })
    }
  }
}.toString()

internal fun String.toCloudCatalogSnapshot(provider: CloudProvider): CloudCatalogSnapshot {
  // Cached catalog decoding is pure data work and must also run in local JVM unit tests.
  // kotlinx.serialization.json avoids Android's mockable org.json stubs in that environment.
  val root = runCatching { Json.parseToJsonElement(this) as? JsonObject }.getOrNull()
    ?: throw IllegalArgumentException("Cached cloud catalog must be a JSON object.")
  val cacheSchemaVersion = root.int("cacheSchemaVersion") ?: 0
  val models = root["models"] as? JsonArray ?: JsonArray(emptyList())
  val decoded = buildList {
    for (element in models) {
      val item = element as? JsonObject ?: continue
      val pricing = item["pricing"] as? JsonObject ?: JsonObject(emptyMap())
      val freeTier = pricing["freeTierEvidence"] as? JsonObject ?: JsonObject(emptyMap())
      val capabilities = item["capabilities"] as? JsonObject ?: JsonObject(emptyMap())
      fun modalities(key: String): Set<ModelModality> =
        capabilities[key].stringSet().mapNotNull { value ->
          runCatching { ModelModality.valueOf(value) }.getOrNull()
        }.toSet()

      val id = item.string("id")?.takeIf { it.isNotBlank() } ?: continue
      val hasLegacyProjection = cacheSchemaVersion < 2 && item["registryMetadata"] is JsonObject
      val pricingEvidenceSource = item.enumValue(
        "pricingEvidenceSource",
        CloudPricingEvidenceSource.PROVIDER_CATALOG,
      )
      val pricingObservedAt = when (pricingEvidenceSource) {
        CloudPricingEvidenceSource.REGISTRY -> pricing.long("observedAtEpochMillis")
        else -> item.long("pricingObservedAtEpochMillis")
          ?: pricing.long("observedAtEpochMillis")
          ?: root.long("fetchedAtEpochMillis")
      }
      val supportedMethods = item["supportedGenerationMethods"].stringSet()
      add(CloudModel(
        provider = provider,
        id = id,
        displayName = item.string("displayName") ?: id,
        providerCatalogObservedAtEpochMillis = item.long("providerCatalogObservedAtEpochMillis")
          ?: root.long("fetchedAtEpochMillis"),
        description = item.nullableString("description"),
        providerAttribution = item.nullableString("providerAttribution"),
        pricing = CloudModelPricing(
          classification = item.enumValue(pricing, "classification", PricingClass.UNKNOWN),
          inputUsdPerMillionTokens = pricing.double("inputUsdPerMillionTokens"),
          outputUsdPerMillionTokens = pricing.double("outputUsdPerMillionTokens"),
          notes = pricing.nullableString("notes"),
          sourceUrl = pricing.nullableString("sourceUrl"),
          requiresFundedAccount = pricing.boolean("requiresFundedAccount"),
          observedAtEpochMillis = pricing.long("observedAtEpochMillis"),
          freeTierEvidence = CloudFreeTierEvidence(
            availability = freeTier.enumValue("availability", CloudFreeTierAvailability.UNKNOWN),
            qualification = freeTier.nullableString("qualification"),
            sourceUrl = freeTier.nullableString("sourceUrl"),
            observedAtEpochMillis = freeTier.long("observedAtEpochMillis"),
            confidence = freeTier.nullableString("confidence"),
          ),
          pricingMode = pricing.nullableString("pricingMode"),
          currencyCode = pricing.nullableString("currencyCode") ?: "USD",
          otherRatesJson = pricing.nullableString("otherRatesJson"),
          effectiveFrom = pricing.nullableString("effectiveFrom"),
          effectiveUntil = pricing.nullableString("effectiveUntil"),
          evidenceConfidence = pricing.nullableString("evidenceConfidence"),
          sourceDetailsJson = pricing.nullableString("sourceDetailsJson"),
        ),
        pricingObservedAtEpochMillis = pricingObservedAt,
        pricingEvidenceSource = pricingEvidenceSource,
        capabilities = CloudModelCapabilities(
          inputModalities = modalities("inputModalities"),
          outputModalities = modalities("outputModalities"),
          streaming = capabilities.enumValue("streaming", CapabilitySupport.UNKNOWN),
          functionCalling = capabilities.enumValue("functionCalling", CapabilitySupport.UNKNOWN),
          structuredOutput = capabilities.enumValue("structuredOutput", CapabilitySupport.UNKNOWN),
          thinkingLevels = capabilities["thinkingLevels"].stringSet().mapNotNull { value ->
            runCatching { CloudThinkingLevel.valueOf(value) }.getOrNull()
          }.toSet(),
          contextWindowTokens = capabilities.long("contextWindowTokens"),
          maxOutputTokens = capabilities.long("maxOutputTokens"),
        ),
        availability = item.enumValue("availability", CloudModelAvailability.UNKNOWN),
        availabilityObservedAtEpochMillis = item.long("availabilityObservedAtEpochMillis")
          ?: root.long("fetchedAtEpochMillis"),
        supportedGenerationMethods = supportedMethods,
        generationMethodsReported = item.boolean("generationMethodsReported")
          ?: supportedMethods.isNotEmpty(),
        capabilitySourceUrl = item.nullableString("capabilitySourceUrl"),
        availabilitySourceUrl = item.nullableString("availabilitySourceUrl"),
        availabilityNotes = item.nullableString("availabilityNotes"),
        family = item.nullableString("family"),
        modelSeries = if (cacheSchemaVersion >= 2) {
          // Schema 2 stores the provider snapshot before Registry projection. Preserve every
          // nonblank provider-supplied value; recognition is not a provenance test.
          item.nullableString("modelSeries") ?: when (provider) {
            CloudProvider.GEMINI_DEVELOPER -> geminiModelSeries(id)
            CloudProvider.OPENROUTER -> openRouterModelSeries(id, item.string("displayName") ?: id)
          }
        } else when (provider) {
            CloudProvider.GEMINI_DEVELOPER -> geminiModelSeries(id)
            CloudProvider.OPENROUTER -> openRouterModelSeries(id, item.string("displayName") ?: id)
          },
        modelType = if (cacheSchemaVersion >= 2) {
          val cachedType = item.enumValue("modelType", CloudModelType.UNKNOWN)
          // Re-evaluate exact task-specific IDs added after this cache was written.
          if (provider == CloudProvider.OPENROUTER &&
            openRouterModelType(id, emptySet(), emptySet()) == CloudModelType.SPECIALIZED
          ) CloudModelType.SPECIALIZED else cachedType
        } else when (provider) {
          CloudProvider.GEMINI_DEVELOPER -> geminiModelType(id)
          CloudProvider.OPENROUTER -> openRouterModelType(id, modalities("inputModalities"), modalities("outputModalities"))
        },
        chatCompatibility = if (provider == CloudProvider.OPENROUTER) {
          // Recompute exact task-specific exclusions for catalogs cached by older app versions.
          openRouterChatCompatibility(id, modalities("inputModalities"), modalities("outputModalities"))
        } else {
          item.enumValue("chatCompatibility", CloudChatCompatibility.UNKNOWN)
        },
        registryMetadata = (item["registryMetadata"] as? JsonObject)?.toRegistryPickerMetadata(),
      ).let { model ->
        if (!hasLegacyProjection) model else model.copy(
          // Older cache entries persisted an enriched projection but did not record which fields
          // Registry filled. Remove only ambiguous fields; preserve catalog identity, pricing,
          // listing/availability facts, and all unaffected provider metadata.
          providerAttribution = when (provider) {
            CloudProvider.GEMINI_DEVELOPER -> null
            CloudProvider.OPENROUTER -> id.substringBefore('/').takeIf(String::isNotBlank)
          },
          capabilities = when (provider) {
            CloudProvider.GEMINI_DEVELOPER -> model.capabilities.copy(
              inputModalities = geminiInputModalities(id),
              outputModalities = geminiOutputModalities(id),
              streaming = geminiStreamingSupport(model.supportedGenerationMethods),
              functionCalling = geminiFunctionCallingSupport(id),
              structuredOutput = geminiStructuredOutputSupport(id),
              contextWindowTokens = null,
              maxOutputTokens = null,
            )
            CloudProvider.OPENROUTER -> model.capabilities.copy(
              inputModalities = emptySet(),
              outputModalities = emptySet(),
              streaming = CapabilitySupport.UNKNOWN,
              functionCalling = CapabilitySupport.UNKNOWN,
              structuredOutput = CapabilitySupport.UNKNOWN,
              contextWindowTokens = null,
              maxOutputTokens = null,
            )
          },
          family = if (provider == CloudProvider.GEMINI_DEVELOPER) geminiModelFamily(id) else null,
          modelSeries = when (provider) {
            CloudProvider.GEMINI_DEVELOPER -> geminiModelSeries(id)
            CloudProvider.OPENROUTER -> openRouterModelSeries(id, model.displayName)
          },
          modelType = if (provider == CloudProvider.GEMINI_DEVELOPER) geminiModelType(id) else CloudModelType.UNKNOWN,
          registryMetadata = null,
        )
      })
    }
  }
  return CloudCatalogSnapshot(
    provider = provider,
    models = decoded,
    fetchedAtEpochMillis = root.long("fetchedAtEpochMillis") ?: 0L,
    isStale = true,
    changeManifestId = root.nullableString("changeManifestId"),
  )
}

internal fun JsonObject.toRegistryPickerMetadata(): CloudRegistryPickerMetadata {
  val evidence = linkedMapOf<String, CloudRegistryFieldEvidence>()
  val array = this["fieldEvidence"] as? JsonArray ?: JsonArray(emptyList())
  for (element in array) {
    val item = element as? JsonObject ?: continue
    val field = item.string("field")?.takeIf(String::isNotBlank) ?: continue
    val sources = item["sources"].stringSet()
    evidence[field] = CloudRegistryFieldEvidence(
      item.string("status").orEmpty(),
      item.string("confidence").orEmpty(),
      sources.filter(String::isNotBlank),
      item.string("note").orEmpty(),
      item.long("observedAtEpochMillis")?.takeIf { it > 0L },
    )
  }
  return CloudRegistryPickerMetadata(
    stableRecordId = string("stableRecordId").orEmpty(),
    exactModelId = string("exactModelId"),
    confidence = string("confidence").orEmpty(),
    reviewStatus = string("reviewStatus").orEmpty(),
    catalogListingState = string("catalogListingState").orEmpty(),
    providerApiCapabilitiesJson = string("providerApiCapabilitiesJson").orEmpty(),
    galleryAdapterSupport = string("galleryAdapterSupport").orEmpty(),
    accountAccess = string("accountAccess").orEmpty(),
    observedAtEpochMillis = long("observedAtEpochMillis") ?: 0L,
    fieldEvidence = evidence,
    unresolvedFields = this["unresolvedFields"].stringSet().filter(String::isNotBlank).toSet(),
  )
}

private fun JsonObject.string(key: String): String? =
  (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.nullableString(key: String): String? =
  string(key)?.takeIf(String::isNotBlank)

private fun JsonObject.long(key: String): Long? =
  (this[key] as? JsonPrimitive)?.content?.toLongOrNull()

private fun JsonObject.int(key: String): Int? =
  (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

private fun JsonObject.double(key: String): Double? =
  (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.takeIf(Double::isFinite)

private fun JsonObject.boolean(key: String): Boolean? =
  (this[key] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()

private inline fun <reified T : Enum<T>> JsonObject.enumValue(key: String, fallback: T): T =
  string(key)?.let { value -> runCatching { enumValueOf<T>(value) }.getOrNull() } ?: fallback

private inline fun <reified T : Enum<T>> JsonObject.enumValue(
  parent: JsonObject,
  key: String,
  fallback: T,
): T = parent.enumValue(key, fallback)

private fun JsonElement?.stringSet(): Set<String> =
  (this as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet().orEmpty()

internal fun projectCloudCatalogWithRegistryFallback(
  snapshot: CloudCatalogSnapshot,
  registryInputs: List<CloudRegistryRecordInput>?,
): CloudCatalogSnapshot = registryInputs?.let {
  CloudRegistryPickerProjection.project(snapshot, it)
} ?: snapshot

private fun JSONObject.optNullableString(key: String): String? =
  if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

private fun JSONObject.optNullableDouble(key: String): Double? =
  if (!has(key) || isNull(key)) null else optDouble(key).takeIf { it.isFinite() }

private fun JSONObject.optNullableLong(key: String): Long? =
  if (!has(key) || isNull(key)) null else optLong(key)

private fun JSONObject.optNullableBoolean(key: String): Boolean? =
  if (!has(key) || isNull(key)) null else optBoolean(key)

private fun JsonObject.decimal(name: String): Double? =
  (this[name] as? JsonPrimitive)?.content?.toDoubleOrNull()

/** Provider modality metadata is explicit; absent or unknown values remain unreported. */
internal fun parseCloudModelModalities(values: Set<String>): Set<ModelModality> =
  values.mapNotNull { modality ->
    when (modality.lowercase()) {
      "text" -> ModelModality.TEXT
      "image" -> ModelModality.IMAGE
      "audio" -> ModelModality.AUDIO
      "video" -> ModelModality.VIDEO
      "file" -> ModelModality.FILE
      "embedding" -> ModelModality.EMBEDDING
      else -> null
    }
  }.toSet()

internal fun geminiStreamingSupport(methods: Set<String>): CapabilitySupport = when {
  "streamGenerateContent" in methods -> CapabilitySupport.SUPPORTED
  methods.isNotEmpty() -> CapabilitySupport.UNSUPPORTED
  else -> CapabilitySupport.UNKNOWN
}

internal fun geminiModelAvailability(
  modelId: String,
  methods: Set<String>,
  generationMethodsReported: Boolean,
): CloudModelAvailability {
  if (modelId.lowercase() in geminiDefinitivelyUnavailableIds) return CloudModelAvailability.UNAVAILABLE
  if (!generationMethodsReported) return CloudModelAvailability.UNKNOWN
  val relevantMethods = geminiRelevantMethods(modelId)
  if (relevantMethods != null) {
    if (methods.any { it in relevantMethods }) return CloudModelAvailability.AVAILABLE
    if (relevantMethods.isEmpty()) return CloudModelAvailability.UNKNOWN
    if (methods.isEmpty()) return CloudModelAvailability.UNAVAILABLE
    return CloudModelAvailability.UNKNOWN
  }
  if (methods.isEmpty()) return CloudModelAvailability.UNKNOWN
  return if (methods.any { it in geminiKnownGenerationMethods }) {
    CloudModelAvailability.AVAILABLE
  } else {
    CloudModelAvailability.UNKNOWN
  }
}

private val geminiKnownGenerationMethods = setOf(
  "generateContent", "streamGenerateContent", "embedContent", "predict", "predictLongRunning",
  "bidiGenerateContent", "bidiGenerateMusic",
)

private fun geminiRelevantMethods(modelId: String): Set<String>? {
  val id = modelId.lowercase()
  val content = setOf("generateContent", "streamGenerateContent")
  return when {
    id in geminiTextChatModelIds || id in geminiImageContentModelIds || id in geminiTtsModelIds -> content
    id in geminiOmniModelIds || id in geminiLyriaGeneratedAudioIds -> emptySet()
    id == "gemini-embedding-001" -> setOf("embedContent")
    id in geminiImagenModelIds || id in geminiVeoModelIds -> setOf("predict", "predictLongRunning")
    id in geminiLiveModelIds || id in geminiLiveTranslationModelIds -> setOf("bidiGenerateContent")
    id == "lyria-realtime-exp" -> setOf("bidiGenerateMusic")
    else -> null
  }
}

/** Modalities accepted by Gallery's current cloud chat attachment/request serializers. */
private val galleryCloudChatInputModalities = setOf(
  ModelModality.TEXT,
  ModelModality.IMAGE,
  ModelModality.AUDIO,
  ModelModality.VIDEO,
  ModelModality.FILE,
)

internal fun geminiChatCompatibility(
  modelId: String,
  methods: Set<String>,
): CloudChatCompatibility {
  val id = modelId.lowercase()
  // Gallery's current cloud chat adapter uses generateContent and renders textual
  // responses. It can additionally submit image/audio/video/PDF attachments, so those
  // documented input modalities qualify when the model can return text. Live/bidi,
  // TTS-only, embeddings, and media-only outputs need different response transports.
  if (id !in geminiTextChatModelIds && id !in geminiImageContentModelIds) {
    return if (geminiModelType(modelId) == CloudModelType.UNKNOWN) {
      CloudChatCompatibility.UNKNOWN
    } else {
      CloudChatCompatibility.SPECIALIZED
    }
  }
  if (methods.isEmpty()) return CloudChatCompatibility.UNKNOWN
  if ("generateContent" !in methods) return CloudChatCompatibility.UNKNOWN
  val hasGalleryChatWorkflow =
    ModelModality.TEXT in geminiInputModalities(modelId) &&
      geminiInputModalities(modelId).all { it in galleryCloudChatInputModalities } &&
      ModelModality.TEXT in geminiOutputModalities(modelId)
  return if (hasGalleryChatWorkflow) CloudChatCompatibility.CHAT_COMPATIBLE else CloudChatCompatibility.UNKNOWN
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
  "gemini-2.0-flash", "gemini-2.0-flash-lite",
  "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro",
  "gemini-3-flash-preview", "gemini-3-pro-preview",
  "gemini-3.1-flash-lite", "gemini-3.1-pro-preview",
  "gemini-3.5-flash", "gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-3.7-flash", "gemini-3.8-flash",
)

private val geminiImageContentModelIds = setOf(
  "gemini-2.5-flash-image", "gemini-3.1-flash-image", "gemini-3.1-flash-lite-image",
  "gemini-3-pro-image", "gemini-nano-banana-3", "gemini-nano-banana-2.1",
  "gemini-nano-banana-2", "gemini-nano-banana-2-lite",
)

private val geminiImagenModelIds = setOf(
  "imagen-4.0-generate-001", "imagen-4.0-fast-generate-001", "imagen-4.0-ultra-generate-001",
)

private val geminiVeoModelIds = setOf(
  "veo-2.0-generate-001", "veo-3.0-generate-001", "veo-3.0-fast-generate-001",
  "veo-3.0-generate-preview", "veo-3.0-fast-generate-preview",
  "veo-3.1-generate-preview", "veo-3.1-fast-generate-preview", "veo-3.1-lite-generate-preview",
)

private val geminiOmniModelIds = setOf("gemini-omni-1.2-flash", "gemini-omni-1.1-flash")

private val geminiTtsModelIds = setOf(
  "gemini-2.5-flash-preview-tts", "gemini-2.5-pro-preview-tts", "gemini-3.1-flash-tts-preview",
  "gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts",
)

private val geminiLiveModelIds = setOf(
  "gemini-3.1-flash-live-preview", "gemini-3.8-live", "gemini-3.8-live-extended-thinking", "gemini-4-live",
)

private val geminiLiveTranslationModelIds = setOf("gemini-3.5-live-translate-preview", "gemini-4-live-translate")

private val geminiLyriaGeneratedAudioIds = setOf("lyria-3.5", "lyria-3-clip-preview", "lyria-3-pro-preview")

private val geminiDefinitivelyUnavailableIds = setOf(
  "gemini-2.0-flash", "gemini-2.0-flash-001", "gemini-2.0-flash-exp",
  "gemini-2.0-flash-lite", "gemini-2.0-flash-lite-001",
  "gemini-2.0-flash-preview-image-generation", "gemini-2.0-flash-lite-preview",
  "gemini-2.0-flash-lite-preview-02-05", "gemini-2.0-flash-thinking-exp",
  "gemini-2.0-flash-thinking-exp-01-21", "gemini-2.0-flash-thinking-exp-1219",
  "gemini-2.0-pro-exp", "gemini-2.0-pro-exp-02-05", "gemini-2.0-flash-exp-image-generation",
  "gemini-2.5-flash-preview-05-20", "gemini-2.5-flash-preview-09-2025",
  "gemini-2.5-flash-lite-preview-06-17", "gemini-2.5-flash-lite-preview-09-2025",
  "gemini-2.5-flash-image-preview", "gemini-2.5-pro-preview-03-25",
  "gemini-2.5-pro-preview-05-06", "gemini-2.5-pro-preview-06-05",
  "gemini-3.1-flash-lite-preview", "gemini-3-pro-preview", "imagen-3.0-generate-002",
  "imagen-4.0-generate-preview-06-06", "imagen-4.0-ultra-generate-preview-06-06",
  "imagen-4.0-generate-001", "imagen-4.0-fast-generate-001", "imagen-4.0-ultra-generate-001",
  "veo-2.0-generate-001", "veo-3.0-generate-001", "veo-3.0-fast-generate-001",
  "veo-3.0-generate-preview", "veo-3.0-fast-generate-preview",
  "veo-3.1-generate-preview", "veo-3.1-fast-generate-preview", "veo-3.1-lite-generate-preview",
)

internal fun geminiModelType(modelId: String): CloudModelType {
  val id = modelId.lowercase()
  if (id in geminiTextChatModelIds) {
    return cloudModelTypeFromModalities(geminiInputModalities(id), geminiOutputModalities(id))
  }
  return when {
    id == "gemini-embedding-001" -> CloudModelType.EMBEDDING
    id in geminiImageGenerationModelIds -> CloudModelType.IMAGE
    id in geminiVideoModelIds -> CloudModelType.VIDEO
    id in geminiAudioModelIds -> CloudModelType.AUDIO
    id in geminiSpecializedModelIds -> CloudModelType.SPECIALIZED
    else -> CloudModelType.UNKNOWN
  }
}

internal fun geminiOutputModalities(modelId: String): Set<ModelModality> = when (modelId.lowercase()) {
  in geminiTextChatModelIds -> setOf(ModelModality.TEXT)
  "gemini-embedding-001" -> setOf(ModelModality.EMBEDDING)
  "gemini-2.5-flash-image", "gemini-3.1-flash-image", "gemini-3.1-flash-lite-image",
  "gemini-3-pro-image", "gemini-nano-banana-3", "gemini-nano-banana-2.1",
  "gemini-nano-banana-2", "gemini-nano-banana-2-lite" -> setOf(ModelModality.IMAGE, ModelModality.TEXT)
  "imagen-4.0-generate-001", "imagen-4.0-fast-generate-001", "imagen-4.0-ultra-generate-001" ->
    setOf(ModelModality.IMAGE)
  "veo-2.0-generate-001", "veo-3.0-generate-001", "veo-3.0-fast-generate-001",
  "veo-3.0-generate-preview", "veo-3.0-fast-generate-preview",
  "veo-3.1-generate-preview", "veo-3.1-fast-generate-preview", "veo-3.1-lite-generate-preview" ->
    setOf(ModelModality.VIDEO, ModelModality.AUDIO)
  "lyria-realtime-exp", "lyria-3.5", "lyria-3-clip-preview", "lyria-3-pro-preview" ->
    setOf(ModelModality.AUDIO, ModelModality.TEXT)
  "gemini-2.5-flash-preview-tts", "gemini-2.5-pro-preview-tts", "gemini-3.1-flash-tts-preview",
  "gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts" -> setOf(ModelModality.AUDIO)
  "gemini-3.1-flash-live-preview", "gemini-3.8-live", "gemini-3.8-live-extended-thinking",
  "gemini-4-live" -> setOf(ModelModality.TEXT, ModelModality.AUDIO)
  "gemini-3.5-live-translate-preview", "gemini-4-live-translate" -> setOf(ModelModality.AUDIO, ModelModality.TEXT)
  "gemini-omni-1.2-flash", "gemini-omni-1.1-flash" -> setOf(ModelModality.VIDEO, ModelModality.AUDIO, ModelModality.TEXT)
  else -> emptySet()
}

internal fun openRouterModelType(
  input: Set<ModelModality>,
  output: Set<ModelModality>,
): CloudModelType = cloudModelTypeFromModalities(input, output)

/** Exact task-specific model IDs override transport modalities when the product is not general chat. */
internal fun openRouterModelType(
  modelId: String,
  input: Set<ModelModality>,
  output: Set<ModelModality>,
): CloudModelType = if (modelId.trim().lowercase().removeSuffix(":free").removeSuffix(":nitro") in openRouterTaskSpecificModelIds) {
  CloudModelType.SPECIALIZED
} else {
  openRouterModelType(input, output)
}

private val openRouterTaskSpecificModelIds = setOf(
  // Exact coding-model ID; other Qwen Coder variants remain classified from their own evidence.
  "qwen/qwen3-coder",
  "qwen/qwen2.5-coder-32b-instruct",
  "qwen/qwen2.5-coder-7b-instruct",
  "qwen/qwen2.5-coder-3b-instruct",
  // Safety classifiers are task-specific moderation models, not general-purpose chat endpoints.
  "openai/gpt-oss-safeguard-20b", "meta-llama/llama-guard-4-12b",
  // Schema-constrained endpoints require response_format, which Gallery's ordinary chat
  // request does not currently provide.
  "inference-net/schematron-v2-small", "inference-net/schematron-v2-turbo",
  // Exact purpose-built models and router/aggregator endpoints from the audited Registry.
  "scaledown/toolcall", "scaledown/summarize", "scaledown/extract",
  "tencent/hy-mt2-1.8b", "tencent/hy-mt2-30b-a3b", "tencent/hy-mt2-7b",
  "relace/relace-search", "perplexity/sonar-pro-search", "perplexity/sonar-deep-research",
  "openrouter/auto", "openrouter/auto-code", "openrouter/auto-beta", "openrouter/fusion",
  "openrouter/pareto-code", "openrouter/free", "typesafe/jev-router", "nvidia/switchyard",
)

internal fun cloudModelTypeFromModalities(
  input: Set<ModelModality>,
  output: Set<ModelModality>,
): CloudModelType {
  if (ModelModality.EMBEDDING in input || ModelModality.EMBEDDING in output) {
    return CloudModelType.EMBEDDING
  }

  // Explicit text input and output establish a conversational workflow. Additional media
  // capabilities make that workflow multimodal; they must not turn it into a media generator.
  if (ModelModality.TEXT in input && ModelModality.TEXT in output) {
    val nonTextInputs = input - ModelModality.TEXT
    val nonTextOutputs = output - ModelModality.TEXT
    return if (nonTextInputs.isEmpty() && nonTextOutputs.isEmpty()) {
      CloudModelType.TEXT
    } else {
      CloudModelType.MULTIMODAL
    }
  }

  // Media input with text output is a multimodal understanding workflow, not a
  // media-only generator. Check this before the output-first specialized classifications.
  if (ModelModality.TEXT in output &&
    input.any { it != ModelModality.TEXT && it != ModelModality.EMBEDDING }
  ) {
    return CloudModelType.MULTIMODAL
  }

  // Without a text-in/text-out conversation workflow, media output/input identifies a
  // specialized generation or processing task.
  if (ModelModality.VIDEO in output) return CloudModelType.VIDEO
  if (ModelModality.IMAGE in output) return CloudModelType.IMAGE
  if (ModelModality.AUDIO in output) return CloudModelType.AUDIO
  if (ModelModality.TEXT !in input && ModelModality.VIDEO in input) return CloudModelType.VIDEO
  if (ModelModality.TEXT !in input && ModelModality.IMAGE in input) return CloudModelType.IMAGE
  if (ModelModality.TEXT !in input && ModelModality.AUDIO in input) return CloudModelType.AUDIO
  if (input.isNotEmpty() || output.isNotEmpty()) return CloudModelType.SPECIALIZED
  return CloudModelType.UNKNOWN
}

private val geminiImageGenerationModelIds = setOf(
  "gemini-2.5-flash-image", "gemini-3.1-flash-image", "gemini-3.1-flash-lite-image",
  "gemini-3-pro-image", "gemini-nano-banana-3", "gemini-nano-banana-2.1",
  "gemini-nano-banana-2", "gemini-nano-banana-2-lite",
  "imagen-4.0-generate-001", "imagen-4.0-fast-generate-001", "imagen-4.0-ultra-generate-001",
)

private val geminiVideoModelIds = geminiVeoModelIds + setOf("gemini-omni-1.2-flash", "gemini-omni-1.1-flash")

private val geminiAudioModelIds = setOf(
  "lyria-realtime-exp", "lyria-3.5", "lyria-3-clip-preview", "lyria-3-pro-preview",
  "gemini-2.5-flash-preview-tts", "gemini-2.5-pro-preview-tts", "gemini-3.1-flash-tts-preview",
  "gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts",
)

private val geminiSpecializedModelIds = setOf(
  "aqa",
  "gemini-3.1-flash-live-preview", "gemini-3.5-live-translate-preview",
  "gemini-3.8-live", "gemini-3.8-live-extended-thinking", "gemini-4-live", "gemini-4-live-translate",
)

internal fun isCloudCatalogCredentialCurrent(requestedKey: String, currentKey: String?): Boolean =
  currentKey == requestedKey

/** Conservative pricing classification: missing or invalid rates are Unknown, never Free. */
internal fun classifyOpenRouterPricing(inputPrice: Double?, outputPrice: Double?): PricingClass {
  if (inputPrice == null || outputPrice == null || inputPrice < 0.0 || outputPrice < 0.0) {
    return PricingClass.UNKNOWN
  }
  if (!inputPrice.isFinite() || !outputPrice.isFinite()) return PricingClass.UNKNOWN
  return if (inputPrice == 0.0 && outputPrice == 0.0) PricingClass.FREE else PricingClass.PAID
}


/**
 * Gemini models.list omits advanced capability fields. These explicit model-ID entries are
 * sourced from the public Gemini model and function-calling documentation. Unknown/new IDs stay
 * UNKNOWN; do not infer support from a family prefix or generateContent availability.
 */
internal fun geminiFunctionCallingSupport(modelId: String): CapabilitySupport = when (modelId.lowercase()) {
  "gemini-3.8-flash", "gemini-3.7-flash", "gemini-3.6-flash", "gemini-3.5-flash", "gemini-3.5-flash-lite",
  "gemini-3.1-flash-lite", "gemini-3.1-pro-preview", "gemini-3-flash-preview",
  "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro", "gemini-2.0-flash",
  "gemini-2.0-flash-lite", "gemini-3.1-flash-live-preview", "gemini-3.8-live",
  "gemini-3.8-live-extended-thinking", "gemini-4-live" -> CapabilitySupport.SUPPORTED
  "gemini-2.5-flash-image", "gemini-3.1-flash-image", "gemini-3.1-flash-lite-image",
  "gemini-3-pro-image", "gemini-nano-banana-3", "gemini-nano-banana-2.1",
  "gemini-3.5-live-translate-preview", "gemini-4-live-translate",
  "gemini-2.5-flash-preview-tts", "gemini-2.5-pro-preview-tts", "gemini-3.1-flash-tts-preview",
  "gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts" -> CapabilitySupport.UNSUPPORTED
  else -> CapabilitySupport.UNKNOWN
}

/**
 * Provider capability and Gallery transport compatibility are separate facts. The current
 * Gemini inference source uses generateContent/streamGenerateContent, not the Live API's
 * bidirectional WebSocket transport. Live-only models therefore cannot expose Agent tools here.
 */
internal fun CloudModel.supportsGalleryGenerateContentAdapter(): Boolean =
  CloudCapabilityDiscoveryEngine().discover(this, CloudOperation.TEXT_CONVERSATION).eligible

/** Function calling requires exact-model evidence plus a complete tested Gallery tool adapter. */
internal fun CloudModel.supportsGalleryFunctionCallingAdapter(): Boolean =
  CloudCapabilityDiscoveryEngine()
    .discoverInterface(this, CloudGalleryInterface.AGENT_CHAT)
    .eligible

/** Stable documented structured-output subset; unsupported is not inferred for other IDs. */
internal fun geminiStructuredOutputSupport(modelId: String): CapabilitySupport = when (modelId.lowercase()) {
  "gemini-3.8-flash", "gemini-3.7-flash", "gemini-3.6-flash", "gemini-3.5-flash", "gemini-3.5-flash-lite",
  "gemini-3.1-flash-lite", "gemini-3.1-pro-preview", "gemini-3-flash-preview",
  "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro", "gemini-2.0-flash",
  "gemini-2.0-flash-lite" -> CapabilitySupport.SUPPORTED
  "gemini-2.5-flash-image", "gemini-3.1-flash-image", "gemini-3.1-flash-lite-image",
  "gemini-3-pro-image", "gemini-nano-banana-3", "gemini-nano-banana-2.1",
  "gemini-3.1-flash-live-preview", "gemini-3.8-live", "gemini-3.8-live-extended-thinking",
  "gemini-4-live", "gemini-3.5-live-translate-preview", "gemini-4-live-translate",
  "gemini-2.5-flash-preview-tts", "gemini-3.1-flash-tts-preview",
  "gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts" -> CapabilitySupport.UNSUPPORTED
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
  "gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash", "gemini-3.5-flash-lite",
  "gemini-3-flash-preview" -> setOf(
    ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO,
    ModelModality.VIDEO, ModelModality.FILE,
  )
  "gemini-3.1-flash-lite", "gemini-3.1-pro-preview", "gemini-3-pro-preview" -> setOf(
    ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO,
    ModelModality.VIDEO, ModelModality.FILE,
  )
  "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro" -> setOf(
    ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO,
    ModelModality.VIDEO, ModelModality.FILE,
  )
  "gemini-2.0-flash", "gemini-2.0-flash-lite" -> setOf(
    ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO,
  )
  "gemini-2.5-flash-image", "gemini-3.1-flash-image", "gemini-3.1-flash-lite-image",
  "gemini-3-pro-image", "gemini-nano-banana-3", "gemini-nano-banana-2.1",
  "gemini-nano-banana-2", "gemini-nano-banana-2-lite" -> setOf(
    ModelModality.TEXT, ModelModality.IMAGE, ModelModality.VIDEO, ModelModality.FILE,
  )
  "imagen-4.0-generate-001", "imagen-4.0-fast-generate-001", "imagen-4.0-ultra-generate-001" ->
    setOf(ModelModality.TEXT)
  "veo-2.0-generate-001", "veo-3.0-generate-001", "veo-3.0-fast-generate-001",
  "veo-3.0-generate-preview", "veo-3.0-fast-generate-preview",
  "veo-3.1-generate-preview", "veo-3.1-fast-generate-preview", "veo-3.1-lite-generate-preview" ->
    setOf(ModelModality.TEXT, ModelModality.IMAGE)
  "lyria-realtime-exp" -> setOf(ModelModality.TEXT)
  "lyria-3.5", "lyria-3-clip-preview", "lyria-3-pro-preview" ->
    setOf(ModelModality.TEXT, ModelModality.IMAGE)
  "gemini-2.5-flash-preview-tts", "gemini-2.5-pro-preview-tts", "gemini-3.1-flash-tts-preview",
  "gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts" -> setOf(ModelModality.TEXT)
  "gemini-3.1-flash-live-preview", "gemini-3.8-live", "gemini-3.8-live-extended-thinking" ->
    setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO)
  "gemini-4-live" -> setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO)
  "gemini-3.5-live-translate-preview", "gemini-4-live-translate" -> setOf(ModelModality.AUDIO)
  "gemini-omni-1.2-flash", "gemini-omni-1.1-flash" ->
    setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.VIDEO)
  "gemini-embedding-001" -> setOf(ModelModality.TEXT)
  else -> emptySet()
}

internal fun geminiCapabilitySourceUrl(modelId: String): String? = when (modelId.lowercase()) {
  "gemini-embedding-001" -> "https://aistudio.google.com/docs/models/gemini-embedding-001"
  "gemini-2.0-flash" -> "https://aistudio.google.com/docs/models/gemini-2.0-flash"
  "gemini-2.0-flash-lite" -> "https://aistudio.google.com/docs/models/gemini-2.0-flash-lite"
  "gemini-2.5-flash" -> "https://aistudio.google.com/docs/models/gemini-2.5-flash"
  "gemini-2.5-flash-lite" -> "https://aistudio.google.com/docs/models/gemini-2.5-flash-lite"
  "gemini-2.5-pro" -> "https://aistudio.google.com/docs/models/gemini-2.5-pro"
  "imagen-3.0-generate-002" -> "https://aistudio.google.com/docs/imagen"
  "imagen-4.0-generate-001", "imagen-4.0-fast-generate-001", "imagen-4.0-ultra-generate-001" ->
    "https://aistudio.google.com/docs/models/imagen"
  "gemini-3-pro-preview" -> "https://aistudio.google.com/docs/models/gemini-3-pro-preview"
  "gemini-3-pro-image" -> "https://aistudio.google.com/docs/models/gemini-3-pro-image"
  "gemini-omni-1.2-flash", "gemini-omni-1.1-flash" -> "https://aistudio.google.com/docs/models/gemini-omni-flash"
  "gemini-2.5-flash-image" -> "https://aistudio.google.com/docs/models/gemini-2.5-flash-image"
  "gemini-3.1-flash-image" -> "https://aistudio.google.com/docs/models/gemini-3.1-flash-image"
  "gemini-3.1-flash-lite-image" -> "https://aistudio.google.com/docs/models/gemini-3.1-flash-lite-image"
  "gemini-nano-banana-3" -> "https://aistudio.google.com/docs/models/gemini-nano-banana-3"
  "gemini-nano-banana-2.1" -> "https://aistudio.google.com/docs/models/gemini-nano-banana-2.1"
  "gemini-3-flash-preview" -> "https://aistudio.google.com/docs/models/gemini-3-flash-preview"
  "gemini-3.1-flash-lite" -> "https://aistudio.google.com/docs/models/gemini-3.1-flash-lite"
  "gemini-3.1-pro-preview" -> "https://aistudio.google.com/docs/models/gemini-3.1-pro-preview"
  "gemini-3.1-flash-live-preview" -> "https://aistudio.google.com/docs/models/gemini-3.1-flash-live-preview"
  "gemini-3.5-live-translate-preview" -> "https://aistudio.google.com/docs/models/gemini-3.5-live-translate-preview"
  "gemini-4-live-translate" -> "https://aistudio.google.com/docs/models/gemini-4-live-translate"
  "gemini-2.5-flash-preview-tts" -> "https://aistudio.google.com/docs/models/gemini-2.5-flash-preview-tts"
  "gemini-2.5-pro-preview-tts" -> "https://aistudio.google.com/docs/models/gemini-2.5-pro-preview-tts"
  "gemini-3.1-flash-tts-preview" -> "https://aistudio.google.com/docs/models/gemini-3.1-flash-tts-preview"
  "gemini-3.8-live" -> "https://aistudio.google.com/docs/models/gemini-3.8-live"
  "gemini-3.8-live-extended-thinking" -> "https://aistudio.google.com/docs/models/gemini-3.8-live-extended-thinking"
  "gemini-4-live" -> "https://aistudio.google.com/docs/models/gemini-4-live"
  "gemini-3.5-flash-lite" -> "https://aistudio.google.com/docs/models/gemini-3.5-flash-lite"
  "gemini-3.8-flash-tts" -> "https://aistudio.google.com/docs/models/gemini-3.8-flash-tts"
  "gemini-3.8-flash-lite-tts" -> "https://aistudio.google.com/docs/models/gemini-3.8-flash-lite-tts"
  "veo-2.0-generate-001" -> "https://aistudio.google.com/docs/models/veo-2.0-generate-001"
  "veo-3.1-generate-preview", "veo-3.1-fast-generate-preview", "veo-3.1-lite-generate-preview" ->
    "https://aistudio.google.com/docs/models/veo-3.1-generate-preview"
  "gemini-3.5-flash" -> "https://aistudio.google.com/docs/models/gemini-3.5-flash"
  "gemini-3.6-flash" -> "https://aistudio.google.com/docs/models/gemini-3.6-flash"
  "gemini-3.7-flash" -> "https://aistudio.google.com/docs/models/gemini-3.7-flash"
  "gemini-3.8-flash" -> "https://aistudio.google.com/docs/models/gemini-3.8-flash"
  else -> null
}

internal fun geminiAvailabilityNotes(
  modelId: String,
  methods: Set<String>,
  generationMethodsReported: Boolean,
): String? {
  val id = modelId.lowercase()
  if (id in geminiDefinitivelyUnavailableIds) {
    return "Google's Gemini API documentation marks this exact model ID as shut down."
  }
  if (!generationMethodsReported) {
    return "The catalog omitted supportedGenerationMethods; model-list presence alone does not establish availability."
  }
  val relevantMethods = geminiRelevantMethods(modelId)
  if (relevantMethods != null && methods.none { it in relevantMethods }) {
    return if (methods.isEmpty() && relevantMethods.isNotEmpty()) {
      "Google explicitly reported no supported generation methods for this model's documented provider workflow."
    } else {
      "The reported methods do not establish availability for this model's documented provider workflow; classification remains unknown."
    }
  }
  if (methods.isEmpty()) {
    return "The catalog reported no generation methods; the documented workflow is not represented by the methods list, so availability remains unknown."
  }
  if (relevantMethods == null && methods.none { it in geminiKnownGenerationMethods }) {
    return "The reported methods do not establish a supported Gemini generation workflow; availability remains unknown."
  }
  return when (id) {
    "gemini-2.5-flash" ->
      "Deprecated endpoint; effective December 1, 2026, Google automatically routes API requests to gemini-3.5-flash-lite."
    "gemini-2.5-pro" ->
      "Deprecated endpoint; effective December 1, 2026, Google automatically routes API requests to gemini-3.8-flash."
    "gemini-2.5-flash-lite" -> "Legacy model; Google limits API access to users who actively used it in the past."
    "gemini-3.5-flash", "gemini-3.7-flash" ->
      "Deprecated model; Google documents automatic API routing to a newer model."
    "gemini-3.1-flash-live-preview" -> "Legacy Live API preview; see Google's model documentation for current migration guidance."
    "gemini-3.5-live-translate-preview" -> "Previous-generation Live translation preview; see Google's model documentation for current migration guidance."
    "gemini-3.1-flash-tts-preview" -> "Legacy TTS preview; see Google's model documentation for current migration guidance."
    else -> null
  }
}

internal fun geminiAvailabilitySourceUrl(modelId: String, generationMethodsReported: Boolean): String? = when {
  modelId.lowercase() in geminiDefinitivelyUnavailableIds ->
    "https://aistudio.google.com/docs/deprecations"
  generationMethodsReported -> "https://aistudio.google.com/api-reference/models/list-models"
  else -> geminiCapabilitySourceUrl(modelId)
}

/** Gallery chat accepts its supported input modalities and currently renders text output. */
internal fun openRouterChatCompatibility(
  modelId: String,
  inputModalities: Set<ModelModality>,
  outputModalities: Set<ModelModality>,
): CloudChatCompatibility {
  // Exact task-specific classifications take precedence over generic transport modalities.
  if (openRouterModelType(modelId, inputModalities, outputModalities) == CloudModelType.SPECIALIZED) {
    return CloudChatCompatibility.SPECIALIZED
  }
  return when {
    // Gallery always sends a text prompt and can attach image/audio/video/PDF inputs.
    // Response adapters currently expose text/tool calls, not generated image/audio/video
    // payloads, so both text input and a textual output path are required.
    ModelModality.TEXT in inputModalities &&
      inputModalities.all { it in galleryCloudChatInputModalities } &&
      ModelModality.TEXT in outputModalities -> CloudChatCompatibility.CHAT_COMPATIBLE
    inputModalities.isNotEmpty() || outputModalities.isNotEmpty() -> CloudChatCompatibility.SPECIALIZED
    else -> CloudChatCompatibility.UNKNOWN
  }
}
