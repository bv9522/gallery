/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.data.audio.AudioScribeOperation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.util.Locale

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

enum class CloudProviderApiFamily {
  GEMINI_CONTENT_GENERATION, GEMINI_EMBEDDINGS, GEMINI_INTERACTIONS,
  OPENROUTER_CHAT_COMPLETIONS, OPENROUTER_EMBEDDINGS, OPENROUTER_IMAGES, UNKNOWN,
}

data class ProviderOperationDefinition(
  val provider: CloudProvider,
  val operation: CloudOperation,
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
  val apiFamily: CloudProviderApiFamily = CloudProviderApiFamily.UNKNOWN,
  val streamingHeaders: Set<String> = emptySet(),
)

/**
 * Mechanical checks between the provider route catalogue and the executable transport contract.
 * The concrete Ktor adapters implement POST, Gemini GenerateContent, BatchEmbedContents and Interactions,
 * OpenRouter Chat Completions and Embeddings. Unsupported API families remain non-executable.
 */
private data class ExecutableTransportProfile(
  val httpMethod: String,
  val requiredHeaderNames: Set<String>,
  val streamingHeaderNames: Set<String>,
  val requestFormatMarker: String,
  val responseFormatMarker: String,
  val lifecycleMarkers: Set<String>,
)

private fun executableTransportProfile(family: CloudProviderApiFamily): ExecutableTransportProfile? =
  when (family) {
    CloudProviderApiFamily.GEMINI_CONTENT_GENERATION -> ExecutableTransportProfile(
      httpMethod = "POST",
      requiredHeaderNames = setOf("x-goog-api-key", "content-type"),
      streamingHeaderNames = setOf("accept"),
      requestFormatMarker = "Gemini Content/Part JSON",
      responseFormatMarker = "GenerateContent",
      lifecycleMarkers = setOf("streamGenerateContent SSE", "cancellation"),
    )
    CloudProviderApiFamily.OPENROUTER_CHAT_COMPLETIONS -> ExecutableTransportProfile(
      httpMethod = "POST",
      requiredHeaderNames = setOf("authorization", "content-type", "http-referer", "x-title"),
      streamingHeaderNames = setOf("accept"),
      requestFormatMarker = "Chat Completions messages",
      responseFormatMarker = "OpenAI-compatible JSON/SSE",
      lifecycleMarkers = setOf("SSE", "cancellation"),
    )
    CloudProviderApiFamily.GEMINI_EMBEDDINGS -> ExecutableTransportProfile(
      httpMethod = "POST",
      requiredHeaderNames = setOf("x-goog-api-key", "content-type"),
      streamingHeaderNames = emptySet(),
      requestFormatMarker = "Gemini BatchEmbedContents",
      responseFormatMarker = "Embedding vectors",
      lifecycleMarkers = setOf("single response", "cancellation"),
    )
    CloudProviderApiFamily.OPENROUTER_EMBEDDINGS -> ExecutableTransportProfile(
      httpMethod = "POST",
      requiredHeaderNames = setOf("authorization", "content-type", "http-referer", "x-title"),
      streamingHeaderNames = emptySet(),
      requestFormatMarker = "OpenRouter Embeddings JSON",
      responseFormatMarker = "Embedding vectors",
      lifecycleMarkers = setOf("single response", "cancellation"),
    )
    CloudProviderApiFamily.GEMINI_INTERACTIONS -> ExecutableTransportProfile(
      httpMethod = "POST",
      requiredHeaderNames = setOf("x-goog-api-key", "content-type", "api-revision"),
      streamingHeaderNames = emptySet(),
      requestFormatMarker = "Gemini Interactions",
      responseFormatMarker = "Interaction resource",
      lifecycleMarkers = setOf("interaction", "cancel"),
    )
    CloudProviderApiFamily.OPENROUTER_IMAGES -> ExecutableTransportProfile(
      httpMethod = "POST",
      requiredHeaderNames = setOf("authorization", "content-type", "http-referer", "x-title"),
      streamingHeaderNames = emptySet(),
      requestFormatMarker = "Images API JSON",
      responseFormatMarker = "b64_json",
      lifecycleMarkers = setOf("synchronous response", "cancellation"),
    )
    CloudProviderApiFamily.UNKNOWN -> null
  }

internal fun providerAdapterRouteConsistencyIssues(
  route: ProviderOperationDefinition,
  adapter: GalleryAdapterContract,
): List<String> = buildList {
  if (route.provider != adapter.provider || route.operation != adapter.operation) {
    add("Provider and operation identity differs between route and adapter.")
  }
  if (!route.httpMethod.equals(adapter.httpMethod, ignoreCase = true) || route.httpMethod.uppercase() != "POST") {
    add("HTTP method differs from the POST-only concrete transport.")
  }
  fun headerNames(headers: Set<String>) = headers.mapNotNull {
    it.substringBefore(':').trim().lowercase(Locale.ROOT).takeIf(String::isNotBlank)
  }.toSet()
  if (headerNames(route.requiredHeaders) != headerNames(adapter.requiredHeaders)) {
    add("Required-header policy differs between route and adapter.")
  }
  if (headerNames(route.streamingHeaders) != headerNames(adapter.streamingHeaders)) {
    add("Streaming-header policy differs between route and adapter.")
  }
  if (route.apiFamily != adapter.apiFamily) add("API family differs between route and adapter.")
  val transportProfile = executableTransportProfile(route.apiFamily)
  if (transportProfile == null) {
    add("No concrete Gallery transport implements this provider API family.")
  } else {
    if (route.httpMethod.uppercase() != transportProfile.httpMethod) {
      add("HTTP method is not implemented by the concrete transport profile.")
    }
    if (headerNames(route.requiredHeaders) != transportProfile.requiredHeaderNames) {
      add("Provider route headers do not match the concrete transport header policy.")
    }
    if (headerNames(route.streamingHeaders) != transportProfile.streamingHeaderNames) {
      add("Provider streaming headers do not match the concrete transport header policy.")
    }
    if (!route.requestFormat.contains(transportProfile.requestFormatMarker, ignoreCase = true)) {
      add("Provider request format does not match the concrete transport mode.")
    }
    if (!route.responseFormat.contains(transportProfile.responseFormatMarker, ignoreCase = true)) {
      add("Provider response format does not match the concrete transport mode.")
    }
    if (transportProfile.lifecycleMarkers.any { marker ->
        !route.lifecycle.contains(marker, ignoreCase = true)
      }) {
      add("Provider lifecycle does not match the concrete transport lifecycle.")
    }
  }
  if (route.requestFormat != adapter.providerRequestFormat) add("Request format/mode differs between route and adapter.")
  if (route.responseFormat != adapter.providerResponseFormat) add("Response format/mode differs between route and adapter.")
  if (route.lifecycle != adapter.providerLifecycle) add("Lifecycle contract differs between route and adapter.")
  fun inferFamily(template: String?): CloudProviderApiFamily? {
    val value = template ?: return null
    return when (value) {
      "https://generativelanguage.googleapis.com/v1beta/models/{model}:embedContent",
      "https://generativelanguage.googleapis.com/v1beta/models/{model}:batchEmbedContents" ->
        CloudProviderApiFamily.GEMINI_EMBEDDINGS
      "https://generativelanguage.googleapis.com/v1beta/interactions" ->
        CloudProviderApiFamily.GEMINI_INTERACTIONS
      "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
      "https://generativelanguage.googleapis.com/v1beta/models/{model}:streamGenerateContent?alt=sse" ->
        CloudProviderApiFamily.GEMINI_CONTENT_GENERATION
      "https://openrouter.ai/api/v1/chat/completions" ->
        CloudProviderApiFamily.OPENROUTER_CHAT_COMPLETIONS
      "https://openrouter.ai/api/v1/embeddings" ->
        CloudProviderApiFamily.OPENROUTER_EMBEDDINGS
      "https://openrouter.ai/api/v1/images" ->
        CloudProviderApiFamily.OPENROUTER_IMAGES
      else -> null
    }
  }
  if (route.endpointTemplate.isNullOrBlank()) add("Executable adapter has no non-streaming endpoint.")
  if (route.streamingEndpointTemplate.isNullOrBlank() && route.streamingHeaders.isNotEmpty()) add("Streaming headers are declared without a streaming endpoint.")
  if (!route.endpointTemplate.isNullOrBlank() && inferFamily(route.endpointTemplate) != route.apiFamily) {
    add("Non-streaming endpoint does not match its declared API family.")
  }
  if (!route.streamingEndpointTemplate.isNullOrBlank() && inferFamily(route.streamingEndpointTemplate) != route.apiFamily) {
    add("Streaming endpoint does not match its declared API family.")
  }
  if (route.requestFormat.isBlank() || route.responseFormat.isBlank() || route.lifecycle.isBlank()) {
    add("Request, response, and lifecycle metadata must all be present.")
  }
  if (route.provider == CloudProvider.GEMINI_DEVELOPER && route.apiFamily != CloudProviderApiFamily.GEMINI_INTERACTIONS) {
    val documentedMethod = route.endpointTemplate?.substringAfterLast(':')
    if (!route.endpointTemplate.isNullOrBlank() && documentedMethod !in route.exactModelMethods) {
      add("Gemini endpoint method does not match its exact-model method declaration.")
    }
  }
  if (route.evidenceSource.isBlank()) add("Provider route evidence source is missing.")
}

/** Provider exposure is separate from Gallery implementation. Unknown routes stay unknown. */
class ProviderOperationRegistry(definitions: Collection<ProviderOperationDefinition>) {
  private val definitionsByKey = definitions.associateBy { it.provider to it.operation }.also {
    require(it.size == definitions.size) { "Provider operation registry contains duplicate provider/operation keys." }
  }

  fun definition(provider: CloudProvider, operation: CloudOperation): ProviderOperationDefinition? =
    definitionsByKey[provider to operation]

  fun all(): List<ProviderOperationDefinition> = definitionsByKey.values.toList()

