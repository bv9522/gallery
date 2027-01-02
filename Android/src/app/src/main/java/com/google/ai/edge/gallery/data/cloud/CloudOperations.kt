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

/** General cross-modal capability groups shown in the shared Cloud Picker. */
enum class CloudCapabilityGroup {
  ANALYSIS,
  EDITING,
  GENERATION,
  EMBEDDING,
}

/** Stable Gallery operation identifiers; provider endpoint names are deliberately not operation IDs. */
enum class CloudOperation(
  val capabilityGroups: Set<CloudCapabilityGroup>,
  val inputModality: ModelModality?,
) {
  TEXT_CONVERSATION(setOf(CloudCapabilityGroup.ANALYSIS, CloudCapabilityGroup.GENERATION), null),
  TEXT_ANALYSIS(setOf(CloudCapabilityGroup.ANALYSIS), null),
  TEXT_GENERATION(setOf(CloudCapabilityGroup.GENERATION), null),
  IMAGE_UNDERSTANDING(setOf(CloudCapabilityGroup.ANALYSIS), ModelModality.IMAGE),
  IMAGE_EDITING(setOf(CloudCapabilityGroup.EDITING), ModelModality.IMAGE),
  IMAGE_GENERATION(setOf(CloudCapabilityGroup.GENERATION), null),
  AUDIO_TRANSCRIPTION(setOf(CloudCapabilityGroup.ANALYSIS), ModelModality.AUDIO),
  AUDIO_EDITING(setOf(CloudCapabilityGroup.EDITING), ModelModality.AUDIO),
  AUDIO_GENERATION(setOf(CloudCapabilityGroup.GENERATION), null),
  VIDEO_ANALYSIS(setOf(CloudCapabilityGroup.ANALYSIS), ModelModality.VIDEO),
  DOCUMENT_ANALYSIS(setOf(CloudCapabilityGroup.ANALYSIS), ModelModality.FILE),
  VIDEO_EDITING(setOf(CloudCapabilityGroup.EDITING), ModelModality.VIDEO),
  VIDEO_GENERATION(setOf(CloudCapabilityGroup.GENERATION), null),
  EMBEDDINGS(setOf(CloudCapabilityGroup.EMBEDDING), ModelModality.EMBEDDING),
}

/**
 * Stable catalogue identity for the legacy operation facade. New granular operations should use
 * their catalogue IDs directly instead of adding another coarse enum value.
 */
internal fun CloudOperation.catalogueOperationId(): String = when (this) {
  CloudOperation.TEXT_CONVERSATION -> "text-conversation"
  CloudOperation.TEXT_ANALYSIS -> "text-analysis"
  CloudOperation.TEXT_GENERATION -> "text-generation"
  CloudOperation.IMAGE_UNDERSTANDING -> "image-question-answering"
  CloudOperation.IMAGE_EDITING -> "image-editing"
  CloudOperation.IMAGE_GENERATION -> "image-generation"
  CloudOperation.AUDIO_TRANSCRIPTION -> "audio-transcription"
  CloudOperation.AUDIO_EDITING -> "audio-editing"
  CloudOperation.AUDIO_GENERATION -> "audio-generation"
  CloudOperation.VIDEO_ANALYSIS -> "video-understanding"
  CloudOperation.DOCUMENT_ANALYSIS -> "document-understanding"
  CloudOperation.VIDEO_EDITING -> "video-editing"
  CloudOperation.VIDEO_GENERATION -> "video-generation"
  CloudOperation.EMBEDDINGS -> "text-embedding"
}

/** All Gallery operations that can make a media-focused interface useful. */
internal fun CloudGalleryInterface.mediaOperations(): Set<CloudOperation> = when (this) {
  CloudGalleryInterface.AI_CHAT, CloudGalleryInterface.AGENT_CHAT -> emptySet()
  CloudGalleryInterface.ASK_IMAGE -> setOf(
    CloudOperation.IMAGE_UNDERSTANDING,
    CloudOperation.IMAGE_EDITING,
    CloudOperation.IMAGE_GENERATION,
  )
  CloudGalleryInterface.AUDIO_SCRIBE -> setOf(
    CloudOperation.AUDIO_TRANSCRIPTION,
    CloudOperation.AUDIO_EDITING,
    CloudOperation.AUDIO_GENERATION,
  )
  CloudGalleryInterface.VIDEO_MOMENT -> setOf(
    CloudOperation.VIDEO_ANALYSIS,
    CloudOperation.VIDEO_EDITING,
    CloudOperation.VIDEO_GENERATION,
  )
}

