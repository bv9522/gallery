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

/**
 * Transitional projection from the current discovery registries into CAP-2's independent records.
 *
 * This bridge is intentionally conservative: exact-model support is VERIFIED only by a fresh,
 * high-confidence Registry field named "operation:<stable-operation-id>". Legacy modality checks
 * do not establish semantic tasks such as OCR, diarization, segmentation, or media editing.
 */
data class CloudCapabilitySupportRecordSet(
  val model: CloudExactModelOperationSupport,
  val route: CloudProviderRouteSupport,
  val adapter: CloudGalleryAdapterSupport,
  val entitlement: CloudOperationEntitlementSupport,
) {
  fun resolve(nowEpochMillis: Long): CloudEffectiveOperationSupport =
    CloudCapabilitySupportResolver.resolve(model, route, adapter, entitlement, nowEpochMillis)
}

object CloudCapabilitySupportBridge {
  private val operationIds = mapOf(
    CloudOperation.TEXT_CONVERSATION to "text-conversation",
    CloudOperation.TEXT_ANALYSIS to "text-analysis",
    CloudOperation.TEXT_GENERATION to "text-generation",
    CloudOperation.IMAGE_UNDERSTANDING to "image-question-answering",
    CloudOperation.IMAGE_EDITING to "image-editing",
    CloudOperation.IMAGE_GENERATION to "image-generation",
    CloudOperation.AUDIO_TRANSCRIPTION to "audio-transcription",
    CloudOperation.AUDIO_EDITING to "audio-editing",
    CloudOperation.AUDIO_GENERATION to "audio-generation",
    CloudOperation.VIDEO_ANALYSIS to "video-understanding",
    CloudOperation.VIDEO_EDITING to "video-editing",
    CloudOperation.VIDEO_GENERATION to "video-generation",
    CloudOperation.DOCUMENT_ANALYSIS to "document-understanding",
    CloudOperation.EMBEDDINGS to "document-embedding",
  )

