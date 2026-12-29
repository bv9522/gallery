/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality

/** The existing Cloud Picker can browse conversational models or independent embedding providers. */
enum class CloudModelPickerMode {
  INTERFACE_MODEL,
  EMBEDDING_PROVIDER,
  VIDEO_MOMENT_EMBEDDING_PROVIDER,
}

val CloudModelPickerMode.isEmbeddingProvider: Boolean
  get() = this != CloudModelPickerMode.INTERFACE_MODEL

enum class CloudEmbeddingCatalogSource {
  GEMINI_MODEL_CATALOG,
  OPENROUTER_EMBEDDING_CATALOG,
}

/**
 * A picker projection for a model used to create vectors. It intentionally carries a separate
 * exact-model proof and adapter status; CloudModel's chat compatibility is not reused as proof.
 */
data class CloudEmbeddingModelChoice(
  val model: CloudModel,
  val catalogSource: CloudEmbeddingCatalogSource,
  val exactModelEvidence: CloudCapabilityEvidence,
  val galleryAdapterReady: Boolean,
  val galleryAdapterStatus: GalleryAdapterImplementationStatus,
  val catalogIsStale: Boolean,
  /** Original exact dedicated-catalog record required by the OpenRouter provider factory. */
  val openRouterModel: OpenRouterEmbeddingModel? = null,
) {
  val exactIdentity: String get() = "${model.provider}:${model.id}"
}

/**
 * Video Moment currently requires locally supplied image bytes plus text search embeddings.
 * Gemini Embedding 2 is the only adapter in this implementation with that executable profile;
 * OpenRouter's remote-URL image support is deliberately not treated as local-byte support.
 */
fun CloudEmbeddingModelChoice.isVideoMomentEligible(): Boolean =
  galleryAdapterReady &&
    !catalogIsStale &&
    exactModelEvidence.status == CloudEvidenceStatus.VERIFIED &&
    exactModelEvidence.exactModelIdentity == exactIdentity &&
    catalogSource == CloudEmbeddingCatalogSource.GEMINI_MODEL_CATALOG &&
    model.provider == CloudProvider.GEMINI_DEVELOPER &&
    model.id == "gemini-embedding-2"

object CloudEmbeddingModelProjection {
  private const val GEMINI_EMBEDDING_2_ID = "gemini-embedding-2"

  private fun attachEmbeddingOperationEvidence(
    model: CloudModel,
    sources: List<String>,
    adapterReady: Boolean,
    adapterStatus: GalleryAdapterImplementationStatus,
    catalogFresh: Boolean,
    extraEvidenceNote: String? = null,
  ): CloudModel = model.copy(
    operationSupport = mapOf(
      CloudOperation.EMBEDDINGS to CloudOperationSupport(
        providerAdvertises = if (catalogFresh) CapabilitySupport.SUPPORTED else CapabilitySupport.UNKNOWN,
        modelEvidence = if (catalogFresh) CapabilitySupport.SUPPORTED else CapabilitySupport.UNKNOWN,
        galleryAdapter = if (adapterReady) CapabilitySupport.SUPPORTED else CapabilitySupport.UNKNOWN,
        accountAccess = CapabilitySupport.UNKNOWN,
        providerEvidenceSources = sources,
        modelEvidenceSources = sources,
        galleryAdapterEvidence = "Dedicated EmbeddingProvider contract and exact provider endpoint.",
        evidenceNote = listOfNotNull(
          if (!catalogFresh) "Embedding catalog evidence is stale." else null,
          if (!adapterReady) "Adapter validation evidence is pending." else null,
          extraEvidenceNote,
        ).joinToString(" ").takeIf { it.isNotBlank() },
        modelEvidenceStatus = if (catalogFresh) CloudEvidenceStatus.VERIFIED else CloudEvidenceStatus.UNKNOWN,
        providerOperationStatus = if (catalogFresh) CloudEvidenceStatus.VERIFIED else CloudEvidenceStatus.UNKNOWN,
        galleryAdapterStatus = adapterStatus,
      ),
    ),
    operationEvidenceModelIdentity = "${model.provider}:${model.id}",
  )