/** Provider, exact-model, Gallery adapter, and account evidence remain independently inspectable. */
data class CloudOperationSupport(
  val providerAdvertises: CapabilitySupport = CapabilitySupport.UNKNOWN,
  val modelEvidence: CapabilitySupport = CapabilitySupport.UNKNOWN,
  val galleryAdapter: CapabilitySupport = CapabilitySupport.UNKNOWN,
  val accountAccess: CapabilitySupport = CapabilitySupport.UNKNOWN,
  val providerEvidenceSources: List<String> = emptyList(),
  val modelEvidenceSources: List<String> = emptyList(),
  val galleryAdapterEvidence: String? = null,
  val accountAccessEvidenceSources: List<String> = emptyList(),
  val evidenceNote: String? = null,
  val modelEvidenceStatus: CloudEvidenceStatus = CloudEvidenceStatus.UNKNOWN,
  val providerOperationStatus: CloudEvidenceStatus = CloudEvidenceStatus.UNKNOWN,
  val galleryAdapterStatus: GalleryAdapterImplementationStatus = GalleryAdapterImplementationStatus.NOT_IMPLEMENTED,
  val eligibilityReasons: List<String> = emptyList(),
) {
  /** A capability is Gallery-supported only after all three independent technical gates pass. */
  val gallerySupported: Boolean
    get() = providerAdvertises == CapabilitySupport.SUPPORTED &&
      modelEvidence == CapabilitySupport.SUPPORTED &&
      galleryAdapter == CapabilitySupport.SUPPORTED &&
      modelEvidenceStatus == CloudEvidenceStatus.VERIFIED &&
      providerOperationStatus == CloudEvidenceStatus.VERIFIED &&
      galleryAdapterStatus == GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED

  /** Runtime execution additionally requires independently established account eligibility. */
  val executable: Boolean
    get() = gallerySupported && accountAccess == CapabilitySupport.SUPPORTED
}

/** Projects operation decisions from the existing exact-model CloudModel record. */
internal object CloudOperationProjection {
  private val discovery = CloudCapabilityDiscoveryEngine()

  fun project(model: CloudModel): CloudModel {
    val identity = model.id.takeIf(String::isNotBlank)?.let { "${model.provider}:$it" }
    val currentOwner = model.operationEvidenceModelIdentity
    if (currentOwner != null && currentOwner != identity) {
      val stale = CloudOperation.entries.associateWith { operation ->
        CloudOperationSupport(
          evidenceNote = "Operation evidence belongs to $currentOwner, not ${identity ?: "an exact model"}.",
          eligibilityReasons = listOf("Stale exact-model evidence was rejected; refresh the canonical model record."),
        )
      }
      return model.copy(operationSupport = stale)
    }
    return model.copy(
      operationSupport = CloudOperation.entries.associateWith { operation ->
        toSupport(discovery.discover(model, operation))
      },
      operationEvidenceModelIdentity = identity,
    )
  }

  private fun toSupport(result: CloudOperationDiscovery): CloudOperationSupport {
    val providerSupport = result.providerOperation.status.toCapabilitySupport()
    val modelSupport = result.modelCapability.status.toCapabilitySupport()
    val adapterSupport = when (result.adapterStatus) {
      GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED -> CapabilitySupport.SUPPORTED
      GalleryAdapterImplementationStatus.PARTIALLY_IMPLEMENTED,
      GalleryAdapterImplementationStatus.NOT_IMPLEMENTED -> CapabilitySupport.UNSUPPORTED
      GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED -> CapabilitySupport.UNKNOWN
    }
    val accountSupport = result.accountAccess.status.toCapabilitySupport()
    return CloudOperationSupport(
      providerAdvertises = providerSupport,
      modelEvidence = modelSupport,
      galleryAdapter = adapterSupport,
      accountAccess = accountSupport,
      providerEvidenceSources = result.providerOperation.sources,
      modelEvidenceSources = result.modelCapability.sources,
      galleryAdapterEvidence = result.adapter?.let {
        "${it.requestSerialization}; ${it.responseParsing}; ${it.streamingOrAsyncLifecycle}"
      },
      accountAccessEvidenceSources = result.accountAccess.sources,
      evidenceNote = result.reasons.takeUnless { result.eligible }?.joinToString(" "),
      modelEvidenceStatus = result.modelCapability.status,
      providerOperationStatus = result.providerOperation.status,
      galleryAdapterStatus = result.adapterStatus,
      eligibilityReasons = result.reasons,
    )
  }
}