  fun routeConsistencyIssues(adapter: GalleryAdapterContract): List<String> {
    val route = definition(adapter.provider, adapter.operation)
      ?: return listOf("No provider route definition exists for this adapter operation.")
    return providerAdapterRouteConsistencyIssues(route, adapter)
  }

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
  GEMINI_IMAGE_GENERATION_JSON("CloudInferenceTransportTest", "geminiImageGenerationParsesInlineImageAndText"),
  GEMINI_IMAGE_EDITING_JSON("CloudInferenceTransportTest", "geminiImageEditingSerializesReferenceImageAndParsesInlineImage"),
  GEMINI_IMAGE_OUTPUT_VALIDATION("CloudInferenceTransportTest", "geminiRejectsMalformedGeneratedImageParts"),
  GEMINI_IMAGE_INTERACTION_HEADERS("CloudInferenceTransportTest", "geminiImageInteractionUsesApiRevisionAndApiKeyHeaders"),
  GEMINI_IMAGE_INTERACTION_STATELESS_REQUEST("CloudInferenceTransportTest", "geminiImageInteractionOmitsUnsupportedStateFields"),
  GEMINI_IMAGE_INTERACTION_ERROR("CloudInferenceTransportTest", "geminiImageInteractionNormalizesProviderError"),
  IMAGE_INPUT_COUNT_LIMIT("CloudInferenceTransportTest", "imageUnderstandingRejectsMoreThanTenImagesBeforeEitherProviderDispatches"),
  IMAGE_REQUEST_PAYLOAD_LIMIT("CloudInferenceTransportTest", "imageUnderstandingRejectsAggregatePayloadOverLimitBeforeDispatch"),
  IMAGE_MIME_PREFLIGHT("CloudInferenceTransportTest", "imageUnderstandingRejectsUnsupportedImageMimeBeforeEitherProviderDispatches"),
  REMOTE_IMAGE_MIME_PREFLIGHT("CloudInferenceTransportTest", "geminiRejectsUnsupportedRemoteAskImageMimeBeforeDispatch"),
  GEMINI_AUDIO_JSON("CloudInferenceTransportTest", "geminiAudioTranscriptionSerializesAuthenticatedAudioAndReturnsText"),
  GEMINI_VIDEO_JSON("CloudInferenceTransportTest", "geminiVideoAnalysisSupportsInlineAndLargeProviderHostedVideoFiles"),
  GEMINI_DOCUMENT_JSON("CloudInferenceTransportTest", "geminiSerializesPdfAsInlineDataWithoutProviderRequest"),
  GEMINI_ATTACHMENT_ROLE_PREFLIGHT("CloudInferenceTransportTest", "geminiRejectsAttachmentsOnNonUserMessagesBeforeDispatch"),
  GEMINI_MIME_NORMALIZATION("CloudInferenceTransportTest", "geminiNormalizesMimeTypeCaseAndParametersBeforeSerialization"),
  GEMINI_JSON_RESPONSE_VALIDATION("CloudInferenceTransportTest", "geminiRejectsBlockedAndMalformedNonStreamingResponses"),
  GEMINI_STREAM_TOOL_VALIDATION("CloudInferenceTransportTest", "geminiRejectsMalformedStreamedFunctionCalls"),
  OPENROUTER_JSON_RESPONSE_VALIDATION("CloudInferenceTransportTest", "openRouterRejectsMalformedNonStreamingResponses"),
  OPENROUTER_TEXT_BLOCKS("CloudInferenceTransportTest", "openRouterParsesTextContentBlocksAndRejectsUnsupportedOutput"),
  STREAM_IDLE_TIMEOUT("CloudInferenceTransportTest", "readCloudSseLineEnforcesIdleTimeoutAndPropagatesCancellation"),
  GEMINI_SSE_FRAMING("CloudInferenceTransportTest", "geminiHandlesSseCommentsAndMultilineData"),
  OPENROUTER_SSE_FRAMING("CloudInferenceTransportTest", "openRouterHandlesSseCommentsMultilineDataAndUsageChunks"),
  OPENROUTER_STREAM_TOOL_VALIDATION("CloudInferenceTransportTest", "openRouterRejectsMalformedStreamedToolCallFragments"),
  OPENROUTER_ERROR_EVENT("CloudInferenceTransportTest", "openRouterNormalizesInBandErrorEventsAndGenerationIds"),
  OPENROUTER_RATE_LIMIT_METADATA("CloudInferenceTransportTest", "openRouterReturnsRateLimitHeadersAndRequestTiming"),
  OPENROUTER_ATTACHMENT_MIME_PREFLIGHT("CloudInferenceTransportTest", "openRouterRejectsUnsupportedAttachmentMimeBeforeDispatch"),
  OPENROUTER_ATTACHMENT_ROLE_PREFLIGHT("CloudInferenceTransportTest", "openRouterRejectsAttachmentsOnNonUserMessagesBeforeDispatch"),
  OPENROUTER_MIME_NORMALIZATION("CloudInferenceTransportTest", "openRouterNormalizesMimeTypeCaseAndParametersBeforeSerialization"),
  OPENROUTER_TEXT_STREAM("CloudInferenceTransportTest", "openRouterTextStreamingCompletesWithoutToolCalls"),
  OPENROUTER_TEXT_JSON("CloudInferenceTransportTest", "openRouterTextOperationsCompleteJsonRoundTrip"),
  OPENROUTER_ATTACHMENT_STREAM("CloudInferenceTransportTest", "openRouterSupportedAttachmentOperationsCompleteStreamingRoundTrip"),
  OPENROUTER_IMAGE_JSON("CloudInferenceTransportTest", "openRouterImageUnderstandingSerializesImageAndParsesText"),
  OPENROUTER_IMAGE_GENERATION_JSON("CloudInferenceTransportTest", "openRouterImagesApiGeneratesAndParsesBoundedInlineArtifacts"),
  OPENROUTER_IMAGE_NO_REPLAY("CloudInferenceTransportTest", "openRouterImagesApiDoesNotRetryBillableFailures"),
  OPENROUTER_IMAGE_EDITING_JSON("CloudInferenceTransportTest", "openRouterImagesApiSendsLocalReferencesAsBase64DataUrls"),
  OPENROUTER_AUDIO_JSON("CloudInferenceTransportTest", "openRouterAudioTranscriptionSerializesAudioAndParsesText"),
  OPENROUTER_VIDEO_CHAT_REJECTION("CloudInferenceTransportTest", "openRouterVideoAnalysisIsRejectedUntilResponsesAdapterExists"),
  OPENROUTER_DOCUMENT_JSON("CloudInferenceTransportTest", "openRouterSerializesPdfUsingDocumentedFileContentPart"),
  GEMINI_AUTH_FAILURE("CloudInferenceTransportTest", "geminiHttpAuthenticationFailureIsNormalizedWithoutRetrying"),
  GEMINI_TRANSIENT_FAILURE("CloudInferenceTransportTest", "gemini503ExhaustsBoundedRetryAndDoesNotExposeProviderBody"),
  GEMINI_TOOL_CALLS("CloudInferenceTransportTest", "geminiStreamingReturnsStructuredFunctionCallsWithoutExecutingThem"),
  OPENROUTER_ACCESS_FAILURE("CloudInferenceTransportTest", "openRouterForbiddenFailureIncludesProviderReasonWithoutRetryClassification"),
  OPENROUTER_STREAM_TERMINATION("CloudInferenceTransportTest", "openRouterRejectsStreamThatEndsWithoutDoneMarker"),
  OPENROUTER_TOOL_STREAM("CloudInferenceTransportTest", "openRouterStreamingReassemblesFragmentedToolArgumentsAndUsage"),
  OPENROUTER_TOOL_JSON("CloudInferenceTransportTest", "openRouterNonStreamingReusesProviderIdsForAssistantCallsAndToolResults"),
  GEMINI_RETRY_BOUNDARY("CloudInferenceRetryTest", "streamRetriesServerFailureBeforeAnyEvent"),
  OPENROUTER_RETRY_BOUNDARY("CloudInferenceRetryTest", "streamRetriesTransientRateLimitBeforeAnyEvent"),
  RATE_LIMIT_DO_NOT_RETRY("CloudInferenceRetryTest", "streamHonorsProviderDoNotRetryRateLimitSignal"),
  RETRY_AFTER_PARSING("CloudInferenceRetryTest", "retryAfterSupportsDeltaSecondsAndHttpDates"),
  CANCELLATION_BOUNDARY("CloudInferenceRetryTest", "cancellationIsNeverRetried"),
  ROUTE_CONTRACT_CONSISTENCY("CloudCapabilityDiscoveryTest", "providerRouteAndAdapterMetadataMustRemainMechanicallyConsistent"),
  ROUTE_CONTRACT_DRIFT("CloudCapabilityDiscoveryTest", "providerRouteHeaderAndEndpointFamilyDriftAreRejected"),
  FILE_TRANSPORT_GEMINI_CONSTRAINTS("CloudFileTransportContractTest", "geminiFileConstraintsAllowVideoAndUseExpiringResumableLifecycle"),
  FILE_TRANSPORT_OPENROUTER_CONSTRAINTS("CloudFileTransportContractTest", "openRouterFileConstraintsRejectMovAndUsePersistentNonResumableLifecycle"),
  FILE_TRANSPORT_SOURCE_VALIDATION("CloudFileTransportContractTest", "uploadSourceValidationRejectsEmptyFilesOversizeAndUnsupportedMime"),
  GEMINI_FILE_UPLOAD("CloudFileTransportTest", "geminiResumableUploadStreamsAndReturnsActiveFileReference"),
  OPENROUTER_FILE_UPLOAD("CloudFileTransportTest", "openRouterUploadUsesMultipartAndDoesNotInventProviderUriOrExpiry"),
  FILE_TRANSPORT_REGISTRY("CloudFileTransportTest", "registrySelectsExactlyOneTransportForEachProvider"),
  GEMINI_REMOTE_FILE_HANDOFF("CloudFileTransportTest", "geminiInferenceMessageUsesRemoteFileUriWithoutInliningBytes"),
  OPENROUTER_FILE_REFERENCE_REJECTION("CloudInferenceTransportTest", "openRouterRejectsWorkspaceFileIdsBeforeChatCompletionsDispatch"),
  GEMINI_FILE_METADATA_DELETE("CloudFileTransportTest", "geminiRetrieveAndDeleteUseCanonicalFilesResourcePath"),
  OPENROUTER_FILE_METADATA_DELETE("CloudFileTransportTest", "openRouterRetrieveAndDeleteUseWorkspaceFileId"),
  GEMINI_FILE_RESUME("CloudFileTransportTest", "geminiResumesFromProviderReportedOffsetAfterInterruptedChunk"),
  GEMINI_FILE_PROCESSING_POLL("CloudFileTransportTest", "geminiWaitsForProcessingFileToBecomeActive"),
  GEMINI_FILE_FINALIZE_RECOVERY("CloudFileTransportTest", "geminiRecoversFileMetadataWhenFinalizeResponseIsLost"),
  GEMINI_FILE_CANCEL_CLEANUP("CloudFileTransportTest", "geminiCancellationAfterFinalizeCleansUpCreatedRemoteFile"),
  OPENROUTER_FILE_NO_REPLAY("CloudFileTransportTest", "openRouterInterruptedMultipartUploadIsNotAutomaticallyReplayed"),
  FILE_TEMPORARY_UPLOAD_CLEANUP("CloudFileTransportContractTest", "temporaryUploadCleanupRunsAfterSuccessFailureAndCancellation"),
  LOCAL_EMBEDDING_TYPED_DISPATCH("LocalEmbeddingProviderTest", "localAdapterPreservesItemOrderAndUsesTypedDispatch"),
  LOCAL_EMBEDDING_CAPABILITY_GATES("LocalEmbeddingProviderTest", "localAdapterRejectsUnsupportedAudioAndMixedModalityRequests"),
  LOCAL_EMBEDDING_VECTOR_VALIDATION("LocalEmbeddingProviderTest", "localAdapterRejectsDimensionMismatchAndNonFiniteVectors"),
  LOCAL_EMBEDDING_VIDEO_PREFLIGHT("LocalEmbeddingProviderTest", "localAdapterRejectsVideoPartsBeforeCallingTheOnDeviceEmbedder"),
  OPENROUTER_EMBEDDING_CATALOG("OpenRouterEmbeddingApiTest", "dedicatedCatalogUsesEmbeddingEndpointAndValidatesCompletePagination"),
  OPENROUTER_EMBEDDING_BATCH("OpenRouterEmbeddingApiTest", "embeddingTransportSendsTextBatchAndPreservesResponseOrder"),
  OPENROUTER_EMBEDDING_PREFLIGHT("OpenRouterEmbeddingApiTest", "embeddingTransportRejectsUnsupportedImageAndAudioInputsBeforeDispatch"),
  OPENROUTER_EMBEDDING_RESPONSE_VALIDATION("OpenRouterEmbeddingApiTest", "embeddingTransportRejectsMalformedIndicesDimensionsAndModelIdentity"),
  OPENROUTER_EMBEDDING_RETRY("OpenRouterEmbeddingApiTest", "embeddingTransportRetriesTransientServerFailureButNotPermissionFailure"),
  OPENROUTER_EMBEDDING_CANCELLATION("OpenRouterEmbeddingApiTest", "embeddingTransportPropagatesCancellationWithoutRetrying"),
  OPENROUTER_EMBEDDING_REMOTE_IMAGE("OpenRouterEmbeddingApiTest", "embeddingTransportSerializesRemoteImageUrlsWithoutClaimingLocalByteSupport"),
  OPENROUTER_EMBEDDING_REMOTE_IMAGE_URL_SAFETY("OpenRouterEmbeddingApiTest", "remoteImageUrlRejectsUnsafeHostsAndRedactsSignedQuery"),
  GEMINI_EMBEDDING_BATCH("GeminiEmbeddingApiTest", "embeddingBatchSerializesMixedPartsAndPreservesIndependentItemOrder"),
  GEMINI_EMBEDDING_PREFLIGHT("GeminiEmbeddingApiTest", "embeddingPreflightRejectsUnsupportedMediaAndProviderLimitViolations"),
  GEMINI_EMBEDDING_RESPONSE_VALIDATION("GeminiEmbeddingApiTest", "embeddingResponseRejectsMissingVectorsWrongDimensionsAndNonFiniteValues"),
  GEMINI_EMBEDDING_ERROR_METADATA("GeminiEmbeddingApiTest", "embeddingHttpErrorsPreserveRateLimitAndRequestCorrelationMetadata"),
  GEMINI_EMBEDDING_RETRY("GeminiEmbeddingApiTest", "embeddingTransportRetriesTransientServerFailureButNotRateLimitOrQuotaFailure"),
  GEMINI_EMBEDDING_CANCELLATION("GeminiEmbeddingApiTest", "embeddingTransportPropagatesCancellationWithoutRetrying"),
  GEMINI_EMBEDDING_FACTORY_EVIDENCE("GeminiEmbeddingApiTest", "embeddingFactoryRequiresExactGeminiModelAndEmbedMethodEvidence"),
  OPENROUTER_EMBEDDING_CATALOG_PERSISTENCE("OpenRouterEmbeddingCatalogRepositoryTest", "cacheRoundTripPreservesDedicatedCatalogAndRejectsIncompleteSnapshots"),
  GEMINI_EMBEDDING_PICKER_EVIDENCE("CloudEmbeddingSelectionTest", "geminiPickerRequiresExactModelAndEmbedContentMethod"),
  OPENROUTER_EMBEDDING_PICKER_EVIDENCE("CloudEmbeddingSelectionTest", "openRouterPickerRequiresDedicatedEndpointAndExecutableTextInput"),
  EMBEDDING_SELECTION_ACCESS_GATES("CloudEmbeddingSelectionTest", "embeddingSelectionRequiresIndependentCredentialAccountConsentAndCostGates"),
  EMBEDDING_ACCOUNT_ACCESS_PREFLIGHT("CloudRuntimeAccountEligibilityTest", "embeddingAccountEligibilityUsesExactEmbeddingMethodAndUserFilteredModality"),
  EMBEDDING_CAPABILITY_GROUP_FILTER("CloudEmbeddingSelectionTest", "embeddingCapabilityGroupIsIndependentAndRequiresValidatedProviderAdapters"),
  ASYNC_JOB_HANDLE_CONTRACT("CloudAsyncJobsContractTest", "jobHandleRequiresExactIdentityAndValidExpiry"),
  ASYNC_JOB_STATE_CONTRACT("CloudAsyncJobsContractTest", "jobSnapshotsEnforceProgressTerminalFailureAndArtifactRules"),
  ASYNC_JOB_POLL_POLICY("CloudAsyncJobsContractTest", "pollingPolicyIsBoundedAndMonotonic"),
  TYPED_MEDIA_ARTIFACT_CONTRACT("CloudAsyncJobsContractTest", "typedArtifactContentChecksMimeLengthAndSafeFilename"),
  ASYNC_JOB_CONSENT_GATE("CloudAsyncJobsContractTest", "jobSubmissionRequiresConsentAndCostAcknowledgement"),
  GEMINI_INTERACTION_JOB_SUBMIT("GeminiInteractionsJobTransportTest", "submitCreatesStoredBackgroundInteractionWithExactModelAndApiKey"),
  GEMINI_INTERACTION_JOB_RECONCILE("GeminiInteractionsJobTransportTest", "getReconcilesExistingInteractionWithoutResubmission"),
  GEMINI_INTERACTION_JOB_CANCEL("GeminiInteractionsJobTransportTest", "cancelUsesProviderCancellationEndpointAndNormalizesState"),
  GEMINI_INTERACTION_JOB_DELETE("GeminiInteractionsJobTransportTest", "deleteRemovesOnlyTheStoredInteractionResource"),
  GEMINI_INTERACTION_JOB_ERROR("GeminiInteractionsJobTransportTest", "providerErrorsRemainNormalizedAndAreNotAutomaticallyRetried"),
  GEMINI_INTERACTION_ARTIFACT_EXTRACTION("GeminiInteractionsJobTransportTest", "completedInteractionExposesTypedInlineArtifactReferences"),
  GEMINI_ARTIFACT_BOUNDED_DOWNLOAD("GeminiInteractionsArtifactTransportTest", "downloadRetrievesOnlyTheReferencedInlineArtifact"),
  GEMINI_ARTIFACT_SIZE_PREFLIGHT("GeminiInteractionsArtifactTransportTest", "declaredOversizeArtifactIsRejectedBeforeNetworkRequest"),
  GEMINI_ARTIFACT_EXPIRY_PREFLIGHT("GeminiInteractionsArtifactTransportTest", "expiredArtifactIsRejectedBeforeNetworkRequest"),
  CLOUD_ASYNC_JOB_STORE("CloudAsyncWorkStoreTest", "jobSnapshotsSurviveStoreRecreationAndPendingJobsCanBeReconciled"),
  CLOUD_ASYNC_JOB_COORDINATOR("CloudAsyncWorkStoreTest", "coordinatorPersistsAcceptedJobBeforeReturningAndDoesNotResubmitOnRecreation"),
  CLOUD_ARTIFACT_REPOSITORY_DOWNLOAD("CloudAsyncWorkStoreTest", "artifactRepositoryDownloadsAndPersistsWithExplicitGalleryRetention"),
  CLOUD_ASYNC_JOB_EXPIRY("CloudAsyncWorkStoreTest", "expiredProviderJobsBecomeTerminalAndAreNotReturnedAsPending"),
  CLOUD_ASYNC_JOB_REMOTE_EXPIRY("CloudAsyncWorkStoreTest", "providerNotFoundReconcilesToExpiredSnapshotWithoutInventingAnExpiryTime"),
  CLOUD_ARTIFACT_STORE_RETENTION("CloudAsyncWorkStoreTest", "artifactsRoundTripWithDigestAndExplicitRetention"),
  CLOUD_ARTIFACT_STORE_CORRUPTION("CloudAsyncWorkStoreTest", "artifactDigestMismatchFailsClosed"),
  CLOUD_ARTIFACT_STORE_PRUNE("CloudAsyncWorkStoreTest", "expiredArtifactsArePrunedAndUnavailable"),
  GEMINI_VIDEO_EXACT_MODEL_GATE("GeminiInteractionsOperationPolicyTest", "videoGenerationRequiresExactOmniModelAndVideoResponseFormat"),
  GEMINI_INTERACTIONS_TEXT_MODEL_GATE("GeminiInteractionsOperationPolicyTest", "backgroundTextJobsRequireExactDocumentedModelAndSupportedOperation"),
  GEMINI_VIDEO_ACCOUNT_ACCESS_PREFLIGHT("CloudRuntimeAccountEligibilityTest", "geminiVideoGenerationAccountEligibilityRequiresExactOmniModelListing"),
  GEMINI_INTERACTIONS_URI_ARTIFACT("GeminiInteractionsJobTransportTest", "completedInteractionPreservesCloudStorageUriArtifactWithoutFetchingIt"),
  GEMINI_ARTIFACT_URI_REJECTION("GeminiInteractionsArtifactTransportTest", "cloudStorageUriIsNotFetchedByApiKeyTransport"),
  GEMINI_JOB_DELETE_STATE("GeminiInteractionsJobTransportTest", "deleteRejectsNonTerminalInteractionBeforeRemoteDelete"),
  GEMINI_INTERACTION_ASYNC_ERROR_NORMALIZATION("GeminiInteractionsJobTransportTest", "failedInteractionNormalizesAsyncQuotaWithoutExposingProviderMessage"),
}

