/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Evidence strength is retained; only VERIFIED claims can enable an interface operation. */
enum class CloudEvidenceStatus {
  VERIFIED,
  INFERRED,
  UNKNOWN,
  UNSUPPORTED,
}

data class CloudCapabilityEvidence(
  val status: CloudEvidenceStatus,
  val exactModelIdentity: String? = null,
  val sources: List<String> = emptyList(),
  val explanation: String,
)

enum class GalleryAdapterImplementationStatus {
  IMPLEMENTED_AND_TESTED,
  IMPLEMENTED_NOT_FULLY_TESTED,
  PARTIALLY_IMPLEMENTED,
  NOT_IMPLEMENTED,
}

/** The five model-consuming Gallery interfaces; requirements are expressed as operations, not IDs. */
enum class CloudGalleryInterface {
  AI_CHAT,
  AGENT_CHAT,
  ASK_IMAGE,
  AUDIO_SCRIBE,
  VIDEO_MOMENT,
}

data class ProviderOperationDefinition(
  val provider: CloudProvider,
  /** Optional compatibility mapping for callers still using the legacy operation enum. */
  val operation: CloudOperation? = null,
  /** Route documented by the provider. `{model}` is substituted only for exact-model routes. */
  val endpointTemplate: String?,
  val httpMethod: String = "POST",
  val streamingEndpointTemplate: String? = endpointTemplate,
  val requiredHeaders: Set<String>,
  val requestFormat: String,
  val responseFormat: String,
  val exactModelMethods: Set<String> = emptySet(),
  val evidenceSource: String,
  val lifecycle: String,
  /** Stable semantic catalogue identity; independent of the legacy operation enum. */
  val semanticOperationId: String = operation?.catalogueOperationId().orEmpty(),
  /** Stable concrete route identity; multiple endpoints may implement the same semantic operation. */
  val routeId: String = "${provider.name.lowercase()}:$semanticOperationId:default",
)

/** Provider exposure is separate from Gallery implementation. Unknown routes stay unknown. */
class ProviderOperationRegistry(definitions: Collection<ProviderOperationDefinition>) {
  private val definitionsByKey = definitions.associateBy { Triple(it.provider, it.semanticOperationId, it.routeId) }.also {
    require(it.size == definitions.size) { "Provider operation registry contains duplicate provider/operation/route identities." }
    require(definitions.all { definition ->
      definition.semanticOperationId.isNotBlank() && definition.routeId.isNotBlank()
    }) {
      "Provider semantic operation IDs and route IDs must not be blank."
    }
  }

  /**
   * Compatibility lookup for a sole registered route only.
   * Multi-route operations require an explicit route ID; even a "default" route is not guessed.
   */
  fun definition(provider: CloudProvider, operation: CloudOperation): ProviderOperationDefinition? =
    definition(provider, operation.catalogueOperationId())

  fun definition(provider: CloudProvider, operation: CloudOperation, routeId: String): ProviderOperationDefinition? =
    definition(provider, operation.catalogueOperationId(), routeId)

  fun definition(provider: CloudProvider, semanticOperationId: String): ProviderOperationDefinition? =
    routes(provider, semanticOperationId).singleOrNull()

  fun definition(provider: CloudProvider, semanticOperationId: String, routeId: String): ProviderOperationDefinition? =
    definitionsByKey[Triple(provider, semanticOperationId, routeId)]

  fun routes(provider: CloudProvider, operation: CloudOperation): List<ProviderOperationDefinition> =
    routes(provider, operation.catalogueOperationId())

  fun routes(provider: CloudProvider, semanticOperationId: String): List<ProviderOperationDefinition> =
    definitionsByKey.values.filter { it.provider == provider && it.semanticOperationId == semanticOperationId }

  fun all(): List<ProviderOperationDefinition> = definitionsByKey.values.toList()

  companion object {
    val default = ProviderOperationRegistry(CloudCapabilityDiscoveryEngine.defaultProviderOperations())
  }
}

enum class GalleryAdapterTestCase(
  val testClassSimpleName: String,
  val testMethodName: String,
) {
  GEMINI_TEXT_STREAM("CloudInferenceTransportTest", "geminiStreamingSendsAuthenticatedRequestAndMapsUsageAndTerminalState"),
  GEMINI_TEXT_JSON("CloudInferenceTransportTest", "geminiTextOperationsCompleteJsonRoundTrip"),
  GEMINI_ATTACHMENT_STREAM("CloudInferenceTransportTest", "geminiAttachmentOperationsCompleteStreamingRoundTrip"),
  GEMINI_IMAGE_JSON("CloudInferenceTransportTest", "geminiImageUnderstandingSerializesAuthenticatedImageAndReturnsText"),
  GEMINI_AUDIO_JSON("CloudInferenceTransportTest", "geminiAudioTranscriptionSerializesAuthenticatedAudioAndReturnsText"),
  GEMINI_VIDEO_JSON("CloudInferenceTransportTest", "geminiVideoAnalysisSerializesAuthenticatedVideoAndReturnsText"),
  GEMINI_DOCUMENT_JSON("CloudInferenceTransportTest", "geminiSerializesPdfAsInlineDataWithoutProviderRequest"),
  OPENROUTER_TEXT_STREAM("CloudInferenceTransportTest", "openRouterStreamingReassemblesFragmentedToolArgumentsAndUsage"),
  OPENROUTER_TEXT_JSON("CloudInferenceTransportTest", "openRouterNonStreamingReusesProviderIdsForAssistantCallsAndToolResults"),
  OPENROUTER_ATTACHMENT_STREAM("CloudInferenceTransportTest", "openRouterAttachmentOperationsCompleteStreamingRoundTrip"),
  OPENROUTER_IMAGE_JSON("CloudInferenceTransportTest", "openRouterImageUnderstandingSerializesImageAndParsesText"),
  OPENROUTER_AUDIO_JSON("CloudInferenceTransportTest", "openRouterAudioTranscriptionSerializesAudioAndParsesText"),
  OPENROUTER_VIDEO_JSON("CloudInferenceTransportTest", "openRouterVideoAnalysisSerializesVideoAndParsesText"),
  OPENROUTER_DOCUMENT_JSON("CloudInferenceTransportTest", "openRouterSerializesPdfUsingDocumentedFileContentPart"),
  GEMINI_EMBEDDING_PREFLIGHT("CloudEmbeddingInferenceTransportTest", "geminiEmbeddingAdapterRemainsFailClosedUntilTransportTestsAreAccepted"),
  OPENROUTER_EMBEDDING_PREFLIGHT("CloudEmbeddingInferenceTransportTest", "openRouterEmbeddingAdapterRemainsFailClosedUntilTransportTestsAreAccepted"),
  GEMINI_EMBEDDING_JSON("CloudEmbeddingInferenceTransportTest", "geminiEmbeddingCompletesAuthenticatedHttpRoundTripAndParsesVector"),
  OPENROUTER_EMBEDDING_JSON("CloudEmbeddingInferenceTransportTest", "openRouterEmbeddingCompletesAuthenticatedHttpRoundTripAndOrdersVectors"),
  GEMINI_IMAGE_EMBEDDING_JSON("CloudEmbeddingInferenceTransportTest", "geminiImageEmbeddingCompletesAuthenticatedHttpRoundTrip"),
  GEMINI_AUDIO_EMBEDDING_JSON("CloudEmbeddingInferenceTransportTest", "geminiAudioEmbeddingCompletesAuthenticatedHttpRoundTrip"),
  GEMINI_VIDEO_EMBEDDING_JSON("CloudEmbeddingInferenceTransportTest", "geminiVideoEmbeddingCompletesAuthenticatedHttpRoundTrip"),
  GEMINI_DOCUMENT_EMBEDDING_JSON("CloudEmbeddingInferenceTransportTest", "geminiDocumentEmbeddingCompletesAuthenticatedHttpRoundTrip"),
  EMBEDDING_TRANSIENT_RETRY("CloudEmbeddingInferenceRetryTest", "transientServerFailureRetriesBeforeReturningVector"),
  EMBEDDING_AUTH_FAILURE("CloudEmbeddingInferenceRetryTest", "authenticationFailureIsNotRetried"),
  EMBEDDING_CANCELLATION("CloudEmbeddingInferenceRetryTest", "cancellationIsNeverRetried"),
  GEMINI_AUTH_FAILURE("CloudInferenceTransportTest", "geminiHttpAuthenticationFailureIsNormalizedWithoutRetrying"),
  GEMINI_TRANSIENT_FAILURE("CloudInferenceTransportTest", "gemini503ExhaustsBoundedRetryAndDoesNotExposeProviderBody"),
  GEMINI_TOOL_CALLS("CloudInferenceTransportTest", "geminiStreamingReturnsStructuredFunctionCallsWithoutExecutingThem"),
  OPENROUTER_ACCESS_FAILURE("CloudInferenceTransportTest", "openRouterForbiddenFailureIncludesProviderReasonWithoutRetryClassification"),
  OPENROUTER_STREAM_TERMINATION("CloudInferenceTransportTest", "openRouterRejectsStreamThatEndsWithoutDoneMarker"),
  OPENROUTER_TOOL_STREAM("CloudInferenceTransportTest", "openRouterStreamingReassemblesFragmentedToolArgumentsAndUsage"),
  OPENROUTER_TOOL_JSON("CloudInferenceTransportTest", "openRouterNonStreamingReusesProviderIdsForAssistantCallsAndToolResults"),
  GEMINI_RETRY_BOUNDARY("CloudInferenceRetryTest", "streamRetriesServerFailureBeforeAnyEvent"),
  OPENROUTER_RETRY_BOUNDARY("CloudInferenceRetryTest", "streamRetriesTransientRateLimitBeforeAnyEvent"),
  CANCELLATION_BOUNDARY("CloudInferenceRetryTest", "cancellationIsNeverRetried"),
}

private fun requiredGalleryAdapterTestCoverage(
  provider: CloudProvider,
  operation: CloudOperation,
): Set<GalleryAdapterTestCase> = requiredGalleryAdapterTestCoverage(provider, operation.catalogueOperationId())

/**
 * Route coverage is keyed by the semantic catalogue ID, never by the legacy enum.
 * Unknown/new operations remain unverified until their own focused test cases are registered.
 */