  fun fromDiscovery(
    model: CloudModel,
    operation: CloudOperation,
    nowEpochMillis: Long,
    discoveryEngine: CloudCapabilityDiscoveryEngine = CloudCapabilityDiscoveryEngine(),
    providerRegistry: ProviderOperationRegistry = ProviderOperationRegistry.default,
  ): CloudCapabilitySupportRecordSet? {
    val operationId = operationIds[operation] ?: return null
    val discovery = discoveryEngine.discover(model, operation)
    val providerDefinition = providerRegistry.definition(model.provider, operation)
    val exactIdentity = model.id.takeIf(String::isNotBlank)
    val exactOperationField = model.registryMetadata
      ?.takeIf { it.exactModelId == model.id }
      ?.fieldEvidence
      ?.get("operation:$operationId")
    val exactOperationObservedAt = exactOperationField?.observedAtEpochMillis
      ?: model.registryMetadata?.observedAtEpochMillis
    val exactOperationFresh = exactOperationObservedAt != null &&
      exactOperationObservedAt > 0L &&
      exactOperationObservedAt <= nowEpochMillis &&
      nowEpochMillis - exactOperationObservedAt <= MODEL_OPERATION_EVIDENCE_MAX_AGE_MILLIS
    val exactOperationStatus = exactOperationField?.status?.uppercase()
    val exactOperationVerified = exactOperationField != null &&
      exactOperationField.confidence.equals("HIGH", ignoreCase = true) &&
      exactOperationStatus != null &&
      exactOperationStatus in EXACT_OPERATION_VERIFIED_STATUSES &&
      exactOperationFresh
    val exactOperationUnsupported = exactOperationField != null &&
      exactOperationField.confidence.equals("HIGH", ignoreCase = true) &&
      exactOperationStatus != null &&
      exactOperationStatus in EXPLICIT_UNSUPPORTED_STATUSES &&
      exactOperationFresh
    val modelState = when {
      exactOperationVerified -> CloudSupportState.VERIFIED
      exactOperationUnsupported -> CloudSupportState.UNSUPPORTED
      else -> CloudSupportState.UNKNOWN
    }
    val modelExplanation = when {
      model.registryMetadata?.exactModelId != model.id ->
        "Exact-operation Registry evidence is missing or belongs to a different exact model ID."
      exactOperationField == null ->
        "No exact-model operation:$operationId evidence exists. Modality and generic model descriptions are insufficient."
      !exactOperationFresh ->
        "Exact-model operation:$operationId evidence is missing a valid observation time, future-dated, or stale."
      exactOperationField.confidence.equals("HIGH", ignoreCase = true).not() ->
        "Exact-model operation:$operationId evidence is not high confidence."
      exactOperationVerified ->
        "Fresh, high-confidence Registry evidence explicitly verifies operation:$operationId."
      exactOperationUnsupported ->
        "Fresh, high-confidence Registry evidence explicitly excludes operation:$operationId."
      else ->
        "Exact-model operation:$operationId evidence is unresolved or conflicting."
    }
    val modelEvidence = evidenceItems(
      sources = exactOperationField?.sources.orEmpty(),
      description = modelExplanation,
      observedAt = exactOperationObservedAt,
    )
    val modelRecord = CloudExactModelOperationSupport(
      provider = model.provider,
      exactModelId = exactIdentity ?: "missing-model-id",
      operationId = operationId,
      state = if (exactIdentity == null) CloudSupportState.UNKNOWN else modelState,
      evidence = modelEvidence,
      explanation = if (exactIdentity == null) "Exact provider model ID is missing." else modelExplanation,
    )

    val endpoint = providerDefinition?.endpointTemplate
    val routeId = listOf(
      model.provider.name.lowercase(),
      operation.name.lowercase().replace('_', '-'),
      endpoint ?: "unresolved-route",
    ).joinToString(":")
    val routeIdentity = CloudProviderRouteIdentity(
      provider = model.provider,
      routeId = routeId,
      operationId = operationId,
      endpointFamily = endpoint ?: "unresolved",
    )
    val routeEvidence = evidenceItems(
      sources = discovery.providerOperation.sources,
      description = discovery.providerOperation.explanation,
      observedAt = model.registryMetadata?.fieldEvidence?.get("supported_parameters_and_endpoints")
        ?.observedAtEpochMillis ?: model.providerCatalogObservedAtEpochMillis,
    )
    val routeRecord = CloudProviderRouteSupport(
      route = routeIdentity,
      exactModelId = exactIdentity,
      state = if (endpoint.isNullOrBlank()) CloudSupportState.UNKNOWN
        else discovery.providerOperation.status.toSupportState(),
      endpoint = endpoint,
      httpMethod = providerDefinition?.httpMethod ?: "POST",
      requestContractId = "provider-request:${model.provider.name.lowercase()}:${operation.name.lowercase()}",
      responseContractId = "provider-response:${model.provider.name.lowercase()}:${operation.name.lowercase()}",
      evidence = routeEvidence,
      explanation = providerDefinition?.let { discovery.providerOperation.explanation }
        ?: "No provider route definition exists for this legacy operation.",
    )

    val legacyAdapter = discovery.adapter
    val adapterState = when {
      legacyAdapter == null -> CloudAdapterImplementationState.NOT_IMPLEMENTED
      legacyAdapter.implementationStatus == GalleryAdapterImplementationStatus.PARTIALLY_IMPLEMENTED ->
        CloudAdapterImplementationState.PARTIAL
      legacyAdapter.implementationStatus == GalleryAdapterImplementationStatus.NOT_IMPLEMENTED ->
        CloudAdapterImplementationState.NOT_IMPLEMENTED
      else -> CloudAdapterImplementationState.IMPLEMENTED
    }
    val adapterRecord = CloudGalleryAdapterSupport(
      provider = model.provider,
      routeId = routeId,
      operationId = operationId,
      implementationState = adapterState,
      requestSerializerId = legacyAdapter?.requestSerialization?.takeIf(String::isNotBlank),
      responseParserId = legacyAdapter?.responseParsing?.takeIf(String::isNotBlank),
      mediaTransportId = legacyAdapter?.contentFormatting?.takeIf(String::isNotBlank),
      lifecycleHandlerId = legacyAdapter?.streamingOrAsyncLifecycle?.takeIf(String::isNotBlank),
      // Static test declarations are not proof that tests were executed; CAP-6 supplies run evidence.
      testEvidence = emptyList(),
      implementationEvidence = evidenceItems(
        legacyAdapter?.evidenceSources.orEmpty(),
        legacyAdapter?.let { "${it.requestSerialization}; ${it.responseParsing}" }
          ?: "No Gallery adapter contract is registered.",
        model.providerCatalogObservedAtEpochMillis,
      ),
      explanation = legacyAdapter?.let {
        "Legacy adapter contract: ${it.implementationStatus}. Executed test evidence has not yet been attached."
      } ?: "No Gallery adapter contract is registered for this provider operation.",
    )

    val entitlementRecord = CloudOperationEntitlementSupport(
      provider = model.provider,
      exactModelId = exactIdentity ?: "missing-model-id",
      operationId = operationId,
      state = CloudSupportState.UNKNOWN,
      checkedAtEpochMillis = null,
      explanation = "The selected account's entitlement must be checked at runtime; catalog/discovery evidence cannot establish it.",
    )

    return CloudCapabilitySupportRecordSet(modelRecord, routeRecord, adapterRecord, entitlementRecord)
  }

  private fun CloudEvidenceStatus.toSupportState(): CloudSupportState = when (this) {
    CloudEvidenceStatus.VERIFIED -> CloudSupportState.VERIFIED
    CloudEvidenceStatus.UNSUPPORTED -> CloudSupportState.UNSUPPORTED
    CloudEvidenceStatus.INFERRED, CloudEvidenceStatus.UNKNOWN -> CloudSupportState.UNKNOWN
  }

  private const val MODEL_OPERATION_EVIDENCE_MAX_AGE_MILLIS = 180L * 24L * 60L * 60L * 1_000L
  private val EXACT_OPERATION_VERIFIED_STATUSES = setOf(
    "VERIFIED", "INDEPENDENTLY_VERIFIED", "EXACT_MODEL_DOCUMENTATION", "EXACT_MODEL_DOC",
  )
  private val EXPLICIT_UNSUPPORTED_STATUSES = setOf("UNSUPPORTED", "NOT_SUPPORTED", "EXPLICITLY_UNSUPPORTED")

  private fun evidenceItems(
    sources: List<String>,
    description: String,
    observedAt: Long?,
  ): List<CloudSupportEvidence> = sources.distinct().map { source ->
    CloudSupportEvidence(
      source = source,
      description = description,
      observedAtEpochMillis = observedAt?.takeIf { it > 0L },
    )
  }
}