private fun CloudEvidenceStatus.toCapabilitySupport(): CapabilitySupport = when (this) {
  CloudEvidenceStatus.VERIFIED -> CapabilitySupport.SUPPORTED
  CloudEvidenceStatus.UNSUPPORTED -> CapabilitySupport.UNSUPPORTED
  CloudEvidenceStatus.INFERRED, CloudEvidenceStatus.UNKNOWN -> CapabilitySupport.UNKNOWN
}

/** Capability Picker groups expose only operations with exact-model and complete tested adapters. */
fun CloudModel.supportsCapabilityGroup(group: CloudCapabilityGroup): Boolean {
  val expectedIdentity = "$provider:$id"
  if (operationEvidenceModelIdentity != null && operationEvidenceModelIdentity != expectedIdentity) return false
  val projected = CloudOperationProjection.project(this)
  return CloudOperation.entries.any { operation ->
    group in operation.capabilityGroups && projected.operationSupport[operation]?.gallerySupported == true
  }
}

fun CloudModel.supportsAnyCapability(groups: Set<CloudCapabilityGroup>): Boolean =
  groups.isEmpty() || groups.any(::supportsCapabilityGroup)

/** True only when discovery verifies this exact provider/model operation and Gallery adapter. */
fun CloudModel.supportsGalleryOperation(operation: CloudOperation): Boolean {
  val expectedIdentity = "$provider:$id"
  if (operationEvidenceModelIdentity != null && operationEvidenceModelIdentity != expectedIdentity) return false
  return CloudCapabilityDiscoveryEngine().discover(this, operation).eligible
}

/** Account, credential, consent, and cost gates are separate from technical model eligibility. */
data class CloudOperationAccess(
  val credential: CapabilitySupport,
  val accountEligibility: CapabilitySupport,
  val consent: CapabilitySupport = CapabilitySupport.SUPPORTED,
)

sealed interface CloudOperationResolution {
  data class Resolved(val provider: CloudProvider, val operation: CloudOperation) : CloudOperationResolution
  data class Rejected(val explanation: String) : CloudOperationResolution
}

/** One authoritative preflight used before either streaming or non-streaming dispatch. */
object CloudOperationResolver {
  fun resolve(
    model: CloudModel,
    operation: CloudOperation,
    adapterProvider: CloudProvider,
    access: CloudOperationAccess,
    paidOrUnknownAcknowledged: Boolean,
    effectiveTier: CloudEffectiveTier? = null,
    paidUsageEnabled: Boolean = false,
  ): CloudOperationResolution {
    if (model.provider != adapterProvider) {
      return CloudOperationResolution.Rejected(
        "${model.provider} model '${model.id}' cannot be sent through the $adapterProvider adapter.",
      )
    }
    if (model.id.isBlank()) {
      return CloudOperationResolution.Rejected("A provider model ID is required before dispatch.")
    }
    val currentIdentity = "${model.provider}:${model.id}"
    if (model.operationEvidenceModelIdentity != null && model.operationEvidenceModelIdentity != currentIdentity) {
      return CloudOperationResolution.Rejected(
        "Operation evidence belongs to a different exact provider/model identity. Refresh the catalog before dispatch.",
      )
    }
    val currentModel = model.currentAt(System.currentTimeMillis())
    val support = CloudOperationProjection.project(currentModel).operationSupport[operation]
      ?: CloudOperationSupport(evidenceNote = "No normalized operation evidence is available for this exact model.")
    when {
      support.providerAdvertises != CapabilitySupport.SUPPORTED ||
        support.providerOperationStatus != CloudEvidenceStatus.VERIFIED ->
        return CloudOperationResolution.Rejected(
          "The ${model.provider} API does not establish support for ${operation.label()} on this exact model.",
        )
      support.modelEvidence != CapabilitySupport.SUPPORTED ||
        support.modelEvidenceStatus != CloudEvidenceStatus.VERIFIED ->
        return CloudOperationResolution.Rejected(
          "${model.displayName} has no verified model-specific evidence for ${operation.label()}; choose a verified operation or another model.",
        )
      support.galleryAdapter != CapabilitySupport.SUPPORTED ||
        support.galleryAdapterStatus != GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED ->
        return CloudOperationResolution.Rejected(
          "Gallery has no complete, tested ${model.provider} adapter for ${operation.label()} yet. No request was sent.",
        )
      access.credential != CapabilitySupport.SUPPORTED -> return CloudOperationResolution.Rejected(
        "Configure a valid ${model.provider} credential before using ${operation.label()}. No request was sent.",
      )
      access.accountEligibility != CapabilitySupport.SUPPORTED -> return CloudOperationResolution.Rejected(
        if (access.accountEligibility == CapabilitySupport.UNSUPPORTED) {
          "The current provider account cannot access ${model.displayName} for ${operation.label()}. No request was sent."
        } else {
          "Access for the current provider account has not been established for ${model.displayName}. No request was sent."
        },
      )
      access.consent != CapabilitySupport.SUPPORTED -> return CloudOperationResolution.Rejected(
        "Required consent is not available for ${operation.label()}. No request was sent.",
      )
      effectiveTier == CloudEffectiveTier.UNKNOWN ->
        return CloudOperationResolution.Rejected(
          "The effective pricing tier for ${model.displayName} is unknown or not currently authorized. No request was sent.",
        )
      effectiveTier == CloudEffectiveTier.PAID && !paidUsageEnabled ->
        return CloudOperationResolution.Rejected(
          "Paid access may be available, but paid usage is not enabled. No paid request was sent.",
        )
      effectiveTier == CloudEffectiveTier.PAID && !paidOrUnknownAcknowledged ->
        return CloudOperationResolution.Rejected(
          "First-use cost acknowledgement is required before using the paid tier of ${model.displayName}. No request was sent.",
        )
      effectiveTier == null &&
        currentModel.pricing.classification != PricingClass.FREE && !paidOrUnknownAcknowledged ->
        return CloudOperationResolution.Rejected(
          "First-use cost acknowledgement is required before using ${model.displayName}. No request was sent.",
        )
    }
    return CloudOperationResolution.Resolved(model.provider, operation)
  }
}

