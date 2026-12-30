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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Adds dedicated Images API evidence to OpenRouter chat models and adds image-only models that are
 * absent from the Chat Completions catalog. This projection is used only by the Ask Image picker.
 */
object OpenRouterImageCatalogProjection {
  fun mergeModels(
    chatModels: List<CloudModel>,
    snapshot: OpenRouterImageCatalogSnapshot?,
  ): List<CloudModel> {
    if (snapshot == null) return chatModels
    val imageModels = snapshot.models.associateBy { it.id }
    val enriched = chatModels.map { model ->
      if (model.provider != CloudProvider.OPENROUTER) model
      else imageModels[model.id]?.let { enrichExistingModel(model, it, snapshot) } ?: model
    }
    val existingIds = chatModels.filter { it.provider == CloudProvider.OPENROUTER }.map { it.id }.toSet()
    val imageOnly = snapshot.models.filterNot { it.id in existingIds }.map { toCloudModel(it, snapshot) }
      .sortedBy { it.displayName.lowercase(Locale.ROOT) }
    return (enriched + imageOnly).distinctBy { it.provider to it.id }
  }

  fun imageApiEvidenceJson(
    model: OpenRouterImageModel,
    snapshot: OpenRouterImageCatalogSnapshot,
  ): JsonObject = buildJsonObject {
    put("catalog_url", snapshot.sourceUrl)
    put("model_id", model.id)
    put("endpoint_path", model.endpointPath?.let { JsonPrimitive(it) } ?: JsonNull)
    put("retrieved_at_epoch_millis", snapshot.retrievedAtEpochMillis)
    put("is_stale", snapshot.isStale)
    put("input_modalities", modalityArray(model.inputModalities))
    put("output_modalities", modalityArray(model.outputModalities))
    put("supported_parameters", stringArray(model.supportedParameters))
    put("max_reference_images", model.maxReferenceImages)
    put("endpoint_fetch_error", model.endpointFetchError?.let { JsonPrimitive(it) } ?: JsonNull)
    put("provider_endpoints", buildJsonArray {
      model.providerEndpoints.forEach { endpoint ->
        add(buildJsonObject {
          put("provider_name", endpoint.providerName)
          put("provider_slug", endpoint.providerSlug)
          put("provider_tag", endpoint.providerTag?.let { JsonPrimitive(it) } ?: JsonNull)
          put("input_modalities", modalityArray(endpoint.inputModalities))
          put("output_modalities", modalityArray(endpoint.outputModalities))
          put("supported_parameters", stringArray(endpoint.supportedParameters))
          put("max_reference_images", endpoint.maxReferenceImages)
          put("min_reference_images", endpoint.minReferenceImages)
          put("input_image_role", endpoint.inputImageRole?.let { JsonPrimitive(it) } ?: JsonNull)
          putJsonObject("image_input_constraints") {
            put("formats", stringArray(endpoint.imageInputConstraints.formats))
            endpoint.imageInputConstraints.maxContentSizeBytes?.let {
              put("max_content_size_bytes", it)
            }
            endpoint.imageInputConstraints.maxTotalContentSizeBytes?.let {
              put("max_total_content_size_bytes", it)
            }
            endpoint.imageInputConstraints.minSideLength?.let { put("min_side_length", it) }
            endpoint.imageInputConstraints.maxSideLength?.let { put("max_side_length", it) }
            endpoint.imageInputConstraints.maxPixels?.let { put("max_pixels", it) }
          }
          put("supports_streaming", endpoint.supportsStreaming)
          put("pricing", buildJsonArray {
            endpoint.prices.forEach { price ->
              add(buildJsonObject {
                put("billable", price.billable)
                put("unit", price.unit)
                put("cost_usd", price.costUsd)
              })
            }
          })
        })
      }
    })
  }