  fun fromGeminiCatalog(
    snapshot: CloudCatalogSnapshot?,
    adapterRegistry: GalleryAdapterRegistry = GalleryAdapterRegistry.default,
  ): List<CloudEmbeddingModelChoice> {
    val catalog = snapshot?.takeIf { it.provider == CloudProvider.GEMINI_DEVELOPER } ?: return emptyList()
    val adapter = adapterRegistry.contract(CloudProvider.GEMINI_DEVELOPER, CloudOperation.EMBEDDINGS)
    val adapterReady = adapter?.completeAndTested == true
    val adapterStatus = adapter?.let {
      if (adapterReady) GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED
      else if (it.implementationStatus == GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED) {
        GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED
      } else it.implementationStatus
    } ?: GalleryAdapterImplementationStatus.NOT_IMPLEMENTED

    return catalog.models.mapNotNull { model ->
      // G5-C deliberately implements this exact model only. Do not infer support from family/name.
      if (model.id != GEMINI_EMBEDDING_2_ID ||
        !model.generationMethodsReported ||
        "embedContent" !in model.supportedGenerationMethods
      ) return@mapNotNull null
      val exactSources = listOf(
        CloudCapabilityDiscoveryEngine.GEMINI_CONTENT_DOC,
        "https://ai.google.dev/gemini-api/docs/embeddings",
      )
      val projected = attachEmbeddingOperationEvidence(
        model.copy(
          capabilities = model.capabilities.copy(
            inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO),
            outputModalities = setOf(ModelModality.EMBEDDING),
          ),
          modelType = CloudModelType.EMBEDDING,
          chatCompatibility = CloudChatCompatibility.SPECIALIZED,
        ),
        exactSources,
        adapterReady,
        adapterStatus,
        catalogFresh = !catalog.isStale,
      )
      CloudEmbeddingModelChoice(
        model = projected,
        catalogSource = CloudEmbeddingCatalogSource.GEMINI_MODEL_CATALOG,
        exactModelEvidence = CloudCapabilityEvidence(
          CloudEvidenceStatus.VERIFIED,
          "${model.provider}:${model.id}",
          listOf(CloudCapabilityDiscoveryEngine.GEMINI_CONTENT_DOC, "https://ai.google.dev/gemini-api/docs/embeddings"),
          "The exact Gemini model catalog record reports embedContent; Gallery implements the batchEmbedContents route for this exact model.",
        ),
        galleryAdapterReady = adapterReady,
        galleryAdapterStatus = adapterStatus,
        catalogIsStale = catalog.isStale,
      )
    }
  }

  fun fromOpenRouterCatalog(
    snapshot: OpenRouterEmbeddingCatalogSnapshot?,
    adapterRegistry: GalleryAdapterRegistry = GalleryAdapterRegistry.default,
  ): List<CloudEmbeddingModelChoice> {
    val catalog = snapshot ?: return emptyList()
    val adapter = adapterRegistry.contract(CloudProvider.OPENROUTER, CloudOperation.EMBEDDINGS)
    val adapterReady = adapter?.completeAndTested == true
    val adapterStatus = adapter?.let {
      if (adapterReady) GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED
      else if (it.implementationStatus == GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED) {
        GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED
      } else it.implementationStatus
    } ?: GalleryAdapterImplementationStatus.NOT_IMPLEMENTED

    return catalog.models.mapNotNull { entry ->
      if (entry.id.isBlank() ||
        "/api/v1/embeddings" !in entry.endpointPaths ||
        EmbeddingModality.TEXT !in entry.galleryExecutableInputModalities
      ) return@mapNotNull null
      val promptPrice = entry.promptPricePerToken?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
      val priceClass = when {
        promptPrice == null -> PricingClass.UNKNOWN
        promptPrice == 0.0 -> PricingClass.FREE
        else -> PricingClass.PAID
      }
      val model = attachEmbeddingOperationEvidence(CloudModel(
        provider = CloudProvider.OPENROUTER,
        id = entry.id,
        displayName = entry.name,
        description = entry.description,
        providerAttribution = "OpenRouter",
        pricing = CloudModelPricing(
          classification = priceClass,
          inputUsdPerMillionTokens = promptPrice?.times(1_000_000.0),
          notes = if (priceClass == PricingClass.UNKNOWN) "Embedding price was not reported by the dedicated catalog." else null,
          sourceUrl = "https://openrouter.ai/docs/api_reference/embeddings",
          requiresFundedAccount = if (priceClass == PricingClass.FREE) false else null,
          observedAtEpochMillis = catalog.retrievedAtEpochMillis,
        ),
        pricingObservedAtEpochMillis = catalog.retrievedAtEpochMillis,
        pricingEvidenceSource = CloudPricingEvidenceSource.PROVIDER_CATALOG,
        capabilities = CloudModelCapabilities(
          inputModalities = entry.galleryExecutableInputModalities.mapNotNull { modality ->
            when (modality) {
              EmbeddingModality.TEXT -> ModelModality.TEXT
              EmbeddingModality.IMAGE -> ModelModality.IMAGE
              else -> null
            }
          }.toSet(),
          outputModalities = setOf(ModelModality.EMBEDDING),
        ),
        availability = CloudModelAvailability.AVAILABLE,
        availabilityObservedAtEpochMillis = catalog.retrievedAtEpochMillis,
        capabilitySourceUrl = "https://openrouter.ai/api/v1/embeddings/models",
        availabilitySourceUrl = "https://openrouter.ai/api/v1/embeddings/models",
        modelType = CloudModelType.EMBEDDING,
        chatCompatibility = CloudChatCompatibility.SPECIALIZED,
      ), listOf(catalog.sourceUrl, "https://openrouter.ai/docs/api_reference/embeddings"),
        adapterReady,
        adapterStatus,
        catalogFresh = !catalog.isStale,
        extraEvidenceNote = if (EmbeddingModality.IMAGE in entry.galleryExecutableInputModalities) {
          "Image input requires an already-hosted HTTPS URL; Gallery does not send local image bytes to this adapter."
        } else null,
      )
      CloudEmbeddingModelChoice(
        model = model,
        catalogSource = CloudEmbeddingCatalogSource.OPENROUTER_EMBEDDING_CATALOG,
        exactModelEvidence = CloudCapabilityEvidence(
          CloudEvidenceStatus.VERIFIED,
          "${model.provider}:${model.id}",
          listOf(catalog.sourceUrl, "https://openrouter.ai/docs/api_reference/embeddings"),
          "The dedicated OpenRouter embedding catalog lists this exact model ID and the /api/v1/embeddings endpoint; Gallery supports text and documented remote HTTPS image URLs, not local image bytes.",
        ),
        galleryAdapterReady = adapterReady,
        galleryAdapterStatus = adapterStatus,
        catalogIsStale = catalog.isStale,
        openRouterModel = entry,
      )
    }
  }
}