sealed interface CloudSemanticOperationResolution {
  data class Resolved(val provider: CloudProvider, val semanticOperationId: String) : CloudSemanticOperationResolution
  data class Rejected(val explanation: String) : CloudSemanticOperationResolution
}

/**
 * Dispatch gate for catalogue operations that are not represented by the legacy CloudOperation
 * enum. Discovery is supplied as an explicit snapshot so callers cannot accidentally resolve a
 * different semantic ID or provider/model identity at the final gate.
 */
object CloudSemanticOperationResolver {
  fun resolve(
    model: CloudModel,
    discovery: CloudSemanticOperationDiscovery,
    adapterProvider: CloudProvider,
    access: CloudOperationAccess,
    paidOrUnknownAcknowledged: Boolean,
    effectiveTier: CloudEffectiveTier? = null,
    paidUsageEnabled: Boolean = false,
    nowEpochMillis: Long = System.currentTimeMillis(),
  ): CloudSemanticOperationResolution {
    val operationId = discovery.semanticOperationId
    fun reject(reason: String) = CloudSemanticOperationResolution.Rejected(reason)
    if (model.provider != adapterProvider || discovery.provider != adapterProvider) {
      return reject("The discovered semantic operation does not belong to the selected provider adapter.")
    }
    if (model.id.isBlank() || discovery.exactModelId != model.id) {
      return reject("The discovered semantic operation does not match the selected exact model ID.")
    }
    val currentIdentity = "${model.provider}:${model.id}"
    if (model.operationEvidenceModelIdentity != null && model.operationEvidenceModelIdentity != currentIdentity) {
      return reject("Operation evidence belongs to a different exact provider/model identity. Refresh the catalog before dispatch.")
    }
    if (CloudOperationCatalogue.default.get(operationId) == null) {
      return reject("Semantic operation '$operationId' is not registered in the operation catalogue.")
    }
    if (!discovery.eligible ||
      discovery.modelCapability.status != CloudEvidenceStatus.VERIFIED ||
      discovery.providerOperation.status != CloudEvidenceStatus.VERIFIED ||
      discovery.routeId.isNullOrBlank() ||
      discovery.adapter?.routeId != discovery.routeId ||
      discovery.adapter?.completeAndTested != true
    ) {
      return reject("Exact-model capability, provider route, and complete tested Gallery adapter are not all verified for $operationId. No request was sent.")
    }
    if (access.credential != CapabilitySupport.SUPPORTED) {
      return reject("Configure a valid ${model.provider} credential before using $operationId. No request was sent.")
    }
    if (access.accountEligibility != CapabilitySupport.SUPPORTED) {
      return reject(
        if (access.accountEligibility == CapabilitySupport.UNSUPPORTED) {
          "The current provider account cannot access ${model.displayName} for $operationId. No request was sent."
        } else {
          "Access for the current provider account has not been established for ${model.displayName}. No request was sent."
        },
      )
    }
    if (access.consent != CapabilitySupport.SUPPORTED) {
      return reject("Required consent is not available for $operationId. No request was sent.")
    }
    val currentModel = model.currentAt(nowEpochMillis)
    when {
      effectiveTier == CloudEffectiveTier.UNKNOWN ->
        return reject("The effective pricing tier for ${model.displayName} is unknown or not currently authorized. No request was sent.")
      effectiveTier == CloudEffectiveTier.PAID && !paidUsageEnabled ->
        return reject("Paid access may be available, but paid usage is not enabled. No paid request was sent.")
      effectiveTier == CloudEffectiveTier.PAID && !paidOrUnknownAcknowledged ->
        return reject("First-use cost acknowledgement is required before using the paid tier of ${model.displayName}. No paid request was sent.")
      effectiveTier == null && currentModel.pricing.classification != PricingClass.FREE && !paidOrUnknownAcknowledged ->
        return reject("First-use cost acknowledgement is required before using ${model.displayName}. No request was sent.")
    }
    return CloudSemanticOperationResolution.Resolved(model.provider, operationId)
  }
}