  private fun enrichExistingModel(
    base: CloudModel,
    imageModel: OpenRouterImageModel,
    snapshot: OpenRouterImageCatalogSnapshot,
  ): CloudModel {
    val imageApi = imageApiEvidenceJson(imageModel, snapshot)
    val mergedApiCapabilities = mergeApiCapabilities(
      base.registryMetadata?.providerApiCapabilitiesJson,
      imageApi,
    )
    val metadata = base.registryMetadata?.let { existing ->
      existing.copy(
        exactModelId = existing.exactModelId ?: base.id,
        providerApiCapabilitiesJson = mergedApiCapabilities,
        fieldEvidence = existing.fieldEvidence + imageFieldEvidence(imageModel, snapshot),
      )
    } ?: newRegistryMetadata(imageModel, snapshot, mergedApiCapabilities)
    val hasVerifiedImageRoute = imageModel.providerEndpoints.isNotEmpty()
    val pricing = if (hasVerifiedImageRoute) imagePricing(imageModel, snapshot) else base.pricing
    return base.copy(
      providerCatalogObservedAtEpochMillis = maxOf(
        base.providerCatalogObservedAtEpochMillis ?: 0L,
        snapshot.retrievedAtEpochMillis,
      ),
      pricing = pricing,
      pricingObservedAtEpochMillis = if (hasVerifiedImageRoute) {
        snapshot.retrievedAtEpochMillis
      } else {
        base.pricingObservedAtEpochMillis
      },
      pricingEvidenceSource = if (hasVerifiedImageRoute) {
        CloudPricingEvidenceSource.PROVIDER_CATALOG
      } else {
        base.pricingEvidenceSource
      },
      availability = base.availability,
      availabilityObservedAtEpochMillis = base.availabilityObservedAtEpochMillis,
      availabilitySourceUrl = base.availabilitySourceUrl,
      availabilityNotes = base.availabilityNotes,
      capabilitySourceUrl = base.capabilitySourceUrl ?: snapshot.sourceUrl,
      modelType = if (base.modelType == CloudModelType.UNKNOWN) CloudModelType.IMAGE else base.modelType,
      registryMetadata = metadata,
    )
  }

  private fun toCloudModel(
    imageModel: OpenRouterImageModel,
    snapshot: OpenRouterImageCatalogSnapshot,
  ): CloudModel {
    val apiCapabilities = mergeApiCapabilities(null, imageApiEvidenceJson(imageModel, snapshot))
    val pricing = imagePricing(imageModel, snapshot)
    return CloudModel(
      provider = CloudProvider.OPENROUTER,
      id = imageModel.id,
      displayName = imageModel.name,
      providerCatalogObservedAtEpochMillis = snapshot.retrievedAtEpochMillis,
      description = imageModel.description,
      providerAttribution = "OpenRouter Images API",
      pricing = pricing,
      pricingObservedAtEpochMillis = snapshot.retrievedAtEpochMillis,
      pricingEvidenceSource = CloudPricingEvidenceSource.PROVIDER_CATALOG,
      capabilities = CloudModelCapabilities(
        inputModalities = imageModel.inputModalities,
        outputModalities = imageModel.outputModalities,
        streaming = CapabilitySupport.UNSUPPORTED,
        functionCalling = CapabilitySupport.UNSUPPORTED,
        structuredOutput = CapabilitySupport.UNSUPPORTED,
      ),
      availability = if (imageModel.providerEndpoints.isNotEmpty()) {
        CloudModelAvailability.AVAILABLE
      } else {
        CloudModelAvailability.UNKNOWN
      },
      availabilityObservedAtEpochMillis = snapshot.retrievedAtEpochMillis,
      supportedGenerationMethods = emptySet(),
      generationMethodsReported = false,
      capabilitySourceUrl = snapshot.sourceUrl,
      availabilitySourceUrl = imageModel.endpointPath?.let { "https://openrouter.ai$it" }
        ?: snapshot.sourceUrl,
      availabilityNotes = imageModel.endpointFetchError
        ?: "Dedicated Images API model; not a Chat Completions model unless separately listed there.",
      modelType = CloudModelType.IMAGE,
      chatCompatibility = CloudChatCompatibility.SPECIALIZED,
      registryMetadata = newRegistryMetadata(imageModel, snapshot, apiCapabilities),
    )
  }

  private fun newRegistryMetadata(
    model: OpenRouterImageModel,
    snapshot: OpenRouterImageCatalogSnapshot,
    apiCapabilitiesJson: String,
  ) = CloudRegistryPickerMetadata(
    stableRecordId = "openrouter-images:" + model.id,
    exactModelId = model.id,
    confidence = "VERIFIED",
    reviewStatus = "VERIFIED",
    catalogListingState = "LISTED",
    providerApiCapabilitiesJson = apiCapabilitiesJson,
    galleryAdapterSupport = "IMPLEMENTED_NOT_FULLY_TESTED",
    accountAccess = "UNKNOWN",
    observedAtEpochMillis = snapshot.retrievedAtEpochMillis,
    fieldEvidence = imageFieldEvidence(model, snapshot),
    unresolvedFields = emptySet(),
  )