private fun requiredGalleryAdapterTestCoverage(
  provider: CloudProvider,
  operation: CloudOperation,
): Set<GalleryAdapterTestCase> {
  if (operation == CloudOperation.VIDEO_GENERATION) {
    return if (provider == CloudProvider.GEMINI_DEVELOPER) setOf(
      GalleryAdapterTestCase.ASYNC_JOB_HANDLE_CONTRACT,
      GalleryAdapterTestCase.ASYNC_JOB_STATE_CONTRACT,
      GalleryAdapterTestCase.ASYNC_JOB_POLL_POLICY,
      GalleryAdapterTestCase.TYPED_MEDIA_ARTIFACT_CONTRACT,
      GalleryAdapterTestCase.ASYNC_JOB_CONSENT_GATE,
      GalleryAdapterTestCase.GEMINI_INTERACTION_JOB_SUBMIT,
      GalleryAdapterTestCase.GEMINI_INTERACTION_JOB_RECONCILE,
      GalleryAdapterTestCase.GEMINI_INTERACTION_JOB_CANCEL,
      GalleryAdapterTestCase.GEMINI_INTERACTION_JOB_DELETE,
      GalleryAdapterTestCase.GEMINI_INTERACTION_JOB_ERROR,
      GalleryAdapterTestCase.GEMINI_INTERACTION_ARTIFACT_EXTRACTION,
      GalleryAdapterTestCase.GEMINI_ARTIFACT_BOUNDED_DOWNLOAD,
      GalleryAdapterTestCase.GEMINI_ARTIFACT_SIZE_PREFLIGHT,
      GalleryAdapterTestCase.GEMINI_ARTIFACT_EXPIRY_PREFLIGHT,
      GalleryAdapterTestCase.CLOUD_ASYNC_JOB_STORE,
      GalleryAdapterTestCase.CLOUD_ASYNC_JOB_COORDINATOR,
      GalleryAdapterTestCase.CLOUD_ARTIFACT_REPOSITORY_DOWNLOAD,
      GalleryAdapterTestCase.CLOUD_ASYNC_JOB_EXPIRY,
      GalleryAdapterTestCase.CLOUD_ASYNC_JOB_REMOTE_EXPIRY,
      GalleryAdapterTestCase.CLOUD_ARTIFACT_STORE_RETENTION,
      GalleryAdapterTestCase.CLOUD_ARTIFACT_STORE_CORRUPTION,
      GalleryAdapterTestCase.CLOUD_ARTIFACT_STORE_PRUNE,
      GalleryAdapterTestCase.GEMINI_VIDEO_EXACT_MODEL_GATE,
      GalleryAdapterTestCase.GEMINI_INTERACTIONS_TEXT_MODEL_GATE,
      GalleryAdapterTestCase.GEMINI_VIDEO_ACCOUNT_ACCESS_PREFLIGHT,
      GalleryAdapterTestCase.GEMINI_INTERACTIONS_URI_ARTIFACT,
      GalleryAdapterTestCase.GEMINI_ARTIFACT_URI_REJECTION,
      GalleryAdapterTestCase.GEMINI_JOB_DELETE_STATE,
      GalleryAdapterTestCase.GEMINI_INTERACTION_ASYNC_ERROR_NORMALIZATION,
      GalleryAdapterTestCase.ROUTE_CONTRACT_CONSISTENCY,
      GalleryAdapterTestCase.ROUTE_CONTRACT_DRIFT,
      GalleryAdapterTestCase.CANCELLATION_BOUNDARY,
    ) else emptySet()
  }
  if (operation == CloudOperation.EMBEDDINGS) {
    return when (provider) {
      CloudProvider.GEMINI_DEVELOPER -> setOf(
        GalleryAdapterTestCase.GEMINI_EMBEDDING_BATCH,
        GalleryAdapterTestCase.GEMINI_EMBEDDING_PREFLIGHT,
        GalleryAdapterTestCase.GEMINI_EMBEDDING_RESPONSE_VALIDATION,
        GalleryAdapterTestCase.GEMINI_EMBEDDING_ERROR_METADATA,
        GalleryAdapterTestCase.GEMINI_EMBEDDING_RETRY,
        GalleryAdapterTestCase.GEMINI_EMBEDDING_CANCELLATION,
        GalleryAdapterTestCase.GEMINI_EMBEDDING_FACTORY_EVIDENCE,
        GalleryAdapterTestCase.GEMINI_EMBEDDING_PICKER_EVIDENCE,
        GalleryAdapterTestCase.EMBEDDING_SELECTION_ACCESS_GATES,
        GalleryAdapterTestCase.EMBEDDING_ACCOUNT_ACCESS_PREFLIGHT,
        GalleryAdapterTestCase.EMBEDDING_CAPABILITY_GROUP_FILTER,
      )
      CloudProvider.OPENROUTER -> setOf(
        GalleryAdapterTestCase.OPENROUTER_EMBEDDING_CATALOG,
        GalleryAdapterTestCase.OPENROUTER_EMBEDDING_BATCH,
        GalleryAdapterTestCase.OPENROUTER_EMBEDDING_PREFLIGHT,
        GalleryAdapterTestCase.OPENROUTER_EMBEDDING_RESPONSE_VALIDATION,
        GalleryAdapterTestCase.OPENROUTER_EMBEDDING_RETRY,
        GalleryAdapterTestCase.OPENROUTER_EMBEDDING_CANCELLATION,
        GalleryAdapterTestCase.OPENROUTER_EMBEDDING_REMOTE_IMAGE,
        GalleryAdapterTestCase.OPENROUTER_EMBEDDING_REMOTE_IMAGE_URL_SAFETY,
        GalleryAdapterTestCase.OPENROUTER_EMBEDDING_CATALOG_PERSISTENCE,
        GalleryAdapterTestCase.OPENROUTER_EMBEDDING_PICKER_EVIDENCE,
        GalleryAdapterTestCase.EMBEDDING_SELECTION_ACCESS_GATES,
        GalleryAdapterTestCase.EMBEDDING_ACCOUNT_ACCESS_PREFLIGHT,
        GalleryAdapterTestCase.EMBEDDING_CAPABILITY_GROUP_FILTER,
      )
    }
  }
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
      GalleryAdapterTestCase.OPENROUTER_RATE_LIMIT_METADATA,
    )
  } + setOf(
    GalleryAdapterTestCase.STREAM_IDLE_TIMEOUT,
    GalleryAdapterTestCase.CANCELLATION_BOUNDARY,
    GalleryAdapterTestCase.RETRY_AFTER_PARSING,
    GalleryAdapterTestCase.RATE_LIMIT_DO_NOT_RETRY,
    GalleryAdapterTestCase.ROUTE_CONTRACT_CONSISTENCY,
    GalleryAdapterTestCase.ROUTE_CONTRACT_DRIFT,
  )
  val operationCoverage = when (provider) {
    CloudProvider.GEMINI_DEVELOPER -> when (operation) {
      CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION -> setOf(
        GalleryAdapterTestCase.GEMINI_TEXT_STREAM,
        GalleryAdapterTestCase.GEMINI_TEXT_JSON,
        GalleryAdapterTestCase.GEMINI_JSON_RESPONSE_VALIDATION,
        GalleryAdapterTestCase.GEMINI_STREAM_TOOL_VALIDATION,
        GalleryAdapterTestCase.GEMINI_SSE_FRAMING,
      )
      CloudOperation.IMAGE_UNDERSTANDING -> setOf(GalleryAdapterTestCase.GEMINI_ATTACHMENT_STREAM, GalleryAdapterTestCase.GEMINI_IMAGE_JSON, GalleryAdapterTestCase.IMAGE_INPUT_COUNT_LIMIT, GalleryAdapterTestCase.IMAGE_REQUEST_PAYLOAD_LIMIT, GalleryAdapterTestCase.IMAGE_MIME_PREFLIGHT, GalleryAdapterTestCase.REMOTE_IMAGE_MIME_PREFLIGHT, GalleryAdapterTestCase.GEMINI_ATTACHMENT_ROLE_PREFLIGHT, GalleryAdapterTestCase.GEMINI_MIME_NORMALIZATION)
      CloudOperation.IMAGE_EDITING, CloudOperation.IMAGE_GENERATION -> setOf(
        GalleryAdapterTestCase.GEMINI_IMAGE_GENERATION_JSON,
        GalleryAdapterTestCase.GEMINI_IMAGE_EDITING_JSON,
        GalleryAdapterTestCase.GEMINI_IMAGE_OUTPUT_VALIDATION,
        GalleryAdapterTestCase.GEMINI_IMAGE_INTERACTION_HEADERS,
        GalleryAdapterTestCase.GEMINI_IMAGE_INTERACTION_STATELESS_REQUEST,
        GalleryAdapterTestCase.GEMINI_IMAGE_INTERACTION_ERROR,
        GalleryAdapterTestCase.GEMINI_AUTH_FAILURE,
        GalleryAdapterTestCase.GEMINI_TRANSIENT_FAILURE,
        GalleryAdapterTestCase.GEMINI_RETRY_BOUNDARY,
        GalleryAdapterTestCase.CANCELLATION_BOUNDARY,
        GalleryAdapterTestCase.ROUTE_CONTRACT_CONSISTENCY,
        GalleryAdapterTestCase.ROUTE_CONTRACT_DRIFT,
      )
      CloudOperation.AUDIO_TRANSCRIPTION -> setOf(GalleryAdapterTestCase.GEMINI_ATTACHMENT_STREAM, GalleryAdapterTestCase.GEMINI_AUDIO_JSON, GalleryAdapterTestCase.GEMINI_ATTACHMENT_ROLE_PREFLIGHT, GalleryAdapterTestCase.GEMINI_MIME_NORMALIZATION)
      CloudOperation.VIDEO_ANALYSIS -> setOf(GalleryAdapterTestCase.GEMINI_ATTACHMENT_STREAM, GalleryAdapterTestCase.GEMINI_VIDEO_JSON, GalleryAdapterTestCase.GEMINI_ATTACHMENT_ROLE_PREFLIGHT, GalleryAdapterTestCase.GEMINI_MIME_NORMALIZATION)
      CloudOperation.DOCUMENT_ANALYSIS -> setOf(GalleryAdapterTestCase.GEMINI_ATTACHMENT_STREAM, GalleryAdapterTestCase.GEMINI_DOCUMENT_JSON, GalleryAdapterTestCase.GEMINI_ATTACHMENT_ROLE_PREFLIGHT, GalleryAdapterTestCase.GEMINI_MIME_NORMALIZATION)
      else -> emptySet()
    }
    CloudProvider.OPENROUTER -> when (operation) {
      CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION -> setOf(
        GalleryAdapterTestCase.OPENROUTER_TEXT_STREAM,
        GalleryAdapterTestCase.OPENROUTER_TEXT_JSON,
        GalleryAdapterTestCase.OPENROUTER_JSON_RESPONSE_VALIDATION,
        GalleryAdapterTestCase.OPENROUTER_TEXT_BLOCKS,
        GalleryAdapterTestCase.OPENROUTER_SSE_FRAMING,
        GalleryAdapterTestCase.OPENROUTER_STREAM_TOOL_VALIDATION,
        GalleryAdapterTestCase.OPENROUTER_ERROR_EVENT,
      )
      CloudOperation.IMAGE_UNDERSTANDING -> setOf(GalleryAdapterTestCase.OPENROUTER_ATTACHMENT_STREAM, GalleryAdapterTestCase.OPENROUTER_IMAGE_JSON, GalleryAdapterTestCase.IMAGE_INPUT_COUNT_LIMIT, GalleryAdapterTestCase.IMAGE_REQUEST_PAYLOAD_LIMIT, GalleryAdapterTestCase.IMAGE_MIME_PREFLIGHT, GalleryAdapterTestCase.OPENROUTER_ATTACHMENT_MIME_PREFLIGHT, GalleryAdapterTestCase.OPENROUTER_ATTACHMENT_ROLE_PREFLIGHT, GalleryAdapterTestCase.OPENROUTER_MIME_NORMALIZATION)
      CloudOperation.IMAGE_EDITING -> setOf(GalleryAdapterTestCase.OPENROUTER_IMAGE_EDITING_JSON, GalleryAdapterTestCase.OPENROUTER_IMAGE_NO_REPLAY, GalleryAdapterTestCase.IMAGE_INPUT_COUNT_LIMIT, GalleryAdapterTestCase.IMAGE_REQUEST_PAYLOAD_LIMIT, GalleryAdapterTestCase.CANCELLATION_BOUNDARY, GalleryAdapterTestCase.ROUTE_CONTRACT_CONSISTENCY, GalleryAdapterTestCase.ROUTE_CONTRACT_DRIFT)
      CloudOperation.IMAGE_GENERATION -> setOf(GalleryAdapterTestCase.OPENROUTER_IMAGE_GENERATION_JSON, GalleryAdapterTestCase.OPENROUTER_IMAGE_NO_REPLAY, GalleryAdapterTestCase.CANCELLATION_BOUNDARY, GalleryAdapterTestCase.ROUTE_CONTRACT_CONSISTENCY, GalleryAdapterTestCase.ROUTE_CONTRACT_DRIFT)
      CloudOperation.AUDIO_TRANSCRIPTION -> setOf(GalleryAdapterTestCase.OPENROUTER_ATTACHMENT_STREAM, GalleryAdapterTestCase.OPENROUTER_AUDIO_JSON, GalleryAdapterTestCase.OPENROUTER_ATTACHMENT_MIME_PREFLIGHT, GalleryAdapterTestCase.OPENROUTER_ATTACHMENT_ROLE_PREFLIGHT, GalleryAdapterTestCase.OPENROUTER_MIME_NORMALIZATION)
      CloudOperation.DOCUMENT_ANALYSIS -> setOf(GalleryAdapterTestCase.OPENROUTER_ATTACHMENT_STREAM, GalleryAdapterTestCase.OPENROUTER_DOCUMENT_JSON, GalleryAdapterTestCase.OPENROUTER_ATTACHMENT_ROLE_PREFLIGHT, GalleryAdapterTestCase.OPENROUTER_MIME_NORMALIZATION)
      else -> emptySet()
    }
  }
  return if (operationCoverage.isEmpty()) emptySet() else lifecycle + operationCoverage
}