private fun requiredGalleryAdapterTestCoverage(
  provider: CloudProvider,
  semanticOperationId: String,
): Set<GalleryAdapterTestCase> {
  val lifecycle = when (provider) {
    CloudProvider.GEMINI_DEVELOPER -> setOf(
      GalleryAdapterTestCase.GEMINI_AUTH_FAILURE,
      GalleryAdapterTestCase.GEMINI_TRANSIENT_FAILURE,
      GalleryAdapterTestCase.GEMINI_RETRY_BOUNDARY,
    )
    CloudProvider.OPENROUTER -> setOf(
      GalleryAdapterTestCase.OPENROUTER_ACCESS_FAILURE,
      GalleryAdapterTestCase.OPENROUTER_STREAM_TERMINATION,
      GalleryAdapterTestCase.OPENROUTER_RETRY_BOUNDARY,
    )
  } + GalleryAdapterTestCase.CANCELLATION_BOUNDARY
  val operationCoverage = when (provider) {
    CloudProvider.GEMINI_DEVELOPER -> when (semanticOperationId) {
      "text-conversation", "text-analysis", "text-generation" -> setOf(
        GalleryAdapterTestCase.GEMINI_TEXT_STREAM,
        GalleryAdapterTestCase.GEMINI_TEXT_JSON,
        GalleryAdapterTestCase.GEMINI_TOOL_CALLS,
      )
      "image-question-answering" -> setOf(GalleryAdapterTestCase.GEMINI_ATTACHMENT_STREAM, GalleryAdapterTestCase.GEMINI_IMAGE_JSON)
      "audio-transcription" -> setOf(GalleryAdapterTestCase.GEMINI_ATTACHMENT_STREAM, GalleryAdapterTestCase.GEMINI_AUDIO_JSON)
      "video-understanding" -> setOf(GalleryAdapterTestCase.GEMINI_ATTACHMENT_STREAM, GalleryAdapterTestCase.GEMINI_VIDEO_JSON)
      "document-understanding" -> setOf(GalleryAdapterTestCase.GEMINI_ATTACHMENT_STREAM, GalleryAdapterTestCase.GEMINI_DOCUMENT_JSON)
      "text-embedding" -> setOf(GalleryAdapterTestCase.GEMINI_EMBEDDING_PREFLIGHT, GalleryAdapterTestCase.GEMINI_EMBEDDING_JSON)
      "image-embedding" -> setOf(GalleryAdapterTestCase.GEMINI_IMAGE_EMBEDDING_JSON)
      "audio-embedding" -> setOf(GalleryAdapterTestCase.GEMINI_AUDIO_EMBEDDING_JSON)
      "video-embedding" -> setOf(GalleryAdapterTestCase.GEMINI_VIDEO_EMBEDDING_JSON)
      "document-embedding" -> setOf(GalleryAdapterTestCase.GEMINI_DOCUMENT_EMBEDDING_JSON)
      else -> emptySet()
    }
    CloudProvider.OPENROUTER -> when (semanticOperationId) {
      "text-conversation", "text-analysis", "text-generation" -> setOf(
        GalleryAdapterTestCase.OPENROUTER_TEXT_STREAM,
        GalleryAdapterTestCase.OPENROUTER_TEXT_JSON,
        GalleryAdapterTestCase.OPENROUTER_TOOL_STREAM,
        GalleryAdapterTestCase.OPENROUTER_TOOL_JSON,
      )
      "image-question-answering" -> setOf(GalleryAdapterTestCase.OPENROUTER_ATTACHMENT_STREAM, GalleryAdapterTestCase.OPENROUTER_IMAGE_JSON)
      "audio-transcription" -> setOf(GalleryAdapterTestCase.OPENROUTER_ATTACHMENT_STREAM, GalleryAdapterTestCase.OPENROUTER_AUDIO_JSON)
      "video-understanding" -> setOf(GalleryAdapterTestCase.OPENROUTER_ATTACHMENT_STREAM, GalleryAdapterTestCase.OPENROUTER_VIDEO_JSON)
      "document-understanding" -> setOf(GalleryAdapterTestCase.OPENROUTER_ATTACHMENT_STREAM, GalleryAdapterTestCase.OPENROUTER_DOCUMENT_JSON)
      "text-embedding" -> setOf(GalleryAdapterTestCase.OPENROUTER_EMBEDDING_PREFLIGHT, GalleryAdapterTestCase.OPENROUTER_EMBEDDING_JSON)
      else -> emptySet()
    }
  }
  val embeddingLifecycle = if (semanticOperationId in CLOUD_EMBEDDING_OPERATION_IDS) setOf(
    GalleryAdapterTestCase.EMBEDDING_TRANSIENT_RETRY,
    GalleryAdapterTestCase.EMBEDDING_AUTH_FAILURE,
    GalleryAdapterTestCase.EMBEDDING_CANCELLATION,
  ) else emptySet()
  return if (operationCoverage.isEmpty()) emptySet() else lifecycle + operationCoverage + embeddingLifecycle
}

data class GalleryAdapterContract(
  val provider: CloudProvider,
  /** Optional compatibility mapping; semanticOperationId is the authoritative route identity. */
  val operation: CloudOperation? = null,
  /** The adapter accepts only the exact catalog identity whose operation evidence is evaluated. */
  val modelMatchingRule: String,
  val endpointSelection: String,
  val httpMethod: String,
  val requiredHeaders: Set<String>,
  val requestSerialization: String,
  val inputRequirements: Set<ModelModality>,
  val contentFormatting: String,
  val responseParsing: String,
  val resultDelivery: String,
  val streamingOrAsyncLifecycle: String,
  val errorHandling: String,
  val cancellationBehavior: String,
  val authenticationRequirement: String,
  val consentRequirement: String,
  val costRequirement: String,
  val implementationStatus: GalleryAdapterImplementationStatus,
  /** Typed references to required operation and lifecycle tests, not free-form test labels. */
  val testCoverage: Set<GalleryAdapterTestCase>,
  val evidenceSources: List<String>,
  /** Stable semantic catalogue identity; independent of the legacy operation enum. */
  val semanticOperationId: String = operation?.catalogueOperationId().orEmpty(),
  /** Concrete route identity; adapters for distinct endpoints must never overwrite each other. */
  val routeId: String = "${provider.name.lowercase()}:$semanticOperationId:default",
) {
  /** A status flag alone cannot turn an incomplete or untested descriptor into an adapter. */
  val completeAndTested: Boolean
    get() = implementationStatus == GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED &&
      requiredGalleryAdapterTestCoverage(provider, semanticOperationId).isNotEmpty() &&
      testCoverage.containsAll(requiredGalleryAdapterTestCoverage(provider, semanticOperationId)) && evidenceSources.isNotEmpty() &&
      modelMatchingRule.isNotBlank() && endpointSelection.isNotBlank() && httpMethod.isNotBlank() &&
      requiredHeaders.isNotEmpty() && requestSerialization.isNotBlank() && inputRequirements.isNotEmpty() &&
      contentFormatting.isNotBlank() && responseParsing.isNotBlank() && resultDelivery.isNotBlank() &&
      streamingOrAsyncLifecycle.isNotBlank() && errorHandling.isNotBlank() && cancellationBehavior.isNotBlank() &&
      authenticationRequirement.isNotBlank() && consentRequirement.isNotBlank() && costRequirement.isNotBlank()
}

/** Runtime registry has no eligibility cache: replacement registrations are visible immediately. */
class GalleryAdapterRegistry(contracts: Collection<GalleryAdapterContract> = emptyList()) {
  private val lock = Any()
  private val contractsByKey = linkedMapOf<Triple<CloudProvider, String, String>, GalleryAdapterContract>()
  @Volatile private var currentVersion: Long = 0

  init {
    require(contracts.all { it.semanticOperationId.isNotBlank() && it.routeId.isNotBlank() }) {
      "Gallery adapter semantic operation IDs and route IDs must not be blank."
    }
    val routeKeys = contracts.map { Triple(it.provider, it.semanticOperationId, it.routeId) }
    require(routeKeys.distinct().size == routeKeys.size) {
      "Gallery adapter registry contains duplicate provider/semantic-operation/route identities."
    }
    contracts.forEach(::register)
  }

  val version: Long get() = currentVersion

  fun register(contract: GalleryAdapterContract) = synchronized(lock) {
    contractsByKey[Triple(contract.provider, contract.semanticOperationId, contract.routeId)] = contract
    currentVersion++
  }

  /**
   * Compatibility lookup for a sole registered adapter only.
   * Multi-route operations require an explicit route ID rather than guessing a default.
   */
  fun contract(provider: CloudProvider, operation: CloudOperation): GalleryAdapterContract? =
    synchronized(lock) {
      contractLocked(provider, operation.catalogueOperationId())
    }

  fun contract(provider: CloudProvider, operation: CloudOperation, routeId: String): GalleryAdapterContract? =
    contract(provider, operation.catalogueOperationId(), routeId)

  fun contract(provider: CloudProvider, semanticOperationId: String): GalleryAdapterContract? =
    synchronized(lock) { contractLocked(provider, semanticOperationId) }

  fun contract(provider: CloudProvider, semanticOperationId: String, routeId: String): GalleryAdapterContract? =
    synchronized(lock) { contractsByKey[Triple(provider, semanticOperationId, routeId)] }

  fun routes(provider: CloudProvider, operation: CloudOperation): List<GalleryAdapterContract> =
    routes(provider, operation.catalogueOperationId())

  fun routes(provider: CloudProvider, semanticOperationId: String): List<GalleryAdapterContract> =
    synchronized(lock) { contractsByKey.values.filter { it.provider == provider && it.semanticOperationId == semanticOperationId } }

  private fun contractLocked(provider: CloudProvider, semanticOperationId: String): GalleryAdapterContract? =
    contractsByKey.values.filter {
      it.provider == provider && it.semanticOperationId == semanticOperationId
    }.singleOrNull()

  fun all(): List<GalleryAdapterContract> = synchronized(lock) { contractsByKey.values.toList() }

  companion object {
    val default = GalleryAdapterRegistry(CloudCapabilityDiscoveryEngine.defaultGalleryAdapters())
  }
}

data class CloudOperationDiscovery(
  val provider: CloudProvider,
  val exactModelId: String?,
  val operation: CloudOperation,
  val modelCapability: CloudCapabilityEvidence,
  val providerOperation: CloudCapabilityEvidence,
  val adapter: GalleryAdapterContract?,
  val accountAccess: CloudCapabilityEvidence,
  val eligible: Boolean,
  val reasons: List<String>,
) {
  val adapterStatus: GalleryAdapterImplementationStatus
    get() = when {
      adapter == null -> GalleryAdapterImplementationStatus.NOT_IMPLEMENTED
      adapter.completeAndTested -> GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED
      adapter.implementationStatus == GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED ->
        GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED
      else -> adapter.implementationStatus
    }
}

data class CloudInterfaceEligibility(
  val interfaceId: CloudGalleryInterface,
  val eligible: Boolean,
  val operationResults: List<CloudOperationDiscovery>,
  val functionCallingEvidence: CloudCapabilityEvidence? = null,
  val reasons: List<String>,
)