/** Provider endpoint is selected only when an end-to-end tested Gallery adapter is registered. */
internal fun cloudOperationEndpoint(
  provider: CloudProvider,
  operation: CloudOperation,
  modelId: String,
  streaming: Boolean,
  adapters: GalleryAdapterRegistry = GalleryAdapterRegistry.default,
  providerOperations: ProviderOperationRegistry = ProviderOperationRegistry.default,
  routeId: String? = null,
): String? = cloudOperationEndpoint(
  provider = provider,
  semanticOperationId = operation.catalogueOperationId(),
  modelId = modelId,
  streaming = streaming,
  adapters = adapters,
  providerOperations = providerOperations,
  routeId = routeId,
)

/** Semantic-ID overload for operations not yet represented by the legacy CloudOperation enum. */
internal fun cloudOperationEndpoint(
  provider: CloudProvider,
  semanticOperationId: String,
  modelId: String,
  streaming: Boolean,
  adapters: GalleryAdapterRegistry = GalleryAdapterRegistry.default,
  providerOperations: ProviderOperationRegistry = ProviderOperationRegistry.default,
  routeId: String? = null,
): String? {
  val adapter = (
    if (routeId == null) adapters.contract(provider, semanticOperationId)
    else adapters.contract(provider, semanticOperationId, routeId)
  ) ?: return null
  if (!adapter.completeAndTested) return null
  val selectedRouteId = routeId ?: adapter.routeId
  val providerOperation = providerOperations.definition(provider, semanticOperationId, selectedRouteId)
    ?: return null
  val template = (if (streaming) providerOperation.streamingEndpointTemplate else providerOperation.endpointTemplate)
    ?: return null
  return template.replace("{model}", modelId)
}

internal fun CloudOperation.label(): String = when (this) {
  CloudOperation.TEXT_CONVERSATION -> "text conversation"
  CloudOperation.TEXT_ANALYSIS -> "text analysis"
  CloudOperation.TEXT_GENERATION -> "text generation"
  CloudOperation.IMAGE_UNDERSTANDING -> "image understanding"
  CloudOperation.IMAGE_EDITING -> "image editing"
  CloudOperation.IMAGE_GENERATION -> "image generation"
  CloudOperation.AUDIO_TRANSCRIPTION -> "audio understanding/transcription"
  CloudOperation.AUDIO_EDITING -> "audio editing"
  CloudOperation.AUDIO_GENERATION -> "speech/audio generation"
  CloudOperation.VIDEO_ANALYSIS -> "video understanding/analysis"
  CloudOperation.DOCUMENT_ANALYSIS -> "document/PDF analysis"
  CloudOperation.VIDEO_EDITING -> "video editing"
  CloudOperation.VIDEO_GENERATION -> "video generation"
  CloudOperation.EMBEDDINGS -> "embeddings"
}