private fun requiredFunctionCallingTestCoverage(provider: CloudProvider): Set<GalleryAdapterTestCase> =
  when (provider) {
    CloudProvider.GEMINI_DEVELOPER -> setOf(GalleryAdapterTestCase.GEMINI_TOOL_CALLS)
    CloudProvider.OPENROUTER -> setOf(
      GalleryAdapterTestCase.OPENROUTER_TOOL_STREAM,
      GalleryAdapterTestCase.OPENROUTER_TOOL_JSON,
    )
  }

data class GalleryAdapterContract(
  val provider: CloudProvider,
  val operation: CloudOperation,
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
  val apiFamily: CloudProviderApiFamily = CloudProviderApiFamily.UNKNOWN,
  val providerRequestFormat: String = "",
  val providerResponseFormat: String = "",
  val providerLifecycle: String = "",
  val streamingHeaders: Set<String> = emptySet(),
) {
  /** A status flag alone cannot turn an incomplete or untested descriptor into an adapter. */
  val completeAndTested: Boolean
    get() = implementationStatus == GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED &&
      requiredGalleryAdapterTestCoverage(provider, operation).isNotEmpty() &&
      testCoverage.containsAll(requiredGalleryAdapterTestCoverage(provider, operation)) &&
      GalleryAdapterValidationEvidence.current?.covers(
        requiredGalleryAdapterTestCoverage(provider, operation),
      ) == true && ProviderOperationRegistry.default.routeConsistencyIssues(this).isEmpty() &&
      evidenceSources.isNotEmpty() &&
      modelMatchingRule.isNotBlank() && endpointSelection.isNotBlank() && httpMethod.isNotBlank() &&
      requiredHeaders.isNotEmpty() && requestSerialization.isNotBlank() && inputRequirements.isNotEmpty() &&
      contentFormatting.isNotBlank() && responseParsing.isNotBlank() && resultDelivery.isNotBlank() &&
      streamingOrAsyncLifecycle.isNotBlank() && errorHandling.isNotBlank() && cancellationBehavior.isNotBlank() &&
      authenticationRequirement.isNotBlank() && consentRequirement.isNotBlank() && costRequirement.isNotBlank()

  /** Tool invocation is an optional extension of text chat and has its own required tests. */
  val toolCallingCompleteAndTested: Boolean
    get() = operation in setOf(
      CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION,
    ) && completeAndTested &&
      testCoverage.containsAll(requiredFunctionCallingTestCoverage(provider)) &&
      GalleryAdapterValidationEvidence.current?.coversCases(requiredFunctionCallingTestCoverage(provider)) == true
}

/** Runtime registry has no eligibility cache: replacement registrations are visible immediately. */
class GalleryAdapterRegistry(contracts: Collection<GalleryAdapterContract> = emptyList()) {
  private val lock = Any()
  private val contractsByKey = linkedMapOf<Pair<CloudProvider, CloudOperation>, GalleryAdapterContract>()
  @Volatile private var currentVersion: Long = 0

  init {
    contracts.forEach(::register)
  }

  val version: Long get() = currentVersion

  fun register(contract: GalleryAdapterContract) = synchronized(lock) {
    contractsByKey[contract.provider to contract.operation] = contract
    currentVersion++
  }