data class CloudSemanticOperationDiscovery(
  val provider: CloudProvider,
  val exactModelId: String?,
  val semanticOperationId: String,
  val routeId: String?,
  val modelCapability: CloudCapabilityEvidence,
  val providerOperation: CloudCapabilityEvidence,
  val adapter: GalleryAdapterContract?,
  val accountAccess: CloudCapabilityEvidence,
  val eligible: Boolean,
  val reasons: List<String>,
)

/**
 * Joins exact-model facts, provider exposure, and end-to-end Gallery adapters. Results are
 * recomputed per query so a Registry refresh or adapter registration cannot leave stale eligibility.
 */
class CloudCapabilityDiscoveryEngine(
  private val providers: ProviderOperationRegistry = ProviderOperationRegistry.default,
  private val adapters: GalleryAdapterRegistry = GalleryAdapterRegistry.default,
  private val nowEpochMillis: () -> Long = System::currentTimeMillis,
) {
  fun discover(
    model: CloudModel,
    operation: CloudOperation,
    routeId: String? = null,
  ): CloudOperationDiscovery {
    val identity = model.id.takeIf(String::isNotBlank)?.let { "${model.provider}:$it" }
    if (model.provider == CloudProvider.OPENROUTER &&
      model.id.equals("openrouter/free", ignoreCase = true) &&
      (model.operationEvidenceModelIdentity == null || model.operationEvidenceModelIdentity == identity)
    ) {
      val textChatOperation = operation in setOf(
        CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION,
      )
      val adapter = if (routeId == null) adapters.contract(model.provider, operation)
        else adapters.contract(model.provider, operation, routeId)
      val adapterReady = adapter?.completeAndTested == true
      val supported = textChatOperation && adapterReady
      val sources = listOf(
        "https://openrouter.ai/docs/guides/routing/routers/free-router",
        "https://openrouter.ai/docs/guides/routing/model-variants/free",
      )
      val modelEvidence = CloudCapabilityEvidence(
        status = if (textChatOperation) CloudEvidenceStatus.VERIFIED else CloudEvidenceStatus.UNSUPPORTED,
        exactModelIdentity = identity,
        sources = sources,
        explanation = if (textChatOperation) {
          "OpenRouter documents the dynamic Free Models Router for text chat; Gallery intentionally limits this synthetic route to text-only operations."
        } else {
          "Gallery has not established this dynamic route for the requested specialized operation."
        },
      )
      val providerEvidence = CloudCapabilityEvidence(
        status = if (textChatOperation) CloudEvidenceStatus.VERIFIED else CloudEvidenceStatus.UNSUPPORTED,
        exactModelIdentity = identity,
        sources = sources,
        explanation = "OpenRouter documents openrouter/free as a dynamic free-model router; it is not a static model catalog identity.",
      )
      val accountAccess = accountAccessEvidence(model, identity)
      return CloudOperationDiscovery(
        provider = model.provider,
        exactModelId = model.id,
        operation = operation,
        modelCapability = modelEvidence,
        providerOperation = providerEvidence,
        adapter = adapter,
        accountAccess = accountAccess,
        eligible = supported,
        reasons = if (supported) listOf(
          "The dynamic Free Models Router is eligible for Gallery text chat through the tested Chat Completions adapter only."
        ) else listOf(
          "The dynamic Free Models Router is limited to text chat; the exact Gallery operation adapter is not eligible."
        ),
      )
    }
    val staleEvidence = model.operationEvidenceModelIdentity?.let { owner -> identity != null && owner != identity } == true
    val evidence = if (staleEvidence) {
      CloudCapabilityEvidence(CloudEvidenceStatus.UNKNOWN, identity,
        explanation = "Cached operation evidence belongs to a different exact model identity and was rejected.")
    } else modelOperationEvidence(model, operation, identity)
    val providerDefinition = if (routeId == null) providers.definition(model.provider, operation)
      else providers.definition(model.provider, operation, routeId)
    val providerEvidence = if (staleEvidence) {
      CloudCapabilityEvidence(CloudEvidenceStatus.UNKNOWN, identity,
        explanation = "Provider evidence was rejected because the cached model identity changed.")
    } else providerOperationEvidence(model, operation, identity, evidence, providerDefinition)
    val adapter = if (routeId == null) adapters.contract(model.provider, operation)
      else adapters.contract(model.provider, operation, routeId)
    val adapterStatus = when {
      adapter == null -> GalleryAdapterImplementationStatus.NOT_IMPLEMENTED
      adapter.completeAndTested -> GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED
      adapter.implementationStatus == GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED ->
        GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED
      else -> adapter.implementationStatus
    }
    val accountAccess = accountAccessEvidence(model, identity)
    val reasons = buildList {
      if (identity == null) add("Exact provider/model identity is missing; operation matching is unsafe.")
      add(evidence.explanation)
      add(providerEvidence.explanation)
      when (adapterStatus) {
        GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED -> Unit
        GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED ->
          add("Gallery adapter is implemented but does not yet have complete contract test coverage.")
        GalleryAdapterImplementationStatus.PARTIALLY_IMPLEMENTED ->
          add("Gallery adapter is partial; request, response, or lifecycle behavior is incomplete.")
        GalleryAdapterImplementationStatus.NOT_IMPLEMENTED ->
          add("Gallery has no registered adapter for this provider/operation.")
      }
      if (identity == null || evidence.status != CloudEvidenceStatus.VERIFIED) {
        if (evidence.status == CloudEvidenceStatus.INFERRED) add("Inferred evidence is not sufficient for interface eligibility.")
      }
      if (providerEvidence.status != CloudEvidenceStatus.VERIFIED) {
        add("Provider support for this exact model/operation is not verified.")
      }
      if (adapterStatus != GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED) {
        add("A fully implemented and tested Gallery adapter is required.")
      }
    }.distinct()
    val eligible = identity != null && evidence.status == CloudEvidenceStatus.VERIFIED &&
      providerEvidence.status == CloudEvidenceStatus.VERIFIED &&
      adapterStatus == GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED
    return CloudOperationDiscovery(
      provider = model.provider,
      exactModelId = model.id.takeIf(String::isNotBlank),
      operation = operation,
      modelCapability = evidence,
      providerOperation = providerEvidence,
      adapter = adapter,
      accountAccess = accountAccess,
      eligible = eligible,
      reasons = if (eligible) listOf("Exact model capability, provider operation, and tested Gallery adapter are verified.") else reasons,
    )
  }

  /**
   * Semantic-ID-first discovery for catalogue operations that have no legacy CloudOperation
   * enum equivalent. It deliberately requires exact operation evidence and an exact provider
   * route plus a complete tested adapter; modality overlap alone never proves the task.
   */
  fun discover(
    model: CloudModel,
    semanticOperationId: String,
    routeId: String? = null,
  ): CloudSemanticOperationDiscovery {
    val identity = model.id.takeIf(String::isNotBlank)?.let { "${model.provider}:$it" }
    val operation = CloudOperationCatalogue.default.get(semanticOperationId)
    if (operation == null) {
      val unknown = evidence(
        CloudEvidenceStatus.UNKNOWN, identity,
        explanation = "Semantic operation '$semanticOperationId' is not registered in the operation catalogue.",
      )
      return CloudSemanticOperationDiscovery(
        model.provider, model.id.takeIf(String::isNotBlank), semanticOperationId,
        null, unknown, unknown, null, accountAccessEvidence(model, identity), false,
        listOf(unknown.explanation),
      )
    }

    val staleIdentity = model.operationEvidenceModelIdentity?.let { owner ->
      identity == null || owner != identity
    } == true
    val metadata = model.registryMetadata?.takeIf { it.exactModelId == model.id }
    val operationField = metadata?.fieldEvidence?.get("operation:$semanticOperationId")
    val fieldFresh = metadata != null && operationField != null &&
      fieldEvidenceIsFresh(metadata, operationField, fieldFreshnessPolicy("operation:$semanticOperationId"))
    val fieldStatus = operationField?.status?.uppercase()
    val geminiEmbedding2Evidence = geminiEmbedding2OperationEvidence(model, semanticOperationId, identity)
    val modelStatus = when {
      staleIdentity || identity == null -> CloudEvidenceStatus.UNKNOWN
      geminiEmbedding2Evidence != null -> geminiEmbedding2Evidence.status
      operationField == null || !fieldFresh -> CloudEvidenceStatus.UNKNOWN
      operationField.confidence.equals("HIGH", ignoreCase = true).not() -> CloudEvidenceStatus.INFERRED
      fieldStatus != null && fieldStatus in VERIFIED_EVIDENCE_STATUSES -> CloudEvidenceStatus.VERIFIED
      fieldStatus != null && fieldStatus in setOf("UNSUPPORTED", "NOT_SUPPORTED", "EXPLICITLY_UNSUPPORTED") ->
        CloudEvidenceStatus.UNSUPPORTED
      else -> CloudEvidenceStatus.UNKNOWN
    }
    val modelExplanation = when {
      staleIdentity -> "Cached operation evidence belongs to a different exact model identity."
      identity == null -> "Exact provider/model identity is missing."
      geminiEmbedding2Evidence != null -> geminiEmbedding2Evidence.explanation
      modelStatus == CloudEvidenceStatus.VERIFIED -> "Fresh, high-confidence exact-model Registry evidence verifies operation:$semanticOperationId."
      modelStatus == CloudEvidenceStatus.UNSUPPORTED -> "Fresh, high-confidence exact-model Registry evidence explicitly excludes operation:$semanticOperationId."
      modelStatus == CloudEvidenceStatus.INFERRED -> "Exact-model operation evidence is not high confidence; inference cannot enable this operation."
      metadata == null -> "Exact-model Registry metadata is missing or belongs to another model ID."
      operationField == null -> "No exact-model operation:$semanticOperationId evidence exists; modality overlap is insufficient."
      !fieldFresh -> "Exact-model operation:$semanticOperationId evidence is stale, future-dated, or has no valid timestamp."
      else -> "Exact-model operation:$semanticOperationId evidence is unresolved or conflicting."
    }
    val modelEvidence = evidence(
      modelStatus, identity, geminiEmbedding2Evidence?.sources ?: operationField?.sources.orEmpty(), modelExplanation,
    )

    val providerDefinition = if (routeId == null) {
      providers.definition(model.provider, semanticOperationId)
    } else {
      providers.definition(model.provider, semanticOperationId, routeId)
    }
    val providerEvidence = when {
      staleIdentity || identity == null -> evidence(
        CloudEvidenceStatus.UNKNOWN, identity,
        explanation = "Provider route evidence cannot be joined to a current exact model identity.",
      )
      providerDefinition == null -> evidence(
        CloudEvidenceStatus.UNKNOWN, identity,
        explanation = "No unique provider route is registered for semantic operation $semanticOperationId.",
      )
      providerDefinition.endpointTemplate.isNullOrBlank() -> evidence(
        CloudEvidenceStatus.UNKNOWN, identity, listOf(providerDefinition.evidenceSource),
        "The registered provider route has no executable endpoint.",
      )
      model.provider == CloudProvider.GEMINI_DEVELOPER -> {
        if (providerDefinition.exactModelMethods.isEmpty()) {
          evidence(
            CloudEvidenceStatus.UNKNOWN, identity, listOf(providerDefinition.evidenceSource),
            "The Gemini route has no exact-model generation-method contract for $semanticOperationId.",
          )
        } else {
          val matched = providerDefinition.exactModelMethods.intersect(model.supportedGenerationMethods)
          val status = when {
            !model.generationMethodsReported -> CloudEvidenceStatus.UNKNOWN
            matched.isNotEmpty() -> CloudEvidenceStatus.VERIFIED
            else -> CloudEvidenceStatus.UNSUPPORTED
          }
          evidence(
            status, identity, listOf(providerDefinition.evidenceSource),
            if (matched.isNotEmpty()) "Exact Gemini model exposes ${matched.sorted().joinToString()} for $semanticOperationId."
            else if (!model.generationMethodsReported) "Gemini did not report exact-model generation methods."
            else "Exact Gemini model does not expose the required provider method for $semanticOperationId.",
          )
        }
      }
      model.provider == CloudProvider.OPENROUTER ->
        openRouterSemanticRouteEvidence(model, identity, semanticOperationId, operation, providerDefinition)
      else -> evidence(
        modelStatus, identity, listOf(providerDefinition.evidenceSource) + modelEvidence.sources,
        "Provider route is registered; exact operation evidence remains the limiting model gate.",
      )
    }

    // Pair the adapter to the exact provider route selected above. Two independently
    // unique lookups are not sufficient: their route IDs must match exactly.
    val selectedRouteId = routeId ?: providerDefinition?.routeId
    val adapter = selectedRouteId?.let {
      adapters.contract(model.provider, semanticOperationId, it)
    } ?: if (providerDefinition == null && routeId == null) {
      adapters.contract(model.provider, semanticOperationId)
    } else null
    val adapterReady = adapter?.completeAndTested == true
    val accountAccess = accountAccessEvidence(model, identity)
    val reasons = buildList {
      if (modelStatus != CloudEvidenceStatus.VERIFIED) add(modelExplanation)
      if (providerEvidence.status != CloudEvidenceStatus.VERIFIED) add(providerEvidence.explanation)
      if (!adapterReady) add(
        if (adapter == null) "No Gallery adapter is registered for this exact semantic operation and route."
        else "Gallery adapter is not complete and fully covered by required operation tests."
      )
    }.distinct()
    val eligible = identity != null && !staleIdentity &&
      modelStatus == CloudEvidenceStatus.VERIFIED &&
      providerEvidence.status == CloudEvidenceStatus.VERIFIED &&
      adapterReady
    return CloudSemanticOperationDiscovery(
      provider = model.provider,
      exactModelId = model.id.takeIf(String::isNotBlank),
      semanticOperationId = semanticOperationId,
      routeId = providerDefinition?.routeId,
      modelCapability = modelEvidence,
      providerOperation = providerEvidence,
      adapter = adapter,
      accountAccess = accountAccess,
      eligible = eligible,
      reasons = if (eligible) listOf(
        "Exact-model semantic capability, provider route, and complete tested Gallery adapter are verified."
      ) else reasons,
    )
  }

  private fun openRouterSemanticRouteEvidence(
    model: CloudModel,
    identity: String?,
    semanticOperationId: String,
    operation: CloudOperationDefinition,
    route: ProviderOperationDefinition,
  ): CloudCapabilityEvidence {
    val metadata = model.registryMetadata
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, explanation = "Exact-model OpenRouter endpoint metadata is missing.")
    val field = resolveEvidenceField(metadata, "supported_parameters_and_endpoints")
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, explanation = "Exact-model OpenRouter endpoint evidence is missing.")
    val sources = field.sources
    if (field.status.contains("CONFLICT", ignoreCase = true) ||
      !fieldEvidenceIsFresh(metadata, field, ENDPOINT_FRESHNESS) ||
      field.confidence.equals("LOW", true) ||
      field.status.uppercase() !in VERIFIED_EVIDENCE_STATUSES
    ) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources,
        "Exact-model OpenRouter endpoint evidence is conflicting, stale, or not independently verified.")
    }
    val apiRoot = runCatching {
      Json.parseToJsonElement(metadata.providerApiCapabilitiesJson) as? JsonObject
    }.getOrNull() ?: return evidence(
      CloudEvidenceStatus.UNKNOWN, identity, sources, "Exact-model OpenRouter API capability JSON is malformed.",
    )
    val methods = (apiRoot["api_methods"] as? JsonArray)?.let(::parseStringArray)
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Exact-model OpenRouter API methods are missing.")
    if (methods.distinct().size != methods.size) return evidence(
      CloudEvidenceStatus.UNKNOWN, identity, sources, "Duplicate OpenRouter endpoint claims are ambiguous.",
    )
    val path = route.endpointTemplate?.substringAfter("openrouter.ai", "")
      ?.substringBefore("?")?.takeIf { it.startsWith("$OPENROUTER_API_PREFIX/") }
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Registered OpenRouter route has no recognized API path.")
    val routeMatchesOperation = when (path) {
      "$OPENROUTER_API_PREFIX/embeddings" -> semanticOperationId in setOf("text-embedding", "image-embedding")
      "$OPENROUTER_API_PREFIX/chat/completions" -> semanticOperationId in setOf(
        "text-conversation", "text-analysis", "text-generation",
        "image-question-answering", "audio-transcription", "video-understanding", "document-understanding",
      )
      else -> false
    }
    if (!routeMatchesOperation) return evidence(
      CloudEvidenceStatus.UNKNOWN, identity, sources,
      "OpenRouter route $path is not registered as an execution route for $semanticOperationId.",
    )
    if (path !in methods) return evidence(
      CloudEvidenceStatus.UNKNOWN, identity, sources,
      "Exact-model endpoint evidence does not list selected route $path.",
    )
    val requiredInputs = operation.inputs.mapNotNull { it.modality }.toSet()
    val requiredOutputs = operation.outputs.mapNotNull { it.modality }.toSet()
    if (!requiredInputs.all { it in model.capabilities.inputModalities } ||
      !requiredOutputs.all { it in model.capabilities.outputModalities }
    ) return evidence(
      CloudEvidenceStatus.UNSUPPORTED, identity, sources,
      "Exact-model modality metadata does not satisfy the catalogue ports for $semanticOperationId.",
    )
    if (path == "$OPENROUTER_API_PREFIX/chat/completions") {
      val parameters = (apiRoot["supported_parameters"] as? JsonArray)?.let(::parseStringArray)
        ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Exact-model supported parameters are missing.")
      if (parameters.distinct().size != parameters.size ||
        parameters.none { it in setOf("max_tokens", "max_completion_tokens", "temperature", "top_p") }
      ) return evidence(
        CloudEvidenceStatus.UNKNOWN, identity, sources,
        "Exact-model Chat Completions metadata does not establish a Gallery-compatible request parameter.",
      )
    }
    return evidence(
      CloudEvidenceStatus.VERIFIED, identity, sources,
      "Fresh exact-model endpoint evidence lists $path and catalogue ports match $semanticOperationId.",
    )
  }

  fun discoverInterfaces(model: CloudModel): Map<CloudGalleryInterface, CloudInterfaceEligibility> =
    CloudGalleryInterface.entries.associateWith { interfaceId -> discoverInterface(model, interfaceId) }

  fun discoverInterface(model: CloudModel, interfaceId: CloudGalleryInterface): CloudInterfaceEligibility {
    val required = when (interfaceId) {
      CloudGalleryInterface.AI_CHAT, CloudGalleryInterface.AGENT_CHAT ->
        listOf(CloudOperation.TEXT_CONVERSATION)
      else -> interfaceId.mediaOperations().toList()
    }
    val operationResults = required.map { discover(model, it) }
    val functionEvidence = if (interfaceId == CloudGalleryInterface.AGENT_CHAT) {
      functionCallingEvidence(model)
    } else null
    val functionAdapter = if (interfaceId == CloudGalleryInterface.AGENT_CHAT) {
      functionCallingAdapterStatus(model.provider)
    } else null
    val operationRequirementMet = if (interfaceId.mediaOperations().isNotEmpty()) {
      operationResults.any { it.eligible }
    } else {
      operationResults.all { it.eligible }
    }
    val eligible = operationRequirementMet && when (interfaceId) {
      CloudGalleryInterface.AGENT_CHAT -> functionEvidence?.status == CloudEvidenceStatus.VERIFIED &&
        functionAdapter == GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED
      else -> true
    }
    val reasons = buildList {
      operationResults.filterNot { it.eligible }.forEach { result -> addAll(result.reasons) }
      if (interfaceId == CloudGalleryInterface.AGENT_CHAT) {
        if (functionEvidence?.status != CloudEvidenceStatus.VERIFIED) {
          add("Agent Chat requires verified exact-model function/tool-calling evidence.")
          functionEvidence?.let { add(it.explanation) }
        }
        if (functionAdapter != GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED) {
          add("Agent Chat requires a complete, tested provider tool-call adapter.")
        }
      }
    }.distinct()
    return CloudInterfaceEligibility(
      interfaceId = interfaceId,
      eligible = eligible,
      operationResults = operationResults,
      functionCallingEvidence = functionEvidence,
      reasons = if (eligible) listOf("At least one required interface operation is verified and executable by Gallery.") else reasons,
    )
  }

  fun supportedInputModalities(model: CloudModel): Set<ModelModality> =
    CloudOperation.entries.asSequence()
      .filter { operation -> operation.inputModality != null && discover(model, operation).eligible }
      .mapNotNull(CloudOperation::inputModality)
      .toSet()

  private fun modelOperationEvidence(
    model: CloudModel,
    operation: CloudOperation,
    identity: String?,
  ): CloudCapabilityEvidence {
    if (identity == null) return evidence(CloudEvidenceStatus.UNKNOWN, identity, explanation = "Exact model ID is missing.")
    val inputs = model.capabilities.inputModalities
    val outputs = model.capabilities.outputModalities
    val requiredEvidenceFields = linkedSetOf("canonical_model_id", "input_modalities", "output_modalities")
    if (model.registryMetadata?.exactModelId?.let { it != model.id } == true) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, explanation = "Registry capability evidence belongs to a different exact model ID and was rejected.")
    }
    if (inputs.isEmpty() || outputs.isEmpty()) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, capabilitySources(model, requiredEvidenceFields), "Exact-model input/output modality evidence is incomplete.")
    }
    val (requiredInput, requiredOutput) = requiredModalities(operation)
    val sources = capabilitySources(model, requiredEvidenceFields)
    val evidenceStrength = capabilityEvidenceStrength(model, requiredEvidenceFields)
    if (sources.isEmpty() || evidenceStrength == CloudEvidenceStatus.UNKNOWN) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources,
        capabilityEvidenceIssue(model, requiredEvidenceFields))
    }
    val modalitiesMatch = requiredInput.all { it in inputs } && requiredOutput.all { it in outputs }
    val status = when (evidenceStrength) {
      CloudEvidenceStatus.VERIFIED -> if (modalitiesMatch) CloudEvidenceStatus.VERIFIED else CloudEvidenceStatus.UNSUPPORTED
      CloudEvidenceStatus.INFERRED -> CloudEvidenceStatus.INFERRED
      CloudEvidenceStatus.UNKNOWN -> CloudEvidenceStatus.UNKNOWN
      CloudEvidenceStatus.UNSUPPORTED -> CloudEvidenceStatus.UNSUPPORTED
    }
    val explanation = when (status) {
      CloudEvidenceStatus.VERIFIED -> "Exact-model modality evidence establishes ${operation.label()}."
      CloudEvidenceStatus.UNSUPPORTED -> "Exact-model modality evidence does not establish ${operation.label()}."
      else -> "Exact-model modality evidence is not verified."
    }
    return evidence(status, identity, sources, explanation)
  }

  /**
   * Gemini's live models.list response reports supportedGenerationMethods for the exact model.
   * The official Embedding 2 model page documents all four non-text modalities for that exact
   * stable model ID. Joining those two facts is sufficient exact-model evidence without inventing
   * a Registry row; modality overlap alone is never used.
   */
  private fun geminiEmbedding2OperationEvidence(
    model: CloudModel,
    semanticOperationId: String,
    identity: String?,
  ): CloudCapabilityEvidence? {
    if (model.provider != CloudProvider.GEMINI_DEVELOPER ||
      semanticOperationId !in setOf("image-embedding", "audio-embedding", "video-embedding", "document-embedding")
    ) return null
    val source = listOf(
      "https://ai.google.dev/api/models",
      "https://ai.google.dev/gemini-api/docs/embeddings",
    )
    val observedAt = model.providerCatalogObservedAtEpochMillis
    val age = observedAt?.let { nowEpochMillis() - it }
    val fresh = observedAt != null && observedAt > 0L && age != null &&
      age >= -MAX_FUTURE_CLOCK_SKEW_MILLIS && age <= ENDPOINT_FRESHNESS
    val status = when {
      model.id.substringAfterLast('/') != "gemini-embedding-2" -> CloudEvidenceStatus.UNKNOWN
      !model.generationMethodsReported || !fresh -> CloudEvidenceStatus.UNKNOWN
      "embedContent" in model.supportedGenerationMethods -> CloudEvidenceStatus.VERIFIED
      else -> CloudEvidenceStatus.UNSUPPORTED
    }
    val explanation = when (status) {
      CloudEvidenceStatus.VERIFIED -> "Fresh exact-model Gemini models.list metadata reports embedContent for gemini-embedding-2; the official Embeddings 2 documentation confirms this exact model supports the requested multimodal input."
      CloudEvidenceStatus.UNSUPPORTED -> "Fresh exact-model Gemini models.list metadata does not report embedContent for gemini-embedding-2."
      else -> "Gemini Embedding 2 exact-model method evidence is missing, stale, or not tied to the exact stable model ID."
    }
    return CloudCapabilityEvidence(status, identity, source, explanation)
  }

  private fun providerOperationEvidence(
    model: CloudModel,
    operation: CloudOperation,
    identity: String?,
    modelEvidence: CloudCapabilityEvidence,
    definition: ProviderOperationDefinition?,
  ): CloudCapabilityEvidence {
    definition ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, explanation = "Provider Operation Registry has no exact operation/route contract.")
    if (identity == null) return evidence(CloudEvidenceStatus.UNKNOWN, identity, listOf(definition.evidenceSource), "Exact model ID is missing.")
    if (definition.endpointTemplate.isNullOrBlank()) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, listOf(definition.evidenceSource), "Provider documentation does not establish a routable operation contract.")
    }
    if (model.provider == CloudProvider.OPENROUTER) {
      val endpointEvidence = openRouterEndpointEvidence(model, operation, identity, definition)
      if (endpointEvidence.status != CloudEvidenceStatus.VERIFIED) return endpointEvidence
      if (modelEvidence.status != CloudEvidenceStatus.VERIFIED) {
        return evidence(
          modelEvidence.status,
          identity,
          endpointEvidence.sources + modelEvidence.sources,
          "The exact OpenRouter interactive endpoint is established, but requested-operation modality evidence is insufficient.",
        )
      }
      return endpointEvidence
    }
    if (model.provider == CloudProvider.GEMINI_DEVELOPER && definition.exactModelMethods.isNotEmpty()) {
      if (!model.generationMethodsReported) {
        return evidence(CloudEvidenceStatus.UNKNOWN, identity, listOf(definition.evidenceSource), "Gemini did not report exact-model generation methods.")
      }
      val matched = definition.exactModelMethods.intersect(model.supportedGenerationMethods)
      val status = if (matched.isNotEmpty()) CloudEvidenceStatus.VERIFIED else CloudEvidenceStatus.UNSUPPORTED
      val details = if (matched.isNotEmpty()) "Exact Gemini model exposes ${matched.sorted().joinToString()} for this operation."
        else "Exact Gemini model's reported generation methods do not expose this operation."
      return evidence(status, identity, listOf(definition.evidenceSource), details)
    }
    val status = when (modelEvidence.status) {
      CloudEvidenceStatus.VERIFIED -> CloudEvidenceStatus.VERIFIED
      CloudEvidenceStatus.UNSUPPORTED -> CloudEvidenceStatus.UNSUPPORTED
      CloudEvidenceStatus.INFERRED -> CloudEvidenceStatus.INFERRED
      CloudEvidenceStatus.UNKNOWN -> CloudEvidenceStatus.UNKNOWN
    }
    return evidence(
      status,
      identity,
      listOf(definition.evidenceSource) + modelEvidence.sources,
      when (status) {
        CloudEvidenceStatus.VERIFIED -> "Provider documents this operation format and the exact model catalog advertises its required modalities."
        CloudEvidenceStatus.UNSUPPORTED -> "Exact-model provider metadata excludes a required modality for this operation."
        CloudEvidenceStatus.INFERRED -> "Provider/model operation support is inferred, not verified."
        CloudEvidenceStatus.UNKNOWN -> "Provider operation is documented, but exact-model support is unknown."
      },
    )
  }

  private fun functionCallingEvidence(model: CloudModel): CloudCapabilityEvidence {
    val identity = model.id.takeIf(String::isNotBlank)?.let { "${model.provider}:$it" }
    val sources = buildList {
      addAll(capabilitySources(model, setOf("function_calling_support")))
      if (model.provider == CloudProvider.OPENROUTER) add(OPENROUTER_TOOL_CALLING_DOC)
    }.distinct()
    val strength = capabilityEvidenceStrength(model, setOf("function_calling_support"))
    val support = model.capabilities.functionCalling
    val status = when {
      identity == null || sources.isEmpty() -> CloudEvidenceStatus.UNKNOWN
      support == CapabilitySupport.SUPPORTED && strength == CloudEvidenceStatus.VERIFIED -> CloudEvidenceStatus.VERIFIED
      support == CapabilitySupport.UNSUPPORTED && strength == CloudEvidenceStatus.VERIFIED -> CloudEvidenceStatus.UNSUPPORTED
      support != CapabilitySupport.UNKNOWN && strength == CloudEvidenceStatus.INFERRED -> CloudEvidenceStatus.INFERRED
      else -> CloudEvidenceStatus.UNKNOWN
    }
    return evidence(
      status,
      identity,
      sources,
      when (status) {
        CloudEvidenceStatus.VERIFIED -> "Exact-model evidence verifies function/tool-calling support."
        CloudEvidenceStatus.UNSUPPORTED -> "Exact-model evidence explicitly excludes function/tool-calling support."
        CloudEvidenceStatus.INFERRED -> "Function/tool-calling support is inferred, not verified."
        CloudEvidenceStatus.UNKNOWN -> "Exact-model function/tool-calling support is unknown."
      },
    )
  }

  private fun functionCallingAdapterStatus(provider: CloudProvider): GalleryAdapterImplementationStatus? =
    adapters.contract(provider, CloudOperation.TEXT_CONVERSATION)
      ?.takeIf { it.responseParsing.contains("tool", ignoreCase = true) }
      ?.let { contract ->
        if (contract.completeAndTested) GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED
        else if (contract.implementationStatus == GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED) {
          GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED
        } else contract.implementationStatus
      }

  private fun accountAccessEvidence(model: CloudModel, identity: String?): CloudCapabilityEvidence {
    val registryField = model.registryMetadata?.fieldEvidence?.get("account_access")
    return evidence(
      CloudEvidenceStatus.UNKNOWN,
      identity,
      registryField?.sources.orEmpty(),
      "Registry account-access metadata is not evidence of this user's current entitlement; entitlement is checked by the provider at request time.",
    )
  }

  private fun openRouterEndpointEvidence(
    model: CloudModel,
    operation: CloudOperation,
    identity: String?,
    route: ProviderOperationDefinition,
  ): CloudCapabilityEvidence {
    val metadata = model.registryMetadata
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, explanation = "Exact-model OpenRouter endpoint metadata is missing.")
    val field = resolveEvidenceField(metadata, "supported_parameters_and_endpoints")
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, explanation = "Exact-model OpenRouter endpoint and supported-parameter evidence is missing.")
    val sources = field.sources
    if (field.status.contains("CONFLICT", ignoreCase = true)) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Conflicting exact-model endpoint observations were rejected.")
    }
    if (!fieldEvidenceIsFresh(metadata, field, ENDPOINT_FRESHNESS)) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, freshnessFailure(metadata, field, ENDPOINT_FRESHNESS))
    }
    if (field.confidence.equals("LOW", true) || field.status.uppercase() !in VERIFIED_EVIDENCE_STATUSES) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Exact-model endpoint metadata is not independently verified; provider-reported or unresolved metadata cannot establish an interactive route.")
    }
    val apiRoot = runCatching { Json.parseToJsonElement(metadata.providerApiCapabilitiesJson) as? JsonObject }.getOrNull()
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Exact-model OpenRouter API capability JSON is malformed.")
    val apiMethods = apiRoot["api_methods"] as? JsonArray
    val listedMethods = apiMethods?.let(::parseStringArray)
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Exact-model OpenRouter API methods are missing or malformed.")
    val explicitEndpoints = (apiRoot["endpoints"] as? JsonArray)?.let(::parseStringArray)
    if (apiRoot.containsKey("endpoints") && (explicitEndpoints == null || explicitEndpoints.toSet() != listedMethods.toSet())) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Conflicting OpenRouter endpoint lists were rejected.")
    }
    val supportedParameters = apiRoot["supported_parameters"] as? JsonArray
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Exact-model supported-parameter evidence is missing or malformed.")
    val parameters = parseStringArray(supportedParameters)
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Exact-model supported-parameter evidence contains malformed values.")
    if (listedMethods.distinct().size != listedMethods.size || parameters.distinct().size != parameters.size) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Duplicate endpoint or parameter claims make exact-model API evidence ambiguous.")
    }
    val routePath = route.endpointTemplate
      ?.substringAfter("openrouter.ai", "")
      ?.substringBefore("?")
      ?.takeIf { it.startsWith("$OPENROUTER_API_PREFIX/") }
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources,
        "The selected OpenRouter route has no recognized API path.")
    val routeSupportsOperation = when (routePath) {
      "$OPENROUTER_API_PREFIX/chat/completions" -> operation.isOpenRouterChatCompletionsOperation()
      "$OPENROUTER_API_PREFIX/embeddings" -> operation == CloudOperation.EMBEDDINGS
      else -> false
    }
    if (!routeSupportsOperation) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources,
        "The selected OpenRouter route $routePath does not have a registered contract for ${operation.label()}.")
    }
    val requiredModalities = requiredModalities(operation)
    if (!requiredModalities.first.all { it in model.capabilities.inputModalities } ||
      !requiredModalities.second.all { it in model.capabilities.outputModalities }
    ) {
      return evidence(CloudEvidenceStatus.UNSUPPORTED, identity, sources,
        "Exact-model modalities do not establish ${operation.label()} on OpenRouter Chat Completions.")
    }
    if (routePath !in listedMethods) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources,
        "Exact-model endpoint evidence does not list the selected route $routePath.")
    }
    if (routePath == "$OPENROUTER_API_PREFIX/chat/completions") {
      // Chat request messages are intrinsic to this route. Additionally require at least one
      // exact-model parameter that this adapter can preserve or honor.
      val compatibleChatParameters = setOf("max_tokens", "max_completion_tokens", "temperature", "top_p")
      if (parameters.none { it in compatibleChatParameters }) {
        return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources,
          "Interactive Chat Completions is listed, but no exact-model supported parameter establishes a Gallery-compatible request.")
      }
    }
    return evidence(
      CloudEvidenceStatus.VERIFIED,
      identity,
      sources,
      "Exact-model evidence lists selected route $routePath for ${operation.label()}.",
    )
  }

  private fun CloudOperation.isOpenRouterChatCompletionsOperation(): Boolean = when (this) {
    CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION,
    CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.AUDIO_TRANSCRIPTION,
    CloudOperation.VIDEO_ANALYSIS, CloudOperation.DOCUMENT_ANALYSIS -> true
    else -> false
  }

  private fun parseStringArray(array: JsonArray): List<String>? = array.map { value ->
    (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank) ?: return null
  }

  private fun capabilityEvidenceIssue(model: CloudModel, fields: Set<String>): String {
    val metadata = model.registryMetadata ?: return "Exact-model capability provenance is missing."
    for (name in fields) {
      val field = resolveEvidenceField(metadata, name)
        ?: return "Exact-model $name evidence is missing; capability remains unknown."
      if (field.status.contains("CONFLICT", ignoreCase = true)) return "Conflicting exact-model $name observations were rejected."
      if (!fieldEvidenceIsFresh(metadata, field, fieldFreshnessPolicy(name))) {
        val observedAt = field.observedAtEpochMillis ?: metadata.observedAtEpochMillis.takeIf { it > 0L }
          ?: return "Exact-model $name evidence has no observation timestamp and was rejected."
        val now = nowEpochMillis()
        return when {
          observedAt > now + MAX_FUTURE_CLOCK_SKEW_MILLIS -> "Exact-model $name evidence is future-dated and was rejected."
          observedAt <= 0L -> "Exact-model $name evidence has an invalid observation timestamp and was rejected."
          else -> "Exact-model $name evidence is stale and was downgraded; refresh the model documentation and catalog."
        }
      }
    }
    return "Exact-model capability provenance is missing, unresolved, or lacks independently verified exact-model evidence."
  }

  private fun resolveEvidenceField(
    metadata: CloudRegistryPickerMetadata,
    field: String,
  ): CloudRegistryFieldEvidence? {
    val aliases = when (field) {
      "input_modalities", "output_modalities" -> listOf(field, "modalities_context_and_description", "modalities_context_api_methods")
      else -> listOf(field)
    }
    return aliases.firstNotNullOfOrNull(metadata.fieldEvidence::get)
  }

  private fun fieldFreshnessPolicy(field: String): Long = when (field) {
    "supported_parameters_and_endpoints", "provider_api_capabilities", "api_methods", "supported_parameters" -> ENDPOINT_FRESHNESS
    "pricing" -> PRICING_FRESHNESS
    "availability", "lifecycle", "catalog_listing" -> LIFECYCLE_FRESHNESS
    "account_access", "runtime_entitlement" -> ACCOUNT_EVIDENCE_FRESHNESS
    else -> IDENTITY_AND_DOCUMENTATION_FRESHNESS
  }

  private fun fieldEvidenceIsFresh(
    metadata: CloudRegistryPickerMetadata,
    field: CloudRegistryFieldEvidence,
    maxAgeMillis: Long,
  ): Boolean {
    val observedAt = field.observedAtEpochMillis ?: metadata.observedAtEpochMillis.takeIf { it > 0L } ?: return false
    val now = nowEpochMillis()
    if (observedAt <= 0L || observedAt > now + MAX_FUTURE_CLOCK_SKEW_MILLIS) return false
    return now - observedAt <= maxAgeMillis
  }

  private fun freshnessFailure(
    metadata: CloudRegistryPickerMetadata,
    field: CloudRegistryFieldEvidence,
    maxAgeMillis: Long,
  ): String {
    val observedAt = field.observedAtEpochMillis ?: metadata.observedAtEpochMillis.takeIf { it > 0L }
      ?: return "Exact-model endpoint evidence has no observation timestamp and was rejected."
    val now = nowEpochMillis()
    return when {
      observedAt <= 0L -> "Exact-model endpoint evidence has an invalid observation timestamp and was rejected."
      observedAt > now + MAX_FUTURE_CLOCK_SKEW_MILLIS -> "Exact-model endpoint evidence is future-dated and was rejected."
      now - observedAt > maxAgeMillis -> "Exact-model endpoint evidence is stale and was downgraded; refresh the provider catalog and exact-model documentation."
      else -> "Exact-model endpoint evidence is not current enough to establish a routable operation."
    }
  }

  private fun capabilityEvidenceStrength(
    model: CloudModel,
    requiredFields: Set<String>,
  ): CloudEvidenceStatus {
    if (requiredFields.isEmpty()) return CloudEvidenceStatus.UNKNOWN
    val metadata = model.registryMetadata ?: return CloudEvidenceStatus.UNKNOWN
    val fields = requiredFields.map { field -> resolveEvidenceField(metadata, field) }
    if (fields.any { it == null }) return CloudEvidenceStatus.UNKNOWN
    val resolved = fields.filterNotNull()
    if (resolved.any { it.status.contains("CONFLICT", ignoreCase = true) }) return CloudEvidenceStatus.UNKNOWN
    if (requiredFields.zip(resolved).any { (name, field) ->
        !fieldEvidenceIsFresh(metadata, field, fieldFreshnessPolicy(name))
      }) return CloudEvidenceStatus.UNKNOWN
    val independentlyVerified = resolved.all {
      it.confidence.equals("HIGH", ignoreCase = true) && it.status.uppercase() in VERIFIED_EVIDENCE_STATUSES
    }
    return if (independentlyVerified) CloudEvidenceStatus.VERIFIED else CloudEvidenceStatus.INFERRED
  }

  private fun capabilitySources(model: CloudModel, requiredFields: Set<String>): List<String> =
    requiredFields.flatMap { field ->
      model.registryMetadata?.let { metadata -> resolveEvidenceField(metadata, field)?.sources }.orEmpty()
    }.distinct()

  private fun requiredModalities(operation: CloudOperation): Pair<Set<ModelModality>, Set<ModelModality>> = when (operation) {
    CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION ->
      setOf(ModelModality.TEXT) to setOf(ModelModality.TEXT)
    CloudOperation.IMAGE_UNDERSTANDING -> setOf(ModelModality.IMAGE) to setOf(ModelModality.TEXT)
    CloudOperation.AUDIO_TRANSCRIPTION -> setOf(ModelModality.AUDIO) to setOf(ModelModality.TEXT)
    CloudOperation.VIDEO_ANALYSIS -> setOf(ModelModality.VIDEO) to setOf(ModelModality.TEXT)
    CloudOperation.DOCUMENT_ANALYSIS -> setOf(ModelModality.FILE) to setOf(ModelModality.TEXT)
    CloudOperation.IMAGE_EDITING -> setOf(ModelModality.IMAGE) to setOf(ModelModality.IMAGE)
    CloudOperation.AUDIO_EDITING -> setOf(ModelModality.AUDIO) to setOf(ModelModality.AUDIO)
    CloudOperation.VIDEO_EDITING -> setOf(ModelModality.VIDEO) to setOf(ModelModality.VIDEO)
    CloudOperation.IMAGE_GENERATION -> setOf(ModelModality.TEXT) to setOf(ModelModality.IMAGE)
    CloudOperation.AUDIO_GENERATION -> setOf(ModelModality.TEXT) to setOf(ModelModality.AUDIO)
    CloudOperation.VIDEO_GENERATION -> setOf(ModelModality.TEXT) to setOf(ModelModality.VIDEO)
    CloudOperation.EMBEDDINGS -> setOf(ModelModality.TEXT) to setOf(ModelModality.EMBEDDING)
  }

  private fun evidence(
    status: CloudEvidenceStatus,
    identity: String?,
    sources: List<String> = emptyList(),
    explanation: String,
  ) = CloudCapabilityEvidence(status, identity, sources.distinct(), explanation)

  companion object {
    private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1_000L
    private const val IDENTITY_AND_DOCUMENTATION_FRESHNESS = 180L * MILLIS_PER_DAY
    private const val ENDPOINT_FRESHNESS = 7L * MILLIS_PER_DAY
    private const val LIFECYCLE_FRESHNESS = 7L * MILLIS_PER_DAY
    private const val PRICING_FRESHNESS = 30L * MILLIS_PER_DAY
    private const val ACCOUNT_EVIDENCE_FRESHNESS = 0L
    /**
     * Freshness is field-specific: identity/documentation (180d) changes less quickly than API
     * routes or lifecycle status (7d); public prices are rechecked monthly. Runtime account access
     * is never treated as durable catalog evidence and must be provider-confirmed for each request.
     * Missing timestamps and observations >5m in the future fail closed; source provenance remains
     * in the returned evidence even when age downgrades its status.
     */
    private const val MAX_FUTURE_CLOCK_SKEW_MILLIS = 5L * 60L * 1_000L
    private const val OPENROUTER_API_PREFIX = "/api/v1"

    internal val VERIFIED_EVIDENCE_STATUSES = setOf(
      "VERIFIED", "INDEPENDENTLY_VERIFIED", "EXACT_MODEL_DOCUMENTATION", "EXACT_MODEL_DOC",
      "OPENROUTER_CURRENT_CATALOG", "FIRST_PARTY_PRICE_EXACT_ID", "FIRST_PARTY_MODEL_PAGE_EXACT_ID",
      "EXACT_ID_JOIN", "EXACT_SNAPSHOT_ID",
    )

    const val OPENROUTER_MODEL_CATALOG = "https://openrouter.ai/api/v1/models"
    const val OPENROUTER_CHAT_DOC = "https://openrouter.ai/docs/api/api-reference/chat/create-a-chat-completion"
    const val OPENROUTER_MULTIMODAL_DOC = "https://openrouter.ai/docs/guides/overview/multimodal/overview"
    const val OPENROUTER_PDF_DOC = "https://openrouter.ai/docs/guides/overview/multimodal/pdfs"
    const val OPENROUTER_TOOL_CALLING_DOC = "https://openrouter.ai/docs/guides/features/tool-calling"
    const val GEMINI_CONTENT_DOC = "https://ai.google.dev/api/generate-content"

    internal fun defaultProviderOperations(): List<ProviderOperationDefinition> = buildList {
      fun gemini(
        operation: CloudOperation,
        method: String = "generateContent",
        request: String = "Gemini Content/Part JSON; exact model's documented input modalities",
        response: String = "GenerateContent candidates/content parts; Gallery currently renders text and tool calls",
        source: String = GEMINI_CONTENT_DOC,
        lifecycle: String = "Single response or streamGenerateContent SSE; Ktor cancellation propagates to the request",
        endpoint: String? = "https://generativelanguage.googleapis.com/v1beta/models/{model}:$method",
        streamingEndpoint: String? = "https://generativelanguage.googleapis.com/v1beta/models/{model}:streamGenerateContent?alt=sse",
      ) {
        add(ProviderOperationDefinition(
          CloudProvider.GEMINI_DEVELOPER, operation, endpoint,
          streamingEndpointTemplate = streamingEndpoint,
          requiredHeaders = setOf("x-goog-api-key", "Content-Type: application/json"),
          requestFormat = request,
          responseFormat = response,
          exactModelMethods = setOf(method),
          evidenceSource = source,
          lifecycle = lifecycle,
        ))
      }
      listOf(CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION,
        CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.AUDIO_TRANSCRIPTION, CloudOperation.VIDEO_ANALYSIS,
        CloudOperation.DOCUMENT_ANALYSIS).forEach { gemini(it) }
      gemini(
        CloudOperation.IMAGE_EDITING,
        request = "Model-specific GenerateContent image parts or Imagen predict request; separate output-image handling required",
        response = "Provider image result; Gallery image-output parser/renderer not implemented",
        source = "https://ai.google.dev/gemini-api/docs/image-generation",
      )
      gemini(
        CloudOperation.IMAGE_GENERATION,
        request = "Native image models use GenerateContent; Imagen models use predict",
        response = "Image bytes/parts and safety metadata; Gallery image-output parser/renderer not implemented",
        source = "https://ai.google.dev/gemini-api/docs/image-generation",
      )
      gemini(
        CloudOperation.AUDIO_GENERATION,
        request = "Gemini speech-generation GenerateContent semantics and response modalities",
        response = "Inline audio output; Gallery audio playback/result handling not implemented",
        source = "https://ai.google.dev/gemini-api/docs/speech-generation",
      )
      gemini(
        CloudOperation.VIDEO_GENERATION,
        method = "predict",
        request = "Veo predictLongRunning generation request",
        response = "Operation handle followed by polling and generated video artifact retrieval",
        source = "https://ai.google.dev/gemini-api/docs/video",
        lifecycle = "Asynchronous operation polling/cancellation and media retrieval required",
        endpoint = "https://generativelanguage.googleapis.com/v1beta/models/{model}:predict",
        streamingEndpoint = null,
      )
      gemini(
        CloudOperation.EMBEDDINGS,
        method = "embedContent",
        request = "Gemini EmbedContent request",
        response = "Embedding vector and metadata; no chat rendering",
        source = "https://ai.google.dev/api/embeddings",
        lifecycle = "Single response; no streaming",
        endpoint = "https://generativelanguage.googleapis.com/v1beta/models/{model}:embedContent",
        streamingEndpoint = null,
      )
      listOf("image-embedding", "audio-embedding", "video-embedding", "document-embedding").forEach { operationId ->
        add(ProviderOperationDefinition(
          provider = CloudProvider.GEMINI_DEVELOPER,
          endpointTemplate = "https://generativelanguage.googleapis.com/v1beta/models/{model}:embedContent",
          streamingEndpointTemplate = null,
          requiredHeaders = setOf("x-goog-api-key", "Content-Type: application/json"),
          requestFormat = "Gemini Embedding 2 embedContent content.parts with exact media MIME type",
          responseFormat = "Single aggregated embedding vector and modality usage metadata",
          exactModelMethods = setOf("embedContent"),
          evidenceSource = "https://ai.google.dev/gemini-api/docs/embeddings",
          lifecycle = "Single response; no streaming",
          semanticOperationId = operationId,
          routeId = "gemini-developer:$operationId:embed-content",
        ))
      }

      fun openRouter(
        operation: CloudOperation,
        endpoint: String?,
        source: String,
        request: String,
        response: String = "OpenAI-compatible JSON/SSE; text/tool-call parsing is operation-specific",
        lifecycle: String = "Single response or SSE; stream cancellation propagates through Ktor",
      ) {
        add(ProviderOperationDefinition(
          CloudProvider.OPENROUTER,
          operation,
          endpoint,
          streamingEndpointTemplate = if (endpoint?.endsWith("/chat/completions") == true) endpoint else null,
          requiredHeaders = setOf("Authorization: Bearer <configured key>", "Content-Type: application/json"),
          requestFormat = request,
          responseFormat = response,
          evidenceSource = source,
          lifecycle = lifecycle,
        ))
      }
      val chat = "https://openrouter.ai/api/v1/chat/completions"
      val chatOps = listOf(
        CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION,
        CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.AUDIO_TRANSCRIPTION,
        CloudOperation.VIDEO_ANALYSIS,
      )
      chatOps.forEach { operation -> openRouter(
        operation, chat,
        if (operation == CloudOperation.AUDIO_TRANSCRIPTION || operation == CloudOperation.VIDEO_ANALYSIS) OPENROUTER_MULTIMODAL_DOC else OPENROUTER_CHAT_DOC,
        "Chat Completions messages; exact-model-supported text/image/audio/video content parts",
      ) }
      openRouter(CloudOperation.DOCUMENT_ANALYSIS, chat, OPENROUTER_PDF_DOC,
        "Chat Completions messages with documented `file` PDF content part")
      openRouter(CloudOperation.IMAGE_EDITING, null, OPENROUTER_MULTIMODAL_DOC,
        "No verified OpenRouter image-edit route is registered", "Unknown image-edit response contract")
      openRouter(CloudOperation.IMAGE_GENERATION, null, OPENROUTER_MULTIMODAL_DOC,
        "No verified OpenRouter image-generation route is registered", "Unknown image-generation response contract")
      openRouter(CloudOperation.AUDIO_GENERATION, null, OPENROUTER_MULTIMODAL_DOC,
        "No verified Gallery-supported audio-generation route registered", "Unknown audio response contract")
      openRouter(CloudOperation.VIDEO_EDITING, null, OPENROUTER_MULTIMODAL_DOC,
        "No verified provider operation route registered", "Unknown video response contract")
      openRouter(CloudOperation.VIDEO_GENERATION, null, OPENROUTER_MULTIMODAL_DOC,
        "No verified OpenRouter video-generation route is registered", "Unknown video-generation response contract",
        "No verified provider operation route; asynchronous lifecycle and Gallery media rendering are unsupported")
      openRouter(CloudOperation.EMBEDDINGS, "https://openrouter.ai/api/v1/embeddings", "https://openrouter.ai/docs/api_reference/embeddings",
        "OpenAI-compatible embedding request", "Embedding vector response; Gallery result surface absent", "Single response; no streaming")
      add(ProviderOperationDefinition(
        provider = CloudProvider.OPENROUTER,
        endpointTemplate = "https://openrouter.ai/api/v1/embeddings",
        streamingEndpointTemplate = null,
        requiredHeaders = setOf("Authorization: Bearer <configured key>", "Content-Type: application/json"),
        requestFormat = "OpenRouter multimodal embedding input with image content parts",
        responseFormat = "Embedding vector array and usage metadata",
        evidenceSource = "https://openrouter.ai/docs/api_reference/embeddings",
        lifecycle = "Single response; no streaming",
        semanticOperationId = "image-embedding",
        routeId = "openrouter:image-embedding:embeddings",
      ))
      openRouter(CloudOperation.AUDIO_EDITING, null, OPENROUTER_MULTIMODAL_DOC,
        "No verified provider operation route registered", "Unknown audio-editing response contract")
    }

    internal fun defaultGalleryAdapters(): List<GalleryAdapterContract> = buildList {
      fun adapter(
        provider: CloudProvider,
        operation: CloudOperation,
        input: Set<ModelModality>,
        format: String,
        serializer: String,
        parser: String,
        tests: Set<GalleryAdapterTestCase>,
        sources: List<String>,
        implementationStatus: GalleryAdapterImplementationStatus? = null,
      ) {
        add(GalleryAdapterContract(
          provider = provider,
          operation = operation,
          modelMatchingRule = "Exact provider + exact catalog model ID + VERIFIED operation evidence; no family inheritance.",
          endpointSelection = "Resolve only the exact route registered by ProviderOperationRegistry for this operation.",
          httpMethod = "POST",
          requiredHeaders = if (provider == CloudProvider.GEMINI_DEVELOPER) {
            setOf("x-goog-api-key", "Content-Type: application/json")
          } else {
            setOf("Authorization: Bearer configured OpenRouter key", "Content-Type: application/json", "HTTP-Referer", "X-Title")
          },
          requestSerialization = serializer,
          inputRequirements = input,
          contentFormatting = format,
          responseParsing = parser,
          resultDelivery = "Text and validated tool calls are delivered to the existing shared Gallery chat/agent renderers; media output is not claimed.",
          streamingOrAsyncLifecycle = if (provider == CloudProvider.GEMINI_DEVELOPER) {
            "GenerateContent JSON and streamGenerateContent SSE; bounded idle timeout and coroutine cancellation."
          } else {
            "Chat Completions JSON and SSE; bounded retry before visible output, then no replay; coroutine cancellation."
          },
          errorHandling = "Normalize provider status, request ID, retry-after, and safe provider error details; malformed/incomplete streams fail closed.",
          cancellationBehavior = "Cancellation propagates through the Ktor request; cancellation is never retried.",
          authenticationRequirement = "Provider-specific configured credential required before request dispatch.",
          consentRequirement = "Required user consent is checked by the caller before dispatch.",
          costRequirement = "Paid or unknown pricing requires the existing explicit first-use acknowledgement.",
          implementationStatus = implementationStatus ?: if (tests.isEmpty()) GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED
            else GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED,
          testCoverage = tests,
          evidenceSources = sources,
        ))
      }
      val textOps = listOf(CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION)
      val image = setOf(ModelModality.IMAGE)
      val audio = setOf(ModelModality.AUDIO)
      val video = setOf(ModelModality.VIDEO)
      val document = setOf(ModelModality.FILE)
      listOf(CloudProvider.GEMINI_DEVELOPER, CloudProvider.OPENROUTER).forEach { provider ->
        textOps.forEach { operation -> adapter(provider, operation, setOf(ModelModality.TEXT), "UTF-8 text messages; provider-native role and tool syntax",
          "Provider-specific text/tool serializer", "Text, usage, finish reason, and validated function/tool calls",
          requiredGalleryAdapterTestCoverage(provider, operation),
          listOf(if (provider == CloudProvider.GEMINI_DEVELOPER) GEMINI_CONTENT_DOC else OPENROUTER_CHAT_DOC)) }
      }
      adapter(CloudProvider.GEMINI_DEVELOPER, CloudOperation.IMAGE_UNDERSTANDING, image,
        "Gemini Content Part inline image data", "geminiContents image inlineData serializer", "GenerateContent text parts and terminal response",
        requiredGalleryAdapterTestCoverage(CloudProvider.GEMINI_DEVELOPER, CloudOperation.IMAGE_UNDERSTANDING), listOf(GEMINI_CONTENT_DOC))
      adapter(CloudProvider.GEMINI_DEVELOPER, CloudOperation.AUDIO_TRANSCRIPTION, audio,
        "Gemini Content Part inline audio data; text response requested", "geminiContents audio inlineData serializer",
        "GenerateContent transcription/analysis text parts", requiredGalleryAdapterTestCoverage(CloudProvider.GEMINI_DEVELOPER, CloudOperation.AUDIO_TRANSCRIPTION), listOf(GEMINI_CONTENT_DOC))
      adapter(CloudProvider.GEMINI_DEVELOPER, CloudOperation.VIDEO_ANALYSIS, video,
        "Gemini Content Part inline video data; text response requested", "geminiContents video inlineData serializer",
        "GenerateContent video-understanding text parts", requiredGalleryAdapterTestCoverage(CloudProvider.GEMINI_DEVELOPER, CloudOperation.VIDEO_ANALYSIS), listOf(GEMINI_CONTENT_DOC, "https://ai.google.dev/gemini-api/docs/video-understanding"))
      adapter(CloudProvider.GEMINI_DEVELOPER, CloudOperation.DOCUMENT_ANALYSIS, document,
        "Gemini Content Part inline PDF data", "geminiContents PDF inlineData serializer", "GenerateContent text response",
        requiredGalleryAdapterTestCoverage(CloudProvider.GEMINI_DEVELOPER, CloudOperation.DOCUMENT_ANALYSIS), listOf(GEMINI_CONTENT_DOC, "https://ai.google.dev/gemini-api/docs/document-processing"))
      adapter(CloudProvider.OPENROUTER, CloudOperation.IMAGE_UNDERSTANDING, image,
        "OpenRouter Chat Completions image_url content part", "OpenRouter image_url/data-URL serializer", "Chat Completions text/tool response parser",
        requiredGalleryAdapterTestCoverage(CloudProvider.OPENROUTER, CloudOperation.IMAGE_UNDERSTANDING), listOf(OPENROUTER_CHAT_DOC, OPENROUTER_MULTIMODAL_DOC))
      adapter(CloudProvider.OPENROUTER, CloudOperation.AUDIO_TRANSCRIPTION, audio,
        "OpenRouter Chat Completions input_audio content part with MIME-derived format", "OpenRouter input_audio serializer",
        "Chat Completions text/tool response parser", requiredGalleryAdapterTestCoverage(CloudProvider.OPENROUTER, CloudOperation.AUDIO_TRANSCRIPTION), listOf(OPENROUTER_MULTIMODAL_DOC))
      adapter(CloudProvider.OPENROUTER, CloudOperation.VIDEO_ANALYSIS, video,
        "OpenRouter Chat Completions video_url content part", "OpenRouter video_url/data-URL serializer",
        "Chat Completions text/tool response parser", requiredGalleryAdapterTestCoverage(CloudProvider.OPENROUTER, CloudOperation.VIDEO_ANALYSIS), listOf(OPENROUTER_MULTIMODAL_DOC))
      adapter(CloudProvider.OPENROUTER, CloudOperation.DOCUMENT_ANALYSIS, document,
        "OpenRouter Chat Completions file content part carrying base64 PDF", "OpenRouter PDF file-part serializer",
        "Chat Completions text/tool response parser", requiredGalleryAdapterTestCoverage(CloudProvider.OPENROUTER, CloudOperation.DOCUMENT_ANALYSIS), listOf(OPENROUTER_PDF_DOC))
      adapter(CloudProvider.GEMINI_DEVELOPER, CloudOperation.EMBEDDINGS, setOf(ModelModality.TEXT),
        "Gemini embedContent content.parts; multimodal inputs require exact operation evidence",
        "CloudEmbeddingProviderProtocol.geminiRequest", "CloudEmbeddingProviderProtocol.parseGeminiResponse to CloudEmbeddingArtifact",
        requiredGalleryAdapterTestCoverage(CloudProvider.GEMINI_DEVELOPER, CloudOperation.EMBEDDINGS),
        listOf("https://ai.google.dev/gemini-api/docs/embeddings", "https://ai.google.dev/api/embeddings"),
        GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED)
      adapter(CloudProvider.OPENROUTER, CloudOperation.EMBEDDINGS, setOf(ModelModality.TEXT),
        "OpenRouter /api/v1/embeddings input; initial Gallery adapter accepts text and image content only",
        "CloudEmbeddingProviderProtocol.openRouterRequest", "CloudEmbeddingProviderProtocol.parseOpenRouterResponse to CloudEmbeddingArtifact",
        requiredGalleryAdapterTestCoverage(CloudProvider.OPENROUTER, CloudOperation.EMBEDDINGS),
        listOf("https://openrouter.ai/docs/api_reference/embeddings"),
        GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED)
      fun semanticEmbeddingAdapter(
        provider: CloudProvider,
        operationId: String,
        routeId: String,
        input: ModelModality,
        source: String,
      ) {
        add(GalleryAdapterContract(
          provider = provider,
          operation = null,
          modelMatchingRule = "Exact provider + exact model ID + fresh VERIFIED operation:$operationId evidence; no modality inference.",
          endpointSelection = "Resolve the exact registered embedding route ID $routeId.",
          httpMethod = "POST",
          requiredHeaders = if (provider == CloudProvider.GEMINI_DEVELOPER) {
            setOf("x-goog-api-key", "Content-Type: application/json")
          } else {
            setOf("Authorization: Bearer configured OpenRouter key", "Content-Type: application/json", "HTTP-Referer", "X-Title")
          },
          requestSerialization = "CloudEmbeddingProviderProtocol provider-specific serializer",
          inputRequirements = setOf(input),
          contentFormatting = if (provider == CloudProvider.GEMINI_DEVELOPER) {
            "Typed media MIME and inline binary content; exact model-specific limits enforced separately."
          } else {
            "Text batches and HTTPS remote image URLs; Gallery inline-image upload/reference transport is not implemented."
          },
          responseParsing = "CloudEmbeddingProviderProtocol vector parser to validated CloudEmbeddingArtifact",
          resultDelivery = "Typed embedding vectors returned to the embedding/indexing caller; never rendered as chat prose.",
          streamingOrAsyncLifecycle = "Single JSON response; no streaming; coroutine cancellation propagates.",
          errorHandling = "Normalize HTTP status, retry-after and request ID; reject malformed or empty vectors.",
          cancellationBehavior = "Cancellation propagates through Ktor and is never converted to a retry.",
          authenticationRequirement = "Provider-specific configured credential required before dispatch.",
          consentRequirement = "Exact-model account eligibility and current spending consent are rechecked before dispatch.",
          costRequirement = "Effective tier and OpenRouter embedding auxiliary pricing are checked before dispatch.",
          implementationStatus = GalleryAdapterImplementationStatus.PARTIALLY_IMPLEMENTED,
          testCoverage = emptySet(),
          evidenceSources = listOf(source),
          semanticOperationId = operationId,
          routeId = routeId,
        ))
      }
      semanticEmbeddingAdapter(CloudProvider.GEMINI_DEVELOPER, "image-embedding", "gemini-developer:image-embedding:embed-content", ModelModality.IMAGE, "https://ai.google.dev/gemini-api/docs/embeddings")
      semanticEmbeddingAdapter(CloudProvider.GEMINI_DEVELOPER, "audio-embedding", "gemini-developer:audio-embedding:embed-content", ModelModality.AUDIO, "https://ai.google.dev/gemini-api/docs/embeddings")
      semanticEmbeddingAdapter(CloudProvider.GEMINI_DEVELOPER, "video-embedding", "gemini-developer:video-embedding:embed-content", ModelModality.VIDEO, "https://ai.google.dev/gemini-api/docs/embeddings")
      semanticEmbeddingAdapter(CloudProvider.GEMINI_DEVELOPER, "document-embedding", "gemini-developer:document-embedding:embed-content", ModelModality.FILE, "https://ai.google.dev/gemini-api/docs/embeddings")
      semanticEmbeddingAdapter(CloudProvider.OPENROUTER, "image-embedding", "openrouter:image-embedding:embeddings", ModelModality.IMAGE, "https://openrouter.ai/docs/api_reference/embeddings")
    }
  }
}