  private fun imageFieldEvidence(
    model: OpenRouterImageModel,
    snapshot: OpenRouterImageCatalogSnapshot,
  ): Map<String, CloudRegistryFieldEvidence> {
    val source = listOf(snapshot.sourceUrl)
    val endpointSource = model.endpointPath?.let { "https://openrouter.ai$it" }
    fun verified(note: String, sources: List<String> = source) = CloudRegistryFieldEvidence(
      status = "VERIFIED",
      confidence = "HIGH",
      sources = sources,
      note = note,
      observedAtEpochMillis = snapshot.retrievedAtEpochMillis,
    )
    return mapOf(
      "canonical_model_id" to verified("Exact model ID " + model.id + " from OpenRouter's dedicated Images API catalog."),
      "image_api_input_modalities" to verified("Input modalities from the exact Images API model record."),
      "image_api_output_modalities" to verified("Output modalities from the exact Images API model record."),
      "image_api_supported_parameters" to verified("Supported request parameters from the exact Images API model record."),
      "image_api_provider_endpoints" to verified(
        "Per-provider endpoint routes, roles, modalities, and limits from the exact Images API model endpoint record.",
        source + listOfNotNull(endpointSource),
      ),
    )
  }

  private fun imagePricing(
    model: OpenRouterImageModel,
    snapshot: OpenRouterImageCatalogSnapshot,
  ): CloudModelPricing {
    val prices = model.providerEndpoints.flatMap { it.prices }
      .filter {
        it.billable.equals("output_image", ignoreCase = true) &&
          it.unit.equals("image", ignoreCase = true) &&
          it.costUsd.isFinite() && it.costUsd >= 0.0
      }
    val positivePrices = prices.filter { it.costUsd > 0.0 }
    val sourceUrl = model.endpointPath?.let { "https://openrouter.ai$it" } ?: snapshot.sourceUrl
    if (snapshot.isStale) {
      return CloudModelPricing(
        classification = PricingClass.UNKNOWN,
        notes = "Cached Images API pricing is stale. Refresh before relying on per-image pricing; unknown-cost acknowledgement is required.",
        sourceUrl = sourceUrl,
        observedAtEpochMillis = snapshot.retrievedAtEpochMillis,
      )
    }
    if (positivePrices.isEmpty()) {
      return CloudModelPricing(
        classification = PricingClass.UNKNOWN,
        notes = "Per-image output pricing was not established by the provider endpoint catalog. This is not treated as free.",
        sourceUrl = sourceUrl,
        observedAtEpochMillis = snapshot.retrievedAtEpochMillis,
      )
    }
    val minimum = prices.minOfOrNull { it.costUsd } ?: positivePrices.minOf { it.costUsd }
    val maximum = prices.maxOfOrNull { it.costUsd } ?: positivePrices.maxOf { it.costUsd }
    val range = if (minimum == maximum) {
      formatUsd(minimum)
    } else {
      formatUsd(minimum) + "–" + formatUsd(maximum)
    }
    return CloudModelPricing(
      classification = PricingClass.PAID,
      notes = "Images API output: $range per image, depending on provider endpoint. Token-based chat pricing does not apply to this route.",
      sourceUrl = sourceUrl,
      observedAtEpochMillis = snapshot.retrievedAtEpochMillis,
    )
  }

  private fun mergeApiCapabilities(existing: String?, imageApi: JsonObject): String {
    val root = existing?.let {
      runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull()
    } ?: JsonObject(emptyMap())
    return buildJsonObject {
      root.forEach { (key, value) ->
        if (key != "image_api") put(key, value)
      }
      put("image_api", imageApi)
    }.toString()
  }

  private fun modalityArray(modalities: Set<ModelModality>) = buildJsonArray {
    modalities.sortedBy { it.ordinal }.forEach { add(JsonPrimitive(it.name.lowercase(Locale.ROOT))) }
  }

  private fun stringArray(values: Set<String>) = buildJsonArray {
    values.sorted().forEach { add(JsonPrimitive(it)) }
  }

  private fun formatUsd(value: Double): String =
    "\$" + String.format(Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')
}