  fun contract(provider: CloudProvider, operation: CloudOperation): GalleryAdapterContract? =
    synchronized(lock) { contractsByKey[provider to operation] }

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
  val routeConsistencyIssues: List<String> = emptyList(),
) {
  val adapterStatus: GalleryAdapterImplementationStatus
    get() = when {
      adapter == null -> GalleryAdapterImplementationStatus.NOT_IMPLEMENTED
      routeConsistencyIssues.isNotEmpty() -> GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED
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
) {
  /**
   * Keep composer diagnostics actionable: adapter failures can otherwise be hidden behind
   * preceding model/provider evidence explanations.
   */
  val diagnosticSummary: String
    get() = reasons.asSequence()
      .distinct()
      .sortedBy { reason ->
        when {
          reason.contains("adapter", ignoreCase = true) -> 0
          reason.contains("provider", ignoreCase = true) -> 1
          reason.contains("exact-model", ignoreCase = true) -> 2
          else -> 3
        }
      }
      .take(4)
      .joinToString(" ")
      .take(480)
      .takeIf(String::isNotBlank)
      .orEmpty()
}

/**
 * Joins exact-model facts, provider exposure, and end-to-end Gallery adapters. Results are
 * recomputed per query so a Registry refresh or adapter registration cannot leave stale eligibility.
 */
class CloudCapabilityDiscoveryEngine(
  private val providers: ProviderOperationRegistry = ProviderOperationRegistry.default,
  private val adapters: GalleryAdapterRegistry = GalleryAdapterRegistry.default,
  private val nowEpochMillis: () -> Long = System::currentTimeMillis,
) {
  fun discover(model: CloudModel, operation: CloudOperation): CloudOperationDiscovery {
    val identity = model.id.takeIf(String::isNotBlank)?.let { "${model.provider}:$it" }
    val staleEvidence = model.operationEvidenceModelIdentity?.let { owner -> identity != null && owner != identity } == true
    val evidence = if (staleEvidence) {
      CloudCapabilityEvidence(CloudEvidenceStatus.UNKNOWN, identity,
        explanation = "Cached operation evidence belongs to a different exact model identity and was rejected.")
    } else modelOperationEvidence(model, operation, identity)
    val providerEvidence = if (staleEvidence) {
      CloudCapabilityEvidence(CloudEvidenceStatus.UNKNOWN, identity,
        explanation = "Provider evidence was rejected because the cached model identity changed.")
    } else providerOperationEvidence(model, operation, identity, evidence)
    val adapter = adapters.contract(model.provider, operation)
    val routeIssues = adapter?.let { providers.routeConsistencyIssues(it) }.orEmpty()
    val adapterStatus = when {
      adapter == null -> GalleryAdapterImplementationStatus.NOT_IMPLEMENTED
      routeIssues.isNotEmpty() -> GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED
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
      routeIssues.forEach { add("Provider route/adapter mismatch: $it") }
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
      routeConsistencyIssues = routeIssues,
    )
  }

  fun discoverInterfaces(model: CloudModel): Map<CloudGalleryInterface, CloudInterfaceEligibility> =
    CloudGalleryInterface.entries.associateWith { interfaceId -> discoverInterface(model, interfaceId) }

  /** Model-directed Agent tools require verified function calling and its tested text adapter. */
  fun supportsFunctionCalling(model: CloudModel): Boolean =
    functionCallingEvidence(model).status == CloudEvidenceStatus.VERIFIED &&
      functionCallingAdapterStatus(model.provider) == GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED

  fun discoverInterface(model: CloudModel, interfaceId: CloudGalleryInterface): CloudInterfaceEligibility {
    // Interface membership is based on any verified, executable operation in that media domain.
    // Operation choice remains explicit later in the interface; no single analysis operation
    // stands in for Editing or Generation.
    val required = when (interfaceId) {
      CloudGalleryInterface.AI_CHAT, CloudGalleryInterface.AGENT_CHAT -> listOf(
        CloudOperation.TEXT_CONVERSATION,
      )
      CloudGalleryInterface.ASK_IMAGE -> listOf(
        CloudOperation.IMAGE_UNDERSTANDING,
        CloudOperation.IMAGE_EDITING,
        CloudOperation.IMAGE_GENERATION,
      )
      CloudGalleryInterface.AUDIO_SCRIBE -> AudioScribeOperation.entries.map { it.cloudOperation }
      // Keep Video Moment broad: any verified, Gallery-executable video operation
      // qualifies the model. The operation picker remains responsible for choosing among
      // analysis, editing, and generation routes the selected model can actually use.
      CloudGalleryInterface.VIDEO_MOMENT -> listOf(
        CloudOperation.VIDEO_ANALYSIS,
        CloudOperation.VIDEO_EDITING,
        CloudOperation.VIDEO_GENERATION,
      )
    }
    val operationResults = required.map { discover(model, it) }
    // Agent Chat is the model-directed Skills/MCP interface: it requires both verified
    // ordinary text conversation and independently verified, tested function calling.
    // AI Chat remains ordinary text-only conversation; Native Commands use their own runtime
    // and permission gates and are deliberately not part of this model eligibility predicate.
    val isAgentChat = interfaceId == CloudGalleryInterface.AGENT_CHAT
    val functionEvidence = if (isAgentChat) functionCallingEvidence(model) else null
    val functionAdapterStatus = if (isAgentChat) functionCallingAdapterStatus(model.provider) else null
    val functionCallingReady = isAgentChat &&
      functionEvidence?.status == CloudEvidenceStatus.VERIFIED &&
      functionAdapterStatus == GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED
    val textConversationReady = operationResults.any { it.eligible }
    val eligible = textConversationReady && (!isAgentChat || functionCallingReady)
    val reasons = buildList {
      if (!textConversationReady) {
        addAll(operationResults.filterNot { it.eligible }.flatMap { it.reasons })
      }
      if (isAgentChat && !functionCallingReady) {
        add(functionEvidence?.explanation ?: "Exact-model function/tool-calling evidence is unavailable.")
        when (functionAdapterStatus) {
          GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED -> Unit
          GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED ->
            add("Gallery function-calling adapter is implemented but its required tests are incomplete.")
          GalleryAdapterImplementationStatus.PARTIALLY_IMPLEMENTED ->
            add("Gallery function-calling adapter is only partially implemented.")
          GalleryAdapterImplementationStatus.NOT_IMPLEMENTED, null ->
            add("Gallery has no fully tested function-calling adapter for this provider.")
        }
      }
    }.distinct()
    return CloudInterfaceEligibility(
      interfaceId = interfaceId,
      eligible = eligible,
      operationResults = operationResults,
      functionCallingEvidence = functionEvidence,
      reasons = if (eligible) {
        if (isAgentChat) {
          listOf("Verified text conversation and tested function calling are available for Agent Chat.")
        } else {
          listOf("At least one relevant interface operation has verified model, provider, and Gallery adapter support.")
        }
      } else reasons,
    )
  }

  fun supportedInputModalities(model: CloudModel): Set<ModelModality> =
    CloudOperation.entries.asSequence()
      .filter { operation -> operation.inputModality != null && discover(model, operation).eligible }
      .mapNotNull(CloudOperation::inputModality)
      .toSet()

  private fun openRouterImageModelCapabilityEvidence(
    model: CloudModel,
    operation: CloudOperation,
    identity: String,
  ): CloudCapabilityEvidence {
    val metadata = model.registryMetadata
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, explanation = "Dedicated OpenRouter Images API evidence is missing.")
    if (metadata.exactModelId != model.id) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, explanation = "Dedicated Images API evidence does not match the exact model ID.")
    }
    val requiredKeys = listOf(
      "canonical_model_id",
      "image_api_input_modalities",
      "image_api_output_modalities",
      "image_api_provider_endpoints",
    )
    val fields = requiredKeys.mapNotNull(metadata.fieldEvidence::get)
    if (fields.size != requiredKeys.size) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, explanation = "Exact Images API modality and endpoint evidence is incomplete.")
    }
    if (fields.any {
      !fieldEvidenceIsFresh(metadata, it, ENDPOINT_FRESHNESS) ||
        !it.status.equals("VERIFIED", true) || !it.confidence.equals("HIGH", true)
    }) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, fields.flatMap { it.sources },
        "Dedicated Images API modality or endpoint evidence is stale or not independently verified.")
    }
    val root = runCatching {
      Json.parseToJsonElement(metadata.providerApiCapabilitiesJson).jsonObject
    }.getOrNull() ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, fields.flatMap { it.sources },
      "Dedicated Images API capability JSON is malformed.")
    val imageApi = root["image_api"] as? JsonObject
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, fields.flatMap { it.sources },
        "Dedicated Images API capability evidence is missing.")
    if (imageApi["model_id"]?.jsonPrimitive?.contentOrNull != model.id ||
      imageApi["is_stale"]?.jsonPrimitive?.booleanOrNull != false
    ) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, fields.flatMap { it.sources },
        "Dedicated Images API evidence is stale or belongs to a different exact model.")
    }
    val inputs = imageApi["input_modalities"]?.let { it as? JsonArray }?.let(::parseStringArray).orEmpty()
    val outputs = imageApi["output_modalities"]?.let { it as? JsonArray }?.let(::parseStringArray).orEmpty()
    if (inputs.isEmpty() || outputs.isEmpty()) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, fields.flatMap { it.sources },
        "Dedicated Images API model-level modalities are incomplete.")
    }
    val (requiredInputs, requiredOutputs) = requiredModalities(operation)
    val requiredInputNames = requiredInputs.map { it.name.lowercase(Locale.ROOT) }
    val requiredOutputNames = requiredOutputs.map { it.name.lowercase(Locale.ROOT) }
    val supported = requiredInputNames.all { it in inputs } &&
      requiredOutputNames.all { it in outputs }
    return evidence(
      if (supported) CloudEvidenceStatus.VERIFIED else CloudEvidenceStatus.UNSUPPORTED,
      identity,
      fields.flatMap { it.sources } + OPENROUTER_IMAGE_GENERATION_DOC,
      if (supported) {
        "Dedicated OpenRouter Images API model evidence establishes ${operation.label()} independently of Chat Completions."
      } else {
        "Dedicated OpenRouter Images API model modalities do not establish ${operation.label()}."
      },
    )
  }

  private fun modelOperationEvidence(
    model: CloudModel,
    operation: CloudOperation,
    identity: String?,
  ): CloudCapabilityEvidence {
    if (identity == null) return evidence(CloudEvidenceStatus.UNKNOWN, identity, explanation = "Exact model ID is missing.")
    if (model.provider == CloudProvider.OPENROUTER &&
      operation in setOf(CloudOperation.IMAGE_EDITING, CloudOperation.IMAGE_GENERATION)
    ) {
      return openRouterImageModelCapabilityEvidence(model, operation, identity)
    }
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

  private fun providerOperationEvidence(
    model: CloudModel,
    operation: CloudOperation,
    identity: String?,
    modelEvidence: CloudCapabilityEvidence,
  ): CloudCapabilityEvidence {
    val definition = providers.definition(model.provider, operation)
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, explanation = "Provider Operation Registry has no exact operation contract.")
    if (identity == null) return evidence(CloudEvidenceStatus.UNKNOWN, identity, listOf(definition.evidenceSource), "Exact model ID is missing.")
    if (definition.endpointTemplate.isNullOrBlank()) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, listOf(definition.evidenceSource), "Provider documentation does not establish a routable operation contract.")
    }
    if (model.provider == CloudProvider.GEMINI_DEVELOPER && operation == CloudOperation.VIDEO_GENERATION) {
      if (model.id != GEMINI_OMNI_VIDEO_MODEL_ID) {
        return evidence(
          CloudEvidenceStatus.UNSUPPORTED,
          identity,
          listOf(definition.evidenceSource),
          "Gemini Interactions video generation is restricted to the exact documented gemini-omni-1.2-flash model.",
        )
      }
      if (modelEvidence.status != CloudEvidenceStatus.VERIFIED) {
        return evidence(
          modelEvidence.status,
          identity,
          listOf(definition.evidenceSource) + modelEvidence.sources,
          "The exact Gemini Omni model is identified, but its verified text-input/video-output modality evidence is incomplete.",
        )
      }
      return evidence(
        CloudEvidenceStatus.VERIFIED,
        identity,
        listOf(definition.evidenceSource, GEMINI_INTERACTIONS_DOC),
        "The exact gemini-omni-1.2-flash model and its documented Interactions video-generation route are verified.",
      )
    }
    if (
      model.provider == CloudProvider.GEMINI_DEVELOPER &&
      operation in setOf(CloudOperation.IMAGE_EDITING, CloudOperation.IMAGE_GENERATION) &&
      model.id !in GEMINI_IMAGE_OUTPUT_MODEL_IDS
    ) {
      return evidence(
        CloudEvidenceStatus.UNSUPPORTED,
        identity,
        listOf(definition.evidenceSource),
        "The exact Gemini model ID is not in the documented Interactions API image generation/editing model set.",
      )
    }
    if (model.provider == CloudProvider.OPENROUTER) {
      if (definition.apiFamily == CloudProviderApiFamily.OPENROUTER_IMAGES) {
        return openRouterImageOperationEvidence(model, operation, identity, modelEvidence, definition)
      }
      val endpointEvidence = openRouterEndpointEvidence(model, operation, identity)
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
      when (model.provider) {
        CloudProvider.GEMINI_DEVELOPER -> add(GEMINI_FUNCTION_CALLING_DOC)
        CloudProvider.OPENROUTER -> add(OPENROUTER_TOOL_CALLING_DOC)
      }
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
        if (contract.toolCallingCompleteAndTested) GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED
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

  private fun openRouterImageOperationEvidence(
    model: CloudModel,
    operation: CloudOperation,
    identity: String?,
    modelEvidence: CloudCapabilityEvidence,
    definition: ProviderOperationDefinition,
  ): CloudCapabilityEvidence {
    val metadata = model.registryMetadata
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, explanation = "Dedicated OpenRouter Images API evidence is missing.")
    val requiredKeys = buildList {
      add("image_api_input_modalities")
      add("image_api_output_modalities")
      add("image_api_provider_endpoints")
      if (operation == CloudOperation.IMAGE_EDITING) add("image_api_supported_parameters")
    }
    val requiredFields = requiredKeys.mapNotNull(metadata.fieldEvidence::get)
    if (requiredFields.size != requiredKeys.size) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, listOf(definition.evidenceSource), "Exact Images API operation evidence is incomplete.")
    }
    if (requiredFields.any {
      !fieldEvidenceIsFresh(metadata, it, ENDPOINT_FRESHNESS) ||
        !it.status.equals("VERIFIED", true) || !it.confidence.equals("HIGH", true)
    }) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, requiredFields.flatMap { it.sources }, "Dedicated Images API evidence is stale or not independently verified.")
    }
    val root = runCatching {
      Json.parseToJsonElement(metadata.providerApiCapabilitiesJson).jsonObject
    }.getOrNull() ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, requiredFields.flatMap { it.sources }, "Dedicated Images API capability JSON is malformed.")
    val imageApi = root["image_api"] as? JsonObject
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, requiredFields.flatMap { it.sources }, "Exact Images API route details are missing.")
    if (imageApi["is_stale"]?.jsonPrimitive?.booleanOrNull != false) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, requiredFields.flatMap { it.sources }, "Cached Images API endpoint evidence is stale.")
    }
    val endpointPath = imageApi["endpoint_path"]?.jsonPrimitive?.contentOrNull
    if (endpointPath != "/api/v1/images/models/${model.id}/endpoints") {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, requiredFields.flatMap { it.sources }, "Images API endpoint evidence does not match the exact model ID.")
    }
    val endpoints = imageApi["provider_endpoints"] as? JsonArray
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, requiredFields.flatMap { it.sources }, "Exact Images API provider endpoints are missing.")
    if (endpoints.isEmpty()) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, requiredFields.flatMap { it.sources }, "No exact Images API provider endpoint is available.")
    }
    val inputs = imageApi["input_modalities"]?.let { it as? JsonArray }?.let(::parseStringArray).orEmpty()
    val outputs = imageApi["output_modalities"]?.let { it as? JsonArray }?.let(::parseStringArray).orEmpty()
    val parameters = imageApi["supported_parameters"]?.let { it as? JsonArray }?.let(::parseStringArray).orEmpty()
    if ("image" !in outputs) {
      return evidence(CloudEvidenceStatus.UNSUPPORTED, identity, requiredFields.flatMap { it.sources }, "The exact Images API model does not advertise image output.")
    }
    val endpointSupports = endpoints.any { endpointElement ->
      val endpoint = endpointElement as? JsonObject ?: return@any false
      val endpointInputs = endpoint["input_modalities"]?.let { it as? JsonArray }?.let(::parseStringArray).orEmpty()
      val endpointOutputs = endpoint["output_modalities"]?.let { it as? JsonArray }?.let(::parseStringArray).orEmpty()
      val endpointParameters = endpoint["supported_parameters"]?.let { it as? JsonArray }?.let(::parseStringArray).orEmpty()
      val maxReferenceImages = endpoint["max_reference_images"]?.let {
        (it as? JsonPrimitive)?.content?.toIntOrNull()
      } ?: 0
      val minReferenceImages = endpoint["min_reference_images"]?.let {
        (it as? JsonPrimitive)?.content?.toIntOrNull()
      } ?: 0
      val inputImageRole = endpoint["input_image_role"]?.jsonPrimitive?.contentOrNull
        ?.lowercase(Locale.ROOT)
      val providerTag = endpoint["provider_tag"]?.let {
        (it as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.content
      }
      !providerTag.isNullOrBlank() && "image" in endpointOutputs && when (operation) {
        CloudOperation.IMAGE_EDITING ->
          "image" in endpointInputs && "input_references" in endpointParameters &&
            inputImageRole == "edit" && maxReferenceImages > 0 &&
            minReferenceImages <= maxReferenceImages
        CloudOperation.IMAGE_GENERATION -> "text" in endpointInputs
        else -> false
      }
    }
    if (!endpointSupports) {
      return evidence(CloudEvidenceStatus.UNSUPPORTED, identity, requiredFields.flatMap { it.sources }, "No exact provider endpoint supports the requested Images API operation.")
    }
    if (operation == CloudOperation.IMAGE_EDITING &&
      ("image" !in inputs || "input_references" !in parameters)
    ) {
      return evidence(CloudEvidenceStatus.UNSUPPORTED, identity, requiredFields.flatMap { it.sources }, "The exact Images API model does not advertise reference-image editing.")
    }
    if (operation == CloudOperation.IMAGE_GENERATION && "text" !in inputs) {
      return evidence(CloudEvidenceStatus.UNSUPPORTED, identity, requiredFields.flatMap { it.sources }, "The exact Images API model does not advertise text-prompt input.")
    }
    if (modelEvidence.status != CloudEvidenceStatus.VERIFIED) {
      return evidence(modelEvidence.status, identity, requiredFields.flatMap { it.sources } + modelEvidence.sources, "Exact Images API route is listed, but exact model modality evidence is incomplete.")
    }
    return evidence(
      CloudEvidenceStatus.VERIFIED,
      identity,
      requiredFields.flatMap { it.sources } + listOf(definition.evidenceSource),
      if (operation == CloudOperation.IMAGE_EDITING) {
        "Exact OpenRouter Images API model and provider endpoints advertise image input, image output, input_references, and the edit role."
      } else {
        "Exact OpenRouter Images API model and provider endpoints advertise text input and image output."
      },
    )
  }

  private fun openRouterEndpointEvidence(
    model: CloudModel,
    operation: CloudOperation,
    identity: String?,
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
    val explicitEndpoints = (apiRoot["endpoints"] as? JsonArray)?.let(::parseStringArray)
    val listedMethods = apiMethods?.let(::parseStringArray)
      ?: (if (operation == CloudOperation.EMBEDDINGS) explicitEndpoints else null)
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Exact-model OpenRouter API methods are missing or malformed.")
    if (apiRoot.containsKey("endpoints") &&
      (explicitEndpoints == null || (apiMethods != null && explicitEndpoints.toSet() != listedMethods.toSet()))
    ) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Conflicting OpenRouter endpoint lists were rejected.")
    }
    val supportedParameters = apiRoot["supported_parameters"] as? JsonArray
      ?: if (operation == CloudOperation.EMBEDDINGS) JsonArray(emptyList())
      else return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Exact-model supported-parameter evidence is missing or malformed.")
    val parameters = parseStringArray(supportedParameters)
      ?: return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Exact-model supported-parameter evidence contains malformed values.")
    if (listedMethods.distinct().size != listedMethods.size || parameters.distinct().size != parameters.size) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Duplicate endpoint or parameter claims make exact-model API evidence ambiguous.")
    }
    if (operation == CloudOperation.EMBEDDINGS) {
      if ("${OPENROUTER_API_PREFIX}/embeddings" !in listedMethods) {
        return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources,
          "Exact-model evidence does not establish the dedicated /api/v1/embeddings endpoint.")
      }
      return evidence(
        CloudEvidenceStatus.VERIFIED,
        identity,
        sources,
        "Exact-model evidence lists the dedicated /api/v1/embeddings endpoint and verified text-to-embedding modalities.",
      )
    }
    if (!operation.isOpenRouterChatCompletionsOperation()) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources,
        "OpenRouter Chat Completions cannot establish the requested specialized generation/analysis route.")
    }
    val requiredModalities = requiredModalities(operation)
    if (!requiredModalities.first.all { it in model.capabilities.inputModalities } ||
      !requiredModalities.second.all { it in model.capabilities.outputModalities }
    ) {
      return evidence(CloudEvidenceStatus.UNSUPPORTED, identity, sources,
        "Exact-model modalities do not establish ${operation.label()} on OpenRouter Chat Completions.")
    }
    val interactiveEndpoint = "$OPENROUTER_API_PREFIX/chat/completions"
    if (interactiveEndpoint !in listedMethods) {
      val reason = if ("$OPENROUTER_API_PREFIX/batches" in listedMethods) {
        "Exact model is listed for the asynchronous /api/v1/batches route, not interactive /api/v1/chat/completions."
      } else {
        "Exact-model evidence does not establish interactive /api/v1/chat/completions exposure."
      }
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, reason)
    }
    // Chat request messages are intrinsic to this route. Additionally require at least one
    // exact-model parameter that this adapter can preserve or honor; tools and response_format
    // alone establish their own optional features but do not establish the base chat request.
    // Keep this aligned with OpenRouterInferenceSource request serialization and the explicit
    // supported_parameters contract for the base Gallery chat request.
    val compatibleChatParameters = setOf("max_tokens", "max_completion_tokens", "temperature", "top_p")
    if (parameters.none { it in compatibleChatParameters }) {
      return evidence(CloudEvidenceStatus.UNKNOWN, identity, sources, "Interactive Chat Completions is listed, but no exact-model supported parameter establishes a Gallery-compatible request.")
    }
    return evidence(
      CloudEvidenceStatus.VERIFIED,
      identity,
      sources,
      "Exact-model evidence lists interactive /api/v1/chat/completions and compatible supported parameters for ${operation.label()}.",
    )
  }

  private fun CloudOperation.isOpenRouterChatCompletionsOperation(): Boolean = when (this) {
    CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION,
    CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.AUDIO_TRANSCRIPTION,
    CloudOperation.DOCUMENT_ANALYSIS -> true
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

  /**
   * Current provider catalog fields and maintained exact-ID Gemini profiles are first-class
   * capability evidence. Do not require the Registry's separate enrichment field when the
   * normalized model already carries the provider's exact capability and its provenance.
   *
   * Gemini models.list reports exact generation methods but omits modality/function-calling
   * fields; those are supplied only by the maintained, exact-ID official-documentation profiles.
   * OpenRouter reports modalities and supported_parameters in its live exact-model catalog.
   */
  private fun hasDirectProviderCapabilityEvidence(
    model: CloudModel,
    requiredFields: Set<String>,
  ): Boolean {
    if (model.id.isBlank()) return false
    val modalityFields = setOf("canonical_model_id", "input_modalities", "output_modalities")
    val functionCallingFields = setOf("function_calling_support")
    return when (model.provider) {
      CloudProvider.GEMINI_DEVELOPER -> {
        val exactProfileSource = geminiCapabilitySourceUrl(model.id)
        if (exactProfileSource == null || model.capabilitySourceUrl != exactProfileSource) {
          false
        } else when (requiredFields) {
          modalityFields -> {
            val profileInputs = geminiInputModalities(model.id)
            val profileOutputs = geminiOutputModalities(model.id)
            CloudModelCapabilityEvidenceField.INPUT_MODALITIES in model.providerCapabilityEvidenceFields &&
              CloudModelCapabilityEvidenceField.OUTPUT_MODALITIES in model.providerCapabilityEvidenceFields &&
              profileInputs.isNotEmpty() && profileOutputs.isNotEmpty() &&
              model.capabilities.inputModalities == profileInputs &&
              model.capabilities.outputModalities == profileOutputs
          }
          functionCallingFields -> {
            val profileSupport = geminiFunctionCallingSupport(model.id)
            CloudModelCapabilityEvidenceField.FUNCTION_CALLING in model.providerCapabilityEvidenceFields &&
              profileSupport != CapabilitySupport.UNKNOWN &&
              model.capabilities.functionCalling == profileSupport
          }
          else -> false
        }
      }
      CloudProvider.OPENROUTER -> {
        val observedAt = model.providerCatalogObservedAtEpochMillis
        val now = nowEpochMillis()
        val currentCatalog = model.capabilitySourceUrl == OPENROUTER_MODEL_CATALOG &&
          observedAt != null && observedAt > 0L &&
          observedAt <= now + MAX_FUTURE_CLOCK_SKEW_MILLIS &&
          now - observedAt <= ENDPOINT_FRESHNESS
        if (!currentCatalog) {
          false
        } else when (requiredFields) {
          modalityFields ->
            CloudModelCapabilityEvidenceField.INPUT_MODALITIES in model.providerCapabilityEvidenceFields &&
              CloudModelCapabilityEvidenceField.OUTPUT_MODALITIES in model.providerCapabilityEvidenceFields &&
              model.capabilities.inputModalities.isNotEmpty() &&
              model.capabilities.outputModalities.isNotEmpty()
          functionCallingFields ->
            CloudModelCapabilityEvidenceField.FUNCTION_CALLING in model.providerCapabilityEvidenceFields &&
              model.capabilities.functionCalling != CapabilitySupport.UNKNOWN
          else -> false
        }
      }
    }
  }

  private fun capabilityEvidenceStrength(
    model: CloudModel,
    requiredFields: Set<String>,
  ): CloudEvidenceStatus {
    if (requiredFields.isEmpty()) return CloudEvidenceStatus.UNKNOWN
    if (hasDirectProviderCapabilityEvidence(model, requiredFields)) {
      return CloudEvidenceStatus.VERIFIED
    }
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

  private fun capabilitySources(model: CloudModel, requiredFields: Set<String>): List<String> = buildList {
    requiredFields.forEach { field ->
      addAll(model.registryMetadata?.let { metadata ->
        resolveEvidenceField(metadata, field)?.sources
      }.orEmpty())
    }
    if (hasDirectProviderCapabilityEvidence(model, requiredFields)) {
      model.capabilitySourceUrl?.let(::add)
    }
  }.distinct()

  private fun requiredModalities(operation: CloudOperation): Pair<Set<ModelModality>, Set<ModelModality>> = when (operation) {
    CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION ->
      setOf(ModelModality.TEXT) to setOf(ModelModality.TEXT)
    CloudOperation.IMAGE_UNDERSTANDING -> setOf(ModelModality.IMAGE) to setOf(ModelModality.TEXT)
    CloudOperation.AUDIO_TRANSCRIPTION -> setOf(ModelModality.AUDIO) to setOf(ModelModality.TEXT)
    CloudOperation.VIDEO_ANALYSIS -> setOf(ModelModality.VIDEO) to setOf(ModelModality.TEXT)
    CloudOperation.DOCUMENT_ANALYSIS -> setOf(ModelModality.FILE) to setOf(ModelModality.TEXT)
    CloudOperation.IMAGE_EDITING -> setOf(ModelModality.TEXT, ModelModality.IMAGE) to setOf(ModelModality.IMAGE)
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
    const val OPENROUTER_IMAGE_GENERATION_DOC = "https://openrouter.ai/docs/guides/overview/multimodal/image-generation"
    const val OPENROUTER_TOOL_CALLING_DOC = "https://openrouter.ai/docs/guides/features/tool-calling"
    const val GEMINI_FUNCTION_CALLING_DOC = "https://ai.google.dev/gemini-api/docs/function-calling"
    const val GEMINI_CONTENT_DOC = "https://ai.google.dev/api/generate-content"
    const val GEMINI_INTERACTIONS_DOC = "https://ai.google.dev/gemini-api/docs/background-execution"
    const val GEMINI_OMNI_VIDEO_DOC = "https://github.com/google/skills/blob/main/skills/cloud/gemini-api/references/media_generation.md"
    const val GEMINI_OMNI_VIDEO_MODEL_ID = "gemini-omni-1.2-flash"
    const val GEMINI_IMAGE_GENERATION_DOC = "https://ai.google.dev/gemini-api/docs/image-generation"
    const val GEMINI_IMAGE_EDITING_DOC = "https://ai.google.dev/gemini-api/docs/image-generation"
    const val GEMINI_IMAGE_MODEL_CAPABILITY_DOC =
      "https://docs.cloud.google.com/gemini/platform/models/capabilities/image-generation"
    val GEMINI_IMAGE_OUTPUT_MODEL_IDS = setOf(
      "gemini-nano-banana-3",
      "gemini-nano-banana-2.1",
      "gemini-3.1-flash-lite-image",
      "gemini-3.1-flash-image",
      "gemini-3-pro-image",
    )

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
        apiFamily: CloudProviderApiFamily = CloudProviderApiFamily.GEMINI_CONTENT_GENERATION,
        exactModelMethods: Set<String> = setOf(method),
        requiredHeaders: Set<String> = setOf("x-goog-api-key", "Content-Type: application/json"),
      ) {
        add(ProviderOperationDefinition(
          CloudProvider.GEMINI_DEVELOPER, operation, endpoint,
          apiFamily = apiFamily,
          streamingEndpointTemplate = streamingEndpoint,
          requiredHeaders = requiredHeaders,
          streamingHeaders = if (streamingEndpoint == null) emptySet() else setOf("Accept: text/event-stream"),
          requestFormat = request,
          responseFormat = response,
          exactModelMethods = exactModelMethods,
          evidenceSource = source,
          lifecycle = lifecycle,
        ))
      }
      listOf(CloudOperation.TEXT_CONVERSATION, CloudOperation.TEXT_ANALYSIS, CloudOperation.TEXT_GENERATION,
        CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.AUDIO_TRANSCRIPTION, CloudOperation.VIDEO_ANALYSIS,
        CloudOperation.DOCUMENT_ANALYSIS).forEach { gemini(it) }
      gemini(
        CloudOperation.IMAGE_EDITING,
        method = "interactions",
        request = "Gemini Interactions JSON; image and text content blocks; response_format type image; no background or previous_interaction_id",
        response = "Interaction resource with model_output image content blocks and output_image fallback",
        source = GEMINI_IMAGE_EDITING_DOC,
        lifecycle = "Synchronous interaction create; no background or previous_interaction_id; 330-second Cloud socket timeout for the documented 300-second provider ceiling; no retry of billable image operations; cancellation propagates",
        endpoint = "https://generativelanguage.googleapis.com/v1beta/interactions",
        streamingEndpoint = null,
        apiFamily = CloudProviderApiFamily.GEMINI_INTERACTIONS,
        exactModelMethods = emptySet(),
        requiredHeaders = setOf("x-goog-api-key", "Content-Type: application/json", "Api-Revision"),
      )
      gemini(
        CloudOperation.IMAGE_GENERATION,
        method = "interactions",
        request = "Gemini Interactions JSON; text content block; response_format type image; no background or previous_interaction_id",
        response = "Interaction resource with model_output image content blocks and output_image fallback",
        source = GEMINI_IMAGE_GENERATION_DOC,
        lifecycle = "Synchronous interaction create; no background or previous_interaction_id; 330-second Cloud socket timeout for the documented 300-second provider ceiling; no retry of billable image operations; cancellation propagates",
        endpoint = "https://generativelanguage.googleapis.com/v1beta/interactions",
        streamingEndpoint = null,
        apiFamily = CloudProviderApiFamily.GEMINI_INTERACTIONS,
        exactModelMethods = emptySet(),
        requiredHeaders = setOf("x-goog-api-key", "Content-Type: application/json", "Api-Revision"),
      )
      gemini(
        CloudOperation.AUDIO_GENERATION,
        request = "Gemini speech-generation GenerateContent semantics and response modalities",
        response = "Inline audio output; Gallery audio playback/result handling not implemented",
        source = "https://ai.google.dev/gemini-api/docs/speech-generation",
      )
      gemini(
        CloudOperation.VIDEO_GENERATION,
        method = "interactions",
        request = "Gemini Interactions background JSON; exact gemini-omni-1.2-flash model, text-only prompt, 3–10s 360p/720p video response and inline delivery",
        response = "Interaction resource with model_output steps and typed inline video artifact references",
        source = GEMINI_OMNI_VIDEO_DOC,
        lifecycle = "Background submit/get/cancel/delete; stored interaction retention; no submit replay",
        endpoint = "https://generativelanguage.googleapis.com/v1beta/interactions",
        streamingEndpoint = null,
        apiFamily = CloudProviderApiFamily.GEMINI_INTERACTIONS,
        exactModelMethods = emptySet(),
        requiredHeaders = setOf("x-goog-api-key", "Content-Type: application/json", "Api-Revision"),
      )
      gemini(
        CloudOperation.EMBEDDINGS,
        method = "embedContent",
        request = "Gemini BatchEmbedContents requests[] with Content/Part JSON and outputDimensionality",
        response = "Embedding vectors: one validated vector per Content request; no chat rendering",
        source = "https://ai.google.dev/api/embeddings",
        lifecycle = "Single response; no streaming; one bounded retry for transient network/5xx failures; 429 is not replayed; coroutine cancellation propagates through Ktor",
        endpoint = "https://generativelanguage.googleapis.com/v1beta/models/{model}:batchEmbedContents",
        streamingEndpoint = null,
        apiFamily = CloudProviderApiFamily.GEMINI_EMBEDDINGS,
        exactModelMethods = setOf("embedContent", "batchEmbedContents"),
      )

      fun openRouter(
        operation: CloudOperation,
        endpoint: String?,
        source: String,
        request: String,
        response: String = "OpenAI-compatible JSON/SSE; text/tool-call parsing is operation-specific",
        lifecycle: String = "Single response or SSE; stream cancellation propagates through Ktor",
        apiFamily: CloudProviderApiFamily = when {
          endpoint?.endsWith("/chat/completions") == true -> CloudProviderApiFamily.OPENROUTER_CHAT_COMPLETIONS
          endpoint?.endsWith("/embeddings") == true -> CloudProviderApiFamily.OPENROUTER_EMBEDDINGS
          else -> CloudProviderApiFamily.UNKNOWN
        },
      ) {
        add(ProviderOperationDefinition(
          CloudProvider.OPENROUTER,
          operation,
          endpoint,
          apiFamily = apiFamily,
          streamingEndpointTemplate = if (endpoint?.endsWith("/chat/completions") == true) endpoint else null,
          requiredHeaders = setOf(
            "Authorization: Bearer <configured key>", "Content-Type: application/json",
            "HTTP-Referer", "X-Title",
          ),
          streamingHeaders = if (endpoint?.endsWith("/chat/completions") == true) setOf("Accept: text/event-stream") else emptySet(),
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
      )
      chatOps.forEach { operation -> openRouter(
        operation, chat,
        if (operation == CloudOperation.AUDIO_TRANSCRIPTION) OPENROUTER_MULTIMODAL_DOC else OPENROUTER_CHAT_DOC,
        "Chat Completions messages; exact-model-supported text/image/audio content parts",
      ) }
      openRouter(CloudOperation.DOCUMENT_ANALYSIS, chat, OPENROUTER_PDF_DOC,
        "Chat Completions messages with documented `file` PDF content part")
      openRouter(
        CloudOperation.IMAGE_EDITING, "https://openrouter.ai/api/v1/images",
        OPENROUTER_IMAGE_GENERATION_DOC,
        "Dedicated Images API JSON with exact model ID and base64 data-URL input_references",
        "Images API data[].b64_json plus media_type; bounded MIME/signature validation",
        "Single synchronous response; no streaming; billable image requests are never automatically retried; coroutine cancellation propagates",
        CloudProviderApiFamily.OPENROUTER_IMAGES,
      )
      openRouter(
        CloudOperation.IMAGE_GENERATION, "https://openrouter.ai/api/v1/images",
        OPENROUTER_IMAGE_GENERATION_DOC,
        "Dedicated Images API JSON with exact model ID and text prompt",
        "Images API data[].b64_json plus media_type; bounded MIME/signature validation",
        "Single synchronous response; no streaming; billable image requests are never automatically retried; coroutine cancellation propagates",
        CloudProviderApiFamily.OPENROUTER_IMAGES,
      )
      openRouter(CloudOperation.AUDIO_GENERATION, null, OPENROUTER_MULTIMODAL_DOC,
        "No verified Gallery-supported audio-generation route registered", "Unknown audio response contract")
      openRouter(CloudOperation.VIDEO_EDITING, null, OPENROUTER_MULTIMODAL_DOC,
        "No verified provider operation route registered", "Unknown video response contract")
      openRouter(CloudOperation.VIDEO_GENERATION, null, OPENROUTER_MULTIMODAL_DOC,
        "No verified OpenRouter video-generation route is registered", "Unknown video-generation response contract",
        "No verified provider operation route; asynchronous lifecycle and Gallery media rendering are unsupported")
      openRouter(CloudOperation.EMBEDDINGS, "https://openrouter.ai/api/v1/embeddings", "https://openrouter.ai/docs/api_reference/embeddings",
        "OpenRouter Embeddings JSON; exact catalog model ID, text batches, and documented remote HTTPS image URLs",
        "Embedding vectors with explicit item indices and dynamically resolved dimensions",
        "Single response; no streaming; coroutine cancellation propagates through Ktor",
        CloudProviderApiFamily.OPENROUTER_EMBEDDINGS)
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
      ) {
        val providerRoute = ProviderOperationRegistry.default.definition(provider, operation)
        add(GalleryAdapterContract(
          provider = provider,
          operation = operation,
          modelMatchingRule = "Exact provider + exact catalog model ID + VERIFIED operation evidence; no family inheritance.",
          endpointSelection = "Resolve only the exact route registered by ProviderOperationRegistry for this operation.",
          httpMethod = providerRoute?.httpMethod ?: "POST",
          requiredHeaders = providerRoute?.requiredHeaders.orEmpty(),
          streamingHeaders = providerRoute?.streamingHeaders.orEmpty(),
          requestSerialization = serializer,
          inputRequirements = input,
          apiFamily = providerRoute?.apiFamily ?: CloudProviderApiFamily.UNKNOWN,
          providerRequestFormat = providerRoute?.requestFormat.orEmpty(),
          providerResponseFormat = providerRoute?.responseFormat.orEmpty(),
          providerLifecycle = providerRoute?.lifecycle.orEmpty(),
          contentFormatting = format,
          responseParsing = parser,
          resultDelivery = when (operation) {
            CloudOperation.EMBEDDINGS -> "Typed vectors are delivered to the shared semantic-retrieval EmbeddingProvider contract; vectors are not rendered as chat."
            CloudOperation.VIDEO_GENERATION -> "Typed image/audio/video artifacts are delivered to Gallery-owned private artifact storage; inline bytes are bounded and provider URI delivery remains an explicit separate handoff."
            CloudOperation.IMAGE_EDITING, CloudOperation.IMAGE_GENERATION -> "Validated generated image artifacts are delivered to assistant-side ChatMessageImage entries through the shared chat renderer and persistence path."
            else -> "Text and validated tool calls are delivered to the existing shared Gallery chat/agent renderers; media output is not claimed."
          },
          streamingOrAsyncLifecycle = if (operation == CloudOperation.VIDEO_GENERATION) {
            "Background Interactions submit/get/cancel/delete; durable local handle reconciliation; bounded caller-driven polling; no automatic submit replay."
          } else if (operation == CloudOperation.EMBEDDINGS && provider == CloudProvider.GEMINI_DEVELOPER) {
            "Single JSON response; no streaming; one bounded retry for transient network/5xx failures; 429 is not replayed; coroutine cancellation propagates through Ktor."
          } else if (operation == CloudOperation.EMBEDDINGS) {
            "Single JSON response; no streaming; OpenRouter's bounded transient retry policy and coroutine cancellation."
          } else if (provider == CloudProvider.GEMINI_DEVELOPER &&
            operation in setOf(CloudOperation.IMAGE_EDITING, CloudOperation.IMAGE_GENERATION)
          ) {
            "Synchronous interaction create; no background or previous_interaction_id; 330-second Cloud socket timeout for the documented 300-second provider ceiling; no retry of billable image operations; cancellation propagates"
          } else if (provider == CloudProvider.OPENROUTER &&
            operation in setOf(CloudOperation.IMAGE_EDITING, CloudOperation.IMAGE_GENERATION)
          ) {
            "Single synchronous response; no streaming; billable image requests are never automatically retried; coroutine cancellation propagates"
          } else if (provider == CloudProvider.GEMINI_DEVELOPER) {
            "GenerateContent JSON and streamGenerateContent SSE; bounded idle timeout and coroutine cancellation."
          } else {
            "Chat Completions JSON and SSE; bounded retry before visible output, then no replay; coroutine cancellation."
          },
          errorHandling = "Normalize provider status, request ID, retry-after, and safe provider error details; malformed/incomplete streams fail closed.",
          cancellationBehavior = if (operation == CloudOperation.VIDEO_GENERATION) {
            "Coroutine cancellation stops the current HTTP request; explicit provider cancel is a separate operation and does not reverse completed billable work."
          } else {
            "Cancellation propagates through the Ktor request; cancellation is never retried."
          },
          authenticationRequirement = "Provider-specific configured credential required before request dispatch.",
          consentRequirement = "Required user consent is checked by the caller before dispatch.",
          costRequirement = "Paid or unknown pricing requires the existing explicit first-use acknowledgement.",
          implementationStatus = if (tests.isEmpty()) GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED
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
        textOps.forEach { operation -> adapter(provider, operation, setOf(ModelModality.TEXT), "UTF-8 text messages; provider-native role and optional tool syntax",
          "Provider-specific text serializer; tool serialization is enabled only after its separate adapter tests pass",
          "Text, usage, and finish reason; validated function/tool calls when the optional tool adapter is tested",
          requiredGalleryAdapterTestCoverage(provider, operation) + requiredFunctionCallingTestCoverage(provider),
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
      adapter(CloudProvider.GEMINI_DEVELOPER, CloudOperation.IMAGE_EDITING,
        setOf(ModelModality.TEXT, ModelModality.IMAGE),
        "Gemini Interactions input image and text content blocks; response_format type image; no background or previous_interaction_id",
        "Stateless POST /v1beta/interactions with inline base64 reference images and explicit Api-Revision",
        "Interaction model_output image blocks and output_image fallback; bounded base64/MIME/signature validation",
        requiredGalleryAdapterTestCoverage(CloudProvider.GEMINI_DEVELOPER, CloudOperation.IMAGE_EDITING),
        listOf(GEMINI_IMAGE_EDITING_DOC, GEMINI_IMAGE_MODEL_CAPABILITY_DOC))
      adapter(CloudProvider.GEMINI_DEVELOPER, CloudOperation.IMAGE_GENERATION,
        setOf(ModelModality.TEXT),
        "Gemini Interactions input text content block; response_format type image; no background or previous_interaction_id",
        "Stateless POST /v1beta/interactions with text prompt and explicit Api-Revision",
        "Interaction model_output image blocks and output_image fallback; bounded base64/MIME/signature validation",
        requiredGalleryAdapterTestCoverage(CloudProvider.GEMINI_DEVELOPER, CloudOperation.IMAGE_GENERATION),
        listOf(GEMINI_IMAGE_GENERATION_DOC, GEMINI_IMAGE_MODEL_CAPABILITY_DOC))
      adapter(CloudProvider.OPENROUTER, CloudOperation.IMAGE_UNDERSTANDING, image,
        "OpenRouter Chat Completions image_url content part", "OpenRouter image_url/data-URL serializer", "Chat Completions text/tool response parser",
        requiredGalleryAdapterTestCoverage(CloudProvider.OPENROUTER, CloudOperation.IMAGE_UNDERSTANDING), listOf(OPENROUTER_CHAT_DOC, OPENROUTER_MULTIMODAL_DOC))
      adapter(CloudProvider.OPENROUTER, CloudOperation.IMAGE_EDITING,
        setOf(ModelModality.TEXT, ModelModality.IMAGE),
        "Dedicated Images API prompt plus base64 data-URL input_references from local Gallery attachments",
        "POST /api/v1/images with exact model ID and input_references; no public hosting or signed URL dependency",
        "Images API data[].b64_json/media_type parsed into bounded CloudGeneratedImage artifacts",
        requiredGalleryAdapterTestCoverage(CloudProvider.OPENROUTER, CloudOperation.IMAGE_EDITING),
        listOf(OPENROUTER_IMAGE_GENERATION_DOC))
      adapter(CloudProvider.OPENROUTER, CloudOperation.IMAGE_GENERATION,
        setOf(ModelModality.TEXT),
        "Dedicated Images API prompt with exact model ID",
        "POST /api/v1/images with response_format=b64_json",
        "Images API data[].b64_json/media_type parsed into bounded CloudGeneratedImage artifacts",
        requiredGalleryAdapterTestCoverage(CloudProvider.OPENROUTER, CloudOperation.IMAGE_GENERATION),
        listOf(OPENROUTER_IMAGE_GENERATION_DOC))
      adapter(CloudProvider.OPENROUTER, CloudOperation.AUDIO_TRANSCRIPTION, audio,
        "OpenRouter Chat Completions input_audio content part with MIME-derived format", "OpenRouter input_audio serializer",
        "Chat Completions text/tool response parser", requiredGalleryAdapterTestCoverage(CloudProvider.OPENROUTER, CloudOperation.AUDIO_TRANSCRIPTION), listOf(OPENROUTER_MULTIMODAL_DOC))
      adapter(CloudProvider.OPENROUTER, CloudOperation.DOCUMENT_ANALYSIS, document,
        "OpenRouter Chat Completions file content part carrying base64 PDF", "OpenRouter PDF file-part serializer",
        "Chat Completions text/tool response parser", requiredGalleryAdapterTestCoverage(CloudProvider.OPENROUTER, CloudOperation.DOCUMENT_ANALYSIS), listOf(OPENROUTER_PDF_DOC))
      adapter(CloudProvider.GEMINI_DEVELOPER, CloudOperation.EMBEDDINGS,
        setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO),
        "Gemini Embedding 2 Content parts; text, PNG/JPEG images, PCM audio converted to WAV, and inline MP4/MOV video",
        "Dedicated batchEmbedContents serializer with one Content per independent Gallery item and 768 output dimensions",
        "Strict ordered vector parser; exact response count, 768 finite values per vector and L2-normalized vector-space identity",
        requiredGalleryAdapterTestCoverage(CloudProvider.GEMINI_DEVELOPER, CloudOperation.EMBEDDINGS),
        listOf("https://ai.google.dev/gemini-api/docs/embeddings"))
      adapter(
        CloudProvider.GEMINI_DEVELOPER,
        CloudOperation.VIDEO_GENERATION,
        setOf(ModelModality.TEXT),
        "Gemini Interactions text-only prompt with explicit bounded inline video response format",
        "One-shot POST /v1beta/interactions with background=true and store=true; exact Omni model policy",
        "Stored Interaction status parser plus typed model_output image/audio/video artifact references",
        requiredGalleryAdapterTestCoverage(CloudProvider.GEMINI_DEVELOPER, CloudOperation.VIDEO_GENERATION),
        listOf(GEMINI_INTERACTIONS_DOC, GEMINI_OMNI_VIDEO_DOC),
      )
      adapter(CloudProvider.OPENROUTER, CloudOperation.EMBEDDINGS, setOf(ModelModality.TEXT, ModelModality.IMAGE),
        "OpenRouter Embeddings JSON input array; text and already-hosted HTTPS image URL parts; local image bytes are not supported",
        "Dedicated /api/v1/embeddings serializer with exact model ID and float encoding",
        "Indexed vector response parser with finite-value and consistent-dimension validation",
        requiredGalleryAdapterTestCoverage(CloudProvider.OPENROUTER, CloudOperation.EMBEDDINGS),
        listOf("https://openrouter.ai/docs/api_reference/embeddings"))
    }
  }
}