/** Independent fail-closed gates for Gallery-managed embedding requests. */
data class CloudEmbeddingOperationAccess(
  val credential: CapabilitySupport,
  val accountEligibility: CapabilitySupport,
  val consent: CapabilitySupport,
  val paidOrUnknownCostAcknowledged: Boolean,
)

sealed interface CloudEmbeddingSelectionResolution {
  data object Resolved : CloudEmbeddingSelectionResolution
  data class Rejected(val explanation: String) : CloudEmbeddingSelectionResolution
}

object CloudEmbeddingSelectionResolver {
  /**
   * Runtime preflight for a user-initiated embedding operation. The account check uses the
   * provider's operation-specific, non-inference account catalogue; no embedding is submitted.
   */
  suspend fun resolve(
    choice: CloudEmbeddingModelChoice,
    credentials: CloudCredentialStore,
    accountChecker: CloudRuntimeAccountEligibilityChecker,
    consent: CapabilitySupport,
    paidOrUnknownCostAcknowledged: Boolean,
  ): CloudEmbeddingSelectionResolution {
    val apiKey = credentials.getApiKey(choice.model.provider)
    val credentialStatus = if (apiKey.isNullOrBlank()) {
      CapabilitySupport.UNSUPPORTED
    } else {
      CapabilitySupport.SUPPORTED
    }
    // Reject stale evidence, unvalidated adapters, missing consent, and unacknowledged costs
    // before making even the non-inference account-eligibility request.
    val localPreflight = resolve(
      choice,
      CloudEmbeddingOperationAccess(
        credential = credentialStatus,
        accountEligibility = CapabilitySupport.SUPPORTED,
        consent = consent,
        paidOrUnknownCostAcknowledged = paidOrUnknownCostAcknowledged,
      ),
    )
    if (localPreflight is CloudEmbeddingSelectionResolution.Rejected) return localPreflight
    val accountEligibility = accountChecker.check(
      choice.model.provider,
      choice.model.id,
      checkNotNull(apiKey),
      CloudOperation.EMBEDDINGS,
    )
    return resolve(
      choice,
      CloudEmbeddingOperationAccess(
        credential = credentialStatus,
        accountEligibility = accountEligibility,
        consent = consent,
        paidOrUnknownCostAcknowledged = paidOrUnknownCostAcknowledged,
      ),
    )
  }

  fun resolve(
    choice: CloudEmbeddingModelChoice,
    access: CloudEmbeddingOperationAccess,
  ): CloudEmbeddingSelectionResolution {
    if (choice.catalogIsStale) return CloudEmbeddingSelectionResolution.Rejected(
      "The embedding catalog is stale; refresh it before selecting this model.",
    )
    if (choice.exactModelEvidence.status != CloudEvidenceStatus.VERIFIED ||
      choice.exactModelEvidence.exactModelIdentity != choice.exactIdentity
    ) return CloudEmbeddingSelectionResolution.Rejected(
      "Exact embedding-model evidence is missing or belongs to another model.",
    )
    if (ModelModality.TEXT !in choice.model.capabilities.inputModalities ||
      ModelModality.EMBEDDING !in choice.model.capabilities.outputModalities
    ) return CloudEmbeddingSelectionResolution.Rejected(
      "The selected model does not have verified Gallery-executable text-to-embedding modalities.",
    )
    if (!choice.galleryAdapterReady) return CloudEmbeddingSelectionResolution.Rejected(
      "Gallery's embedding adapter is implemented but has not passed revision-bound validation.",
    )
    if (access.credential != CapabilitySupport.SUPPORTED) return CloudEmbeddingSelectionResolution.Rejected(
      "Configure the selected provider's credential before embedding requests.",
    )
    if (access.accountEligibility != CapabilitySupport.SUPPORTED) return CloudEmbeddingSelectionResolution.Rejected(
      "The selected provider account's access to this exact embedding model has not been established.",
    )
    if (access.consent != CapabilitySupport.SUPPORTED) return CloudEmbeddingSelectionResolution.Rejected(
      "Explicit consent for sending embedding inputs to this provider is required.",
    )
    if (choice.model.pricing.classification != PricingClass.FREE &&
      !access.paidOrUnknownCostAcknowledged
    ) return CloudEmbeddingSelectionResolution.Rejected(
      "First-use acknowledgement is required for paid or unknown embedding pricing.",
    )
    return CloudEmbeddingSelectionResolution.Resolved
  }
}
