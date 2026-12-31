/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

class CloudCapabilityDiscoveryTest {
  @Before
  fun installPassingValidationEvidence() {
    GalleryAdapterValidationEvidence.installForTest(
      GalleryAdapterValidationEvidence.validForTest(
        "0123456789abcdef0123456789abcdef01234567",
        GalleryAdapterTestCase.entries.map { it.name }.toSet(),
      ),
    )
  }

  @After
  fun clearValidationEvidence() {
    GalleryAdapterValidationEvidence.installForTest(null)
  }

  private val now = System.currentTimeMillis()
  private val engine = CloudCapabilityDiscoveryEngine(nowEpochMillis = { now })

  @Test
  fun providerRouteAndAdapterMetadataMustRemainMechanicallyConsistent() {
    val defaults = ProviderOperationRegistry.default
    GalleryAdapterRegistry.default.all().forEach { adapter ->
      assertTrue(
        "${adapter.provider}/${adapter.operation}: ${defaults.routeConsistencyIssues(adapter)}",
        defaults.routeConsistencyIssues(adapter).isEmpty(),
      )
    }

    val mismatchedRoutes = ProviderOperationRegistry(
      defaults.all().map { route ->
        if (route.provider == CloudProvider.OPENROUTER &&
          route.operation == CloudOperation.TEXT_CONVERSATION
        ) route.copy(httpMethod = "GET") else route
      },
    )
    val mismatchedEngine = CloudCapabilityDiscoveryEngine(
      providers = mismatchedRoutes,
      adapters = GalleryAdapterRegistry.default,
      nowEpochMillis = { now },
    )
    val result = mismatchedEngine.discover(model(), CloudOperation.TEXT_CONVERSATION)

    assertFalse("A route using a method the transport does not implement must not be eligible.", result.eligible)
    assertEquals(GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED, result.adapterStatus)
    assertTrue(result.routeConsistencyIssues.any { it.contains("HTTP method") })
    assertEquals(
      null,
      cloudOperationEndpoint(
        CloudProvider.OPENROUTER,
        CloudOperation.TEXT_CONVERSATION,
        "openai/exact-test-model",
        streaming = false,
        providerOperations = mismatchedRoutes,
      ),
    )
  }

  @Test
  fun providerRouteHeaderAndEndpointFamilyDriftAreRejected() {
    val route = ProviderOperationRegistry.default.definition(
      CloudProvider.OPENROUTER, CloudOperation.TEXT_CONVERSATION,
    )!!
    val adapter = GalleryAdapterRegistry.default.contract(
      CloudProvider.OPENROUTER, CloudOperation.TEXT_CONVERSATION,
    )!!
    assertTrue(
      providerAdapterRouteConsistencyIssues(
        route.copy(requiredHeaders = setOf("Authorization", "Content-Type")),
        adapter,
      ).any { it.contains("header") },
    )
    assertTrue(
      providerAdapterRouteConsistencyIssues(
        route.copy(streamingHeaders = emptySet()),
        adapter,
      ).any { it.contains("Streaming-header") },
    )

    assertTrue(
      providerAdapterRouteConsistencyIssues(
        route.copy(apiFamily = CloudProviderApiFamily.OPENROUTER_EMBEDDINGS),
        adapter,
      ).any { it.contains("API family") },
    )
    assertTrue(
      providerAdapterRouteConsistencyIssues(
        route.copy(streamingEndpointTemplate = null),
        adapter,
      ).any { it.contains("streaming endpoint") },
    )
    assertTrue(
      providerAdapterRouteConsistencyIssues(
        route.copy(endpointTemplate = "https://openrouter.ai/api/v1/chat/completions/extra"),
        adapter,
      ).any { it.contains("Non-streaming endpoint") },
    )

    assertTrue(
      providerAdapterRouteConsistencyIssues(
        route.copy(requestFormat = "different request mode"),
        adapter,
      ).any { it.contains("Request format") },
    )
    assertTrue(
      providerAdapterRouteConsistencyIssues(
        route.copy(responseFormat = "different response mode"),
        adapter,
      ).any { it.contains("Response format") },
    )
    assertTrue(
      providerAdapterRouteConsistencyIssues(
        route.copy(lifecycle = "different lifecycle"),
        adapter,
      ).any { it.contains("Lifecycle") },
    )
    assertTrue(
      providerAdapterRouteConsistencyIssues(
        route.copy(lifecycle = "Single response or SSE"),
        adapter,
      ).any { it.contains("concrete transport lifecycle") },
    )

  }

  @Test
  fun composerDiagnosticPrioritizesAdapterAndProviderFailures() {
    val eligibility = CloudInterfaceEligibility(
      interfaceId = CloudGalleryInterface.AI_CHAT,
      eligible = false,
      operationResults = emptyList(),
      reasons = listOf(
        "Exact-model modality evidence is not verified.",
        "Provider support for this exact model/operation is not verified.",
        "Gallery adapter is implemented but does not yet have complete contract test coverage.",
        "A fully implemented and tested Gallery adapter is required.",
      ),
    )

    assertTrue(eligibility.diagnosticSummary.startsWith("Gallery adapter"))
    assertTrue(eligibility.diagnosticSummary.contains("Provider support"))
    assertTrue(eligibility.diagnosticSummary.contains("Exact-model modality"))
  }

  @Test
  fun exactVerifiedEvidenceAndCompleteAdaptersDriveAllFiveInterfaces() {
    val openRouterFixture = model(
      modalities = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO, ModelModality.FILE),
      functionCalling = CapabilitySupport.SUPPORTED,
    )
    val model = openRouterFixture.copy(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-3.8-flash",
      displayName = "Gemini 3.8 Flash",
      supportedGenerationMethods = setOf("generateContent"),
      generationMethodsReported = true,
      capabilitySourceUrl = "https://ai.google.dev/gemini-api/docs/video-understanding",
      registryMetadata = openRouterFixture.registryMetadata!!.copy(
        exactModelId = "gemini-3.8-flash",
      ),
    )

    val results = engine.discoverInterfaces(model)

    assertEquals(5, results.size)
    CloudGalleryInterface.entries.forEach { interfaceId ->
      assertTrue(
        "$interfaceId: ${results.getValue(interfaceId).reasons}",
        results.getValue(interfaceId).eligible,
      )
    }
    assertEquals(CloudEvidenceStatus.VERIFIED, results.getValue(CloudGalleryInterface.AGENT_CHAT).functionCallingEvidence?.status)
  }

  @Test
  fun eachInterfaceRequiresItsOwnVerifiedInputModality() {
    val textOnly = model(
      modalities = setOf(ModelModality.TEXT),
      functionCalling = CapabilitySupport.SUPPORTED,
    )
    assertTrue(engine.discoverInterface(textOnly, CloudGalleryInterface.AI_CHAT).eligible)
    assertTrue(engine.discoverInterface(textOnly, CloudGalleryInterface.AGENT_CHAT).eligible)
    assertFalse(engine.discoverInterface(textOnly, CloudGalleryInterface.ASK_IMAGE).eligible)
    assertFalse(engine.discoverInterface(textOnly, CloudGalleryInterface.AUDIO_SCRIBE).eligible)
    assertFalse(engine.discoverInterface(textOnly, CloudGalleryInterface.VIDEO_MOMENT).eligible)

    val imageCapable = model(modalities = setOf(ModelModality.TEXT, ModelModality.IMAGE))
    assertTrue(engine.discoverInterface(imageCapable, CloudGalleryInterface.ASK_IMAGE).eligible)
    assertFalse(engine.discoverInterface(imageCapable, CloudGalleryInterface.AUDIO_SCRIBE).eligible)
    assertFalse(engine.discoverInterface(imageCapable, CloudGalleryInterface.VIDEO_MOMENT).eligible)
  }

  @Test
  fun videoMomentAcceptsAnyVerifiedVideoOperationWithoutNativeEmbeddingsOrFunctionCalling() {
    val openRouterVideoModel = model(
      modalities = setOf(ModelModality.VIDEO),
      functionCalling = CapabilitySupport.UNSUPPORTED,
    )
    val videoCapableModel = openRouterVideoModel.copy(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-3.8-flash",
      displayName = "Gemini 3.8 Flash",
      supportedGenerationMethods = setOf("generateContent"),
      generationMethodsReported = true,
      capabilitySourceUrl = "https://ai.google.dev/gemini-api/docs/video-understanding",
      registryMetadata = openRouterVideoModel.registryMetadata!!.copy(
        exactModelId = "gemini-3.8-flash",
      ),
    )

    assertFalse(
      "OpenRouter video input is not executable through Gallery's Chat Completions adapter.",
      engine.discover(openRouterVideoModel, CloudOperation.VIDEO_ANALYSIS).eligible,
    )
    val eligibility = engine.discoverInterface(videoCapableModel, CloudGalleryInterface.VIDEO_MOMENT)

    assertTrue("A verified, executable video operation is sufficient for Video Moment", eligibility.eligible)
    assertEquals(
      listOf(CloudOperation.VIDEO_ANALYSIS, CloudOperation.VIDEO_EDITING, CloudOperation.VIDEO_GENERATION),
      eligibility.operationResults.map { it.operation },
    )
    val analysis = eligibility.operationResults.single { it.operation == CloudOperation.VIDEO_ANALYSIS }
    assertTrue("The currently implemented video-analysis route must remain eligible", analysis.eligible)
    assertEquals(CloudEvidenceStatus.VERIFIED, analysis.modelCapability.status)
    assertFalse("Editing is not eligible until its provider route and Gallery adapter are implemented",
      eligibility.operationResults.single { it.operation == CloudOperation.VIDEO_EDITING }.eligible)
    assertFalse("Generation is not eligible until its Gallery adapter is implemented",
      eligibility.operationResults.single { it.operation == CloudOperation.VIDEO_GENERATION }.eligible)
    assertEquals(null, eligibility.functionCallingEvidence)
    assertFalse("Native embedding capability is not a Video Moment model requirement",
      engine.discover(videoCapableModel, CloudOperation.EMBEDDINGS).eligible)
  }

  @Test
  fun agentChatRequiresVerifiedFunctionCallingWhileAiChatDoesNot() {
    val textModelWithoutTools = model(
      modalities = setOf(ModelModality.TEXT),
      functionCalling = CapabilitySupport.UNSUPPORTED,
    )

    val agentWithoutTools = engine.discoverInterface(textModelWithoutTools, CloudGalleryInterface.AGENT_CHAT)
    val aiWithoutTools = engine.discoverInterface(textModelWithoutTools, CloudGalleryInterface.AI_CHAT)

    assertFalse("Agent Chat requires function calling for Skills/MCP", agentWithoutTools.eligible)
    assertEquals(CloudEvidenceStatus.UNSUPPORTED, agentWithoutTools.functionCallingEvidence?.status)
    assertTrue(agentWithoutTools.reasons.any { it.contains("excludes function/tool-calling") })
    assertFalse(engine.supportsFunctionCalling(textModelWithoutTools))
    assertTrue("AI Chat remains ordinary text conversation", aiWithoutTools.eligible)
    assertEquals(null, aiWithoutTools.functionCallingEvidence)

    val verifiedToolModel = model(
      modalities = setOf(ModelModality.TEXT),
      functionCalling = CapabilitySupport.SUPPORTED,
    )
    val agentWithTools = engine.discoverInterface(verifiedToolModel, CloudGalleryInterface.AGENT_CHAT)
    assertTrue("Agent Chat requires both text and tested function calling", agentWithTools.eligible)
    assertEquals(CloudEvidenceStatus.VERIFIED, agentWithTools.functionCallingEvidence?.status)
    assertTrue(engine.supportsFunctionCalling(verifiedToolModel))
  }

  @Test
  fun exactGeminiDocumentationProfilesEnableInterfacesWithoutPromotingMediumRegistryEvidence() {
    val modelId = "gemini-3.8-flash"
    val registry = model().registryMetadata!!.copy(
      exactModelId = modelId,
      fieldEvidence = mapOf(
        "canonical_model_id" to verifiedField("https://aistudio.google.com/api-reference/models/list-models"),
        "modalities_context_api_methods" to CloudRegistryFieldEvidence(
          status = "GOOGLE_SNAPSHOT_FACTS_NOT_REFRESHED",
          confidence = "MEDIUM",
          sources = listOf(checkNotNull(geminiCapabilitySourceUrl(modelId))),
          note = "Captured Gemini catalog facts have not been independently refreshed.",
          observedAtEpochMillis = now,
        ),
      ),
    )
    val gemini = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = modelId,
      displayName = "Gemini 3.8 Flash",
      providerCatalogObservedAtEpochMillis = now,
      capabilities = CloudModelCapabilities(
        inputModalities = geminiInputModalities(modelId),
        outputModalities = geminiOutputModalities(modelId),
        functionCalling = geminiFunctionCallingSupport(modelId),
        structuredOutput = geminiStructuredOutputSupport(modelId),
      ),
      availability = CloudModelAvailability.AVAILABLE,
      supportedGenerationMethods = setOf("generateContent"),
      generationMethodsReported = true,
      capabilitySourceUrl = checkNotNull(geminiCapabilitySourceUrl(modelId)),
      providerCapabilityEvidenceFields = setOf(
        CloudModelCapabilityEvidenceField.INPUT_MODALITIES,
        CloudModelCapabilityEvidenceField.OUTPUT_MODALITIES,
        CloudModelCapabilityEvidenceField.FUNCTION_CALLING,
      ),
      availabilitySourceUrl = "https://ai.google.dev/api/models",
      modelType = geminiModelType(modelId),
      chatCompatibility = geminiChatCompatibility(modelId, setOf("generateContent")),
      registryMetadata = registry,
    )

    val results = engine.discoverInterfaces(gemini)

    CloudGalleryInterface.entries.forEach { interfaceId ->
      assertTrue(
        "$interfaceId should use the exact documented Gemini profile, not the Registry's medium-confidence snapshot group: ${results.getValue(interfaceId).reasons}",
        results.getValue(interfaceId).eligible,
      )
    }
    assertEquals(
      CloudEvidenceStatus.VERIFIED,
      results.getValue(CloudGalleryInterface.AGENT_CHAT).functionCallingEvidence?.status,
    )

    val withoutProviderProvenance = gemini.copy(providerCapabilityEvidenceFields = emptySet())
    assertFalse(
      "Registry's medium-confidence modality group must not be promoted when provider provenance is absent.",
      engine.discoverInterface(withoutProviderProvenance, CloudGalleryInterface.AI_CHAT).eligible,
    )

    val unknownId = "gemini-future-flash"
    val unknown = gemini.copy(
      id = unknownId,
      capabilities = CloudModelCapabilities(),
      capabilitySourceUrl = null,
      providerCapabilityEvidenceFields = emptySet(),
      registryMetadata = registry.copy(exactModelId = unknownId),
    )
    assertFalse(engine.discoverInterface(unknown, CloudGalleryInterface.AI_CHAT).eligible)
    assertFalse(engine.discoverInterface(unknown, CloudGalleryInterface.AGENT_CHAT).eligible)
  }

  @Test
  fun openRouterLiveToolsParameterVerifiesAgentChatWithoutSyntheticRegistryField() {
    val base = model(
      modalities = setOf(ModelModality.TEXT),
      functionCalling = CapabilitySupport.SUPPORTED,
    )
    val metadata = base.registryMetadata!!.copy(
      fieldEvidence = base.registryMetadata!!.fieldEvidence - "function_calling_support",
      providerApiCapabilitiesJson =
        """{"api_methods":["/api/v1/chat/completions"],"supported_parameters":["max_tokens","tools"]}""",
    )
    val live = base.copy(
      providerCatalogObservedAtEpochMillis = now,
      providerCapabilityEvidenceFields = setOf(CloudModelCapabilityEvidenceField.FUNCTION_CALLING),
      registryMetadata = metadata,
    )

    val agent = engine.discoverInterface(live, CloudGalleryInterface.AGENT_CHAT)

    assertTrue("The exact current OpenRouter tools parameter is provider capability evidence.", agent.eligible)
    assertEquals(CloudEvidenceStatus.VERIFIED, agent.functionCallingEvidence?.status)

    val registryOnlyValue = live.copy(providerCapabilityEvidenceFields = emptySet())
    val registryOnlyAgent = engine.discoverInterface(registryOnlyValue, CloudGalleryInterface.AGENT_CHAT)
    assertFalse("A Registry-projected SUPPORTED value is not direct live-catalog evidence.", registryOnlyAgent.eligible)
    assertEquals(CloudEvidenceStatus.UNKNOWN, registryOnlyAgent.functionCallingEvidence?.status)

    val staleCatalog = live.copy(
      providerCatalogObservedAtEpochMillis = now - 8L * 24 * 60 * 60 * 1_000L,
    )
    val staleAgent = engine.discoverInterface(staleCatalog, CloudGalleryInterface.AGENT_CHAT)
    assertFalse("A stale live catalog cannot establish current function-calling support.", staleAgent.eligible)
    assertEquals(CloudEvidenceStatus.UNKNOWN, staleAgent.functionCallingEvidence?.status)
  }

  @Test
  fun agentChatFailsClosedWhenProviderFunctionCallingAdapterTestsAreIncomplete() {
    val contracts = GalleryAdapterRegistry.default.all().map { contract ->
      if (contract.provider == CloudProvider.OPENROUTER && contract.operation == CloudOperation.TEXT_CONVERSATION) {
        contract.copy(testCoverage = contract.testCoverage - GalleryAdapterTestCase.OPENROUTER_TOOL_STREAM)
      } else contract
    }
    val incompleteToolEngine = CloudCapabilityDiscoveryEngine(
      providers = ProviderOperationRegistry.default,
      adapters = GalleryAdapterRegistry(contracts),
      nowEpochMillis = { now },
    )
    val verifiedToolModel = model(
      modalities = setOf(ModelModality.TEXT),
      functionCalling = CapabilitySupport.SUPPORTED,
    )

    val agent = incompleteToolEngine.discoverInterface(verifiedToolModel, CloudGalleryInterface.AGENT_CHAT)
    val ai = incompleteToolEngine.discoverInterface(verifiedToolModel, CloudGalleryInterface.AI_CHAT)

    assertFalse("Missing tool adapter coverage must exclude Agent Chat", agent.eligible)
    assertTrue(agent.reasons.any { it.contains("required tests are incomplete") })
    assertTrue("Base text adapter remains sufficient for AI Chat", ai.eligible)
  }

  @Test
  fun openRouterRequiresExactInteractiveEndpointAndCompatibleParameters() {
    val valid = openRouterChatModel(
      """{"api_methods":["/api/v1/chat/completions"],"supported_parameters":["max_tokens"]}""",
    )
    assertTrue(engine.discover(valid, CloudOperation.TEXT_CONVERSATION).eligible)

    val multimodal = valid.copy(
      capabilities = valid.capabilities.copy(
        inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
      ),
    )
    assertTrue("Verified multimodal Chat Completions should remain eligible",
      engine.discover(multimodal, CloudOperation.IMAGE_UNDERSTANDING).eligible)

    val batchOnly = openRouterChatModel(
      """{"api_methods":["/api/v1/batches"],"supported_parameters":["max_tokens"]}""",
    )
    val batchResult = engine.discover(batchOnly, CloudOperation.TEXT_CONVERSATION)
    assertFalse(batchResult.eligible)
    assertTrue(batchResult.providerOperation.explanation.contains("batches"))

    val noEndpoint = openRouterChatModel(
      """{"api_methods":[],"supported_parameters":["max_tokens"]}""",
    )
    assertFalse(engine.discover(noEndpoint, CloudOperation.TEXT_CONVERSATION).eligible)

    val malformed = openRouterChatModel("{broken")
    assertFalse(engine.discover(malformed, CloudOperation.TEXT_CONVERSATION).eligible)

    val mismatchedEndpoints = openRouterChatModel(
      """{"api_methods":["/api/v1/chat/completions"],"endpoints":["/api/v1/batches"],"supported_parameters":["max_tokens"]}""",
    )
    assertFalse(engine.discover(mismatchedEndpoints, CloudOperation.TEXT_CONVERSATION).eligible)

    val insufficientParameters = openRouterChatModel(
      """{"api_methods":["/api/v1/chat/completions"],"supported_parameters":["seed"]}""",
    )
    assertFalse(engine.discover(insufficientParameters, CloudOperation.TEXT_CONVERSATION).eligible)
  }

  @Test
  fun exactModelEvidenceFreshnessFailsClosedForMissingStaleAndFutureObservations() {
    val freshModel = model()
    val fresh = engine.discover(freshModel, CloudOperation.TEXT_CONVERSATION)
    assertEquals(CloudEvidenceStatus.VERIFIED, fresh.modelCapability.status)

    val staleMetadata = freshModel.registryMetadata!!.copy(observedAtEpochMillis = now - 181L * 24 * 60 * 60 * 1000)
    val stale = engine.discover(freshModel.copy(registryMetadata = staleMetadata), CloudOperation.TEXT_CONVERSATION)
    assertEquals(CloudEvidenceStatus.UNKNOWN, stale.modelCapability.status)
    assertTrue(stale.modelCapability.explanation.contains("stale"))

    val missingTimestamp = freshModel.registryMetadata!!.copy(observedAtEpochMillis = 0L)
    val missing = engine.discover(freshModel.copy(registryMetadata = missingTimestamp), CloudOperation.TEXT_CONVERSATION)
    assertEquals(CloudEvidenceStatus.UNKNOWN, missing.modelCapability.status)
    assertTrue(missing.modelCapability.explanation.contains("timestamp"))

    val futureField = verifiedField("https://example.invalid/input").copy(observedAtEpochMillis = now + 10 * 60 * 1000)
    val futureMetadata = freshModel.registryMetadata!!.copy(
      fieldEvidence = freshModel.registryMetadata!!.fieldEvidence + ("input_modalities" to futureField),
    )
    val future = engine.discover(freshModel.copy(registryMetadata = futureMetadata), CloudOperation.TEXT_CONVERSATION)
    assertEquals(CloudEvidenceStatus.UNKNOWN, future.modelCapability.status)
    assertTrue(future.modelCapability.explanation.contains("future-dated"))

    val conflictMetadata = freshModel.registryMetadata!!.copy(
      fieldEvidence = freshModel.registryMetadata!!.fieldEvidence +
        ("input_modalities" to verifiedField("https://example.invalid/input").copy(status = "CONFLICTING")),
    )
    val conflict = engine.discover(freshModel.copy(registryMetadata = conflictMetadata), CloudOperation.TEXT_CONVERSATION)
    assertEquals(CloudEvidenceStatus.UNKNOWN, conflict.modelCapability.status)
    assertTrue(conflict.modelCapability.explanation.contains("Conflicting"))
  }

  @Test
  fun inferredEvidenceIsRetainedButCannotEnableAnInterface() {
    val fields = mapOf(
      "canonical_model_id" to field("MEDIUM", "https://example.invalid/model-id"),
      "input_modalities" to field("MEDIUM", "https://example.invalid/input"),
      "output_modalities" to field("MEDIUM", "https://example.invalid/output"),
      "supported_parameters_and_endpoints" to field("MEDIUM", "https://example.invalid/endpoints"),
    )
    val inferred = model(
      modalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
      capabilitySource = null,
      metadata = metadata(fields),
    )

    val result = engine.discover(inferred, CloudOperation.IMAGE_UNDERSTANDING)

    assertEquals(CloudEvidenceStatus.INFERRED, result.modelCapability.status)
    assertFalse(result.eligible)
    assertTrue(result.reasons.any { it.contains("Inferred evidence") })
  }

  @Test
  fun unknownMissingAndStaleExactIdentityFailClosed() {
    val noSource = model(capabilitySource = null, metadata = metadata())
    assertEquals(
      CloudEvidenceStatus.UNKNOWN,
      engine.discover(noSource, CloudOperation.TEXT_CONVERSATION).modelCapability.status,
    )
    assertFalse(engine.discover(noSource.copy(id = ""), CloudOperation.TEXT_CONVERSATION).eligible)

    val stale = model().copy(operationEvidenceModelIdentity = "OPENROUTER:other-model")
    val staleResult = engine.discover(stale, CloudOperation.TEXT_CONVERSATION)
    assertEquals(CloudEvidenceStatus.UNKNOWN, staleResult.modelCapability.status)
    assertFalse(staleResult.eligible)
    assertTrue(staleResult.reasons.any { it.contains("different exact model identity") })
  }

  @Test
  fun verifiedNegativeCapabilityAndMissingProviderOperationRemainDistinct() {
    val noImage = model(modalities = setOf(ModelModality.TEXT))
    val unsupported = engine.discover(noImage, CloudOperation.IMAGE_UNDERSTANDING)
    assertEquals(CloudEvidenceStatus.UNSUPPORTED, unsupported.modelCapability.status)
    assertFalse(unsupported.eligible)

    val unknownProvider = CloudCapabilityDiscoveryEngine(
      providers = ProviderOperationRegistry(emptyList()),
      adapters = GalleryAdapterRegistry.default,
    ).discover(model(), CloudOperation.TEXT_CONVERSATION)
    assertEquals(CloudEvidenceStatus.UNKNOWN, unknownProvider.providerOperation.status)
    assertFalse(unknownProvider.eligible)
  }

  @Test
  fun partialAdapterCannotPromoteVerifiedModelEvidence() {
    val contracts = GalleryAdapterRegistry.default.all().map { contract ->
      if (contract.provider == CloudProvider.OPENROUTER && contract.operation == CloudOperation.IMAGE_UNDERSTANDING) {
        contract.copy(implementationStatus = GalleryAdapterImplementationStatus.PARTIALLY_IMPLEMENTED)
      } else contract
    }
    val partialEngine = CloudCapabilityDiscoveryEngine(
      providers = ProviderOperationRegistry.default,
      adapters = GalleryAdapterRegistry(contracts),
    )

    val result = partialEngine.discover(model(), CloudOperation.IMAGE_UNDERSTANDING)

    assertEquals(CloudEvidenceStatus.VERIFIED, result.modelCapability.status)
    assertEquals(GalleryAdapterImplementationStatus.PARTIALLY_IMPLEMENTED, result.adapterStatus)
    assertFalse(result.eligible)
  }

  @Test
  fun testedStatusWithoutContractTestsCannotMakeAnAdapterEligible() {
    val contracts = GalleryAdapterRegistry.default.all().map { contract ->
      if (contract.provider == CloudProvider.OPENROUTER && contract.operation == CloudOperation.TEXT_CONVERSATION) {
        contract.copy(testCoverage = emptySet())
      } else contract
    }
    val untestedEngine = CloudCapabilityDiscoveryEngine(
      providers = ProviderOperationRegistry.default,
      adapters = GalleryAdapterRegistry(contracts),
    )

    val result = untestedEngine.discover(model(), CloudOperation.TEXT_CONVERSATION)

    assertEquals(GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED, result.adapterStatus)
    assertFalse(result.eligible)
  }

  @Test
  fun accountEligibilityIsNotInferredFromListingOrAdapterSupport() {
    val withoutAccessEvidence = model().copy(registryMetadata = metadata(
      mapOf(
        "canonical_model_id" to verifiedField("https://example.invalid/model-id"),
        "input_modalities" to verifiedField("https://example.invalid/input"),
        "output_modalities" to verifiedField("https://example.invalid/output"),
        "supported_parameters_and_endpoints" to verifiedField("https://example.invalid/endpoints"),
      ),
    ))
    val result = engine.discover(withoutAccessEvidence, CloudOperation.TEXT_CONVERSATION)
    val projected = CloudOperationProjection.project(withoutAccessEvidence)

    assertTrue(result.eligible)
    assertEquals(CloudEvidenceStatus.UNKNOWN, result.accountAccess.status)
    assertFalse(projected.operationSupport.getValue(CloudOperation.TEXT_CONVERSATION).executable)
  }

  @Test
  fun staticRegistryEntitlementClaimsNeverEstablishCurrentAccountAccess() {
    val metadataClaim = metadata(
      mapOf(
        "canonical_model_id" to verifiedField("https://example.invalid/model-id"),
        "input_modalities" to verifiedField("https://example.invalid/input"),
        "output_modalities" to verifiedField("https://example.invalid/output"),
        "supported_parameters_and_endpoints" to verifiedField("https://example.invalid/endpoints"),
        "function_calling_support" to verifiedField("https://example.invalid/function-calling"),
        "account_access" to field("HIGH", "https://example.invalid/account"),
      ),
      accountAccess = "SUPPORTED",
    )
    val model = model().copy(registryMetadata = metadataClaim)

    val result = engine.discover(model, CloudOperation.TEXT_CONVERSATION)

    assertTrue(result.eligible)
    assertEquals(CloudEvidenceStatus.UNKNOWN, result.accountAccess.status)
    assertTrue(result.accountAccess.explanation.contains("this user's current entitlement"))
    assertFalse(CloudOperationProjection.project(model).operationSupport
      .getValue(CloudOperation.TEXT_CONVERSATION).executable)
  }

  @Test
  fun sourceUrlAndGenericEvidenceCannotVerifyExactCapabilityFields() {
    val unproven = mapOf(
      "input_modalities" to verifiedField("https://example.invalid/input"),
      "output_modalities" to verifiedField("https://example.invalid/output"),
      "supported_parameters_and_endpoints" to verifiedField("https://example.invalid/endpoints"),
    )
    val urlOnly = model(capabilitySource = "https://example.invalid/catalog", metadata = metadata(unproven))
      .copy(registryMetadata = null)
    val result = engine.discover(urlOnly, CloudOperation.TEXT_CONVERSATION)
    assertEquals(CloudEvidenceStatus.UNKNOWN, result.modelCapability.status)
    assertTrue(result.modelCapability.sources.isEmpty())

    val exactModelIdentityOnly = model(
      capabilitySource = null,
      metadata = metadata(mapOf("canonical_model_id" to verifiedField("https://example.invalid/model-id"))),
    )
    val identityOnlyResult = engine.discover(exactModelIdentityOnly, CloudOperation.TEXT_CONVERSATION)
    assertEquals(CloudEvidenceStatus.UNKNOWN, identityOnlyResult.modelCapability.status)
    assertTrue(identityOnlyResult.modelCapability.explanation.contains("input_modalities evidence is missing"))

    val generic = model(
      capabilitySource = null,
      metadata = metadata(mapOf("modalities_context_api_methods" to field("HIGH", "https://example.invalid/generic"))),
    )
    val genericResult = engine.discover(generic, CloudOperation.TEXT_CONVERSATION)
    assertEquals(CloudEvidenceStatus.UNKNOWN, genericResult.modelCapability.status)
    assertTrue(genericResult.modelCapability.sources.contains("https://example.invalid/generic"))
    assertTrue(genericResult.modelCapability.explanation.contains("canonical_model_id evidence is missing"))
  }

  @Test
  fun testCoverageRequiresExactKnownOperationCasesAndUnimplementedOperationsFailClosed() {
    val textAdapter = GalleryAdapterRegistry.default.contract(
      CloudProvider.OPENROUTER, CloudOperation.TEXT_CONVERSATION,
    )!!
    assertTrue(textAdapter.completeAndTested)
    assertTrue(textAdapter.toolCallingCompleteAndTested)
    val plainTextAdapter = textAdapter.copy(testCoverage = textAdapter.testCoverage -
      GalleryAdapterTestCase.OPENROUTER_TOOL_STREAM - GalleryAdapterTestCase.OPENROUTER_TOOL_JSON)
    assertTrue("Ordinary text chat must not require tool-call tests", plainTextAdapter.completeAndTested)
    assertFalse("Tool invocation remains gated by its own tests", plainTextAdapter.toolCallingCompleteAndTested)
    assertFalse(textAdapter.copy(testCoverage = setOf(GalleryAdapterTestCase.OPENROUTER_TEXT_STREAM)).completeAndTested)
    val declaredCoverage = GalleryAdapterRegistry.default.all().flatMap { it.testCoverage }.toSet()
    declaredCoverage.forEach { testCase ->
      val testClass = Class.forName("com.google.ai.edge.gallery.data.cloud.${testCase.testClassSimpleName}")
      val testMethod = testClass.declaredMethods.singleOrNull { it.name == testCase.testMethodName }
      assertTrue("Missing ${testCase.testClassSimpleName}.${testCase.testMethodName}", testMethod != null)
      assertTrue("Not a JUnit test: ${testCase.testClassSimpleName}.${testCase.testMethodName}",
        testMethod!!.isAnnotationPresent(org.junit.Test::class.java))
    }

    val embeddingAdapter = GalleryAdapterRegistry.default.contract(
      CloudProvider.GEMINI_DEVELOPER, CloudOperation.EMBEDDINGS,
    )
    assertTrue("Gemini Embedding 2 has a dedicated, tested embedding adapter contract.",
      embeddingAdapter != null && embeddingAdapter.completeAndTested)
    // The generic chat fixture has no audio-generation modality or dedicated output adapter.
    assertEquals(null, GalleryAdapterRegistry.default.contract(
      CloudProvider.GEMINI_DEVELOPER, CloudOperation.AUDIO_GENERATION,
    ))
    assertFalse(engine.discover(model(), CloudOperation.AUDIO_GENERATION).eligible)
  }


  @Test
  fun askImagePickerEligibilityIsOperationSpecificAndFailsClosed() {
    val imageUnderstandingOnly = model(
      modalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
    ).copy(
      modelType = CloudModelType.MULTIMODAL,
      chatCompatibility = CloudChatCompatibility.CHAT_COMPATIBLE,
    )
    val understanding = engine.discoverInterface(
      imageUnderstandingOnly,
      CloudGalleryInterface.ASK_IMAGE,
    )
    assertTrue("Verified image input plus the tested chat adapter enables image understanding", understanding.eligible)
    assertEquals(
      listOf(
        CloudOperation.IMAGE_UNDERSTANDING,
        CloudOperation.IMAGE_EDITING,
        CloudOperation.IMAGE_GENERATION,
      ),
      understanding.operationResults.map { it.operation },
    )
    assertTrue(understanding.operationResults.single {
      it.operation == CloudOperation.IMAGE_UNDERSTANDING
    }.eligible)
    assertFalse("Image input must not imply editing", understanding.operationResults.single {
      it.operation == CloudOperation.IMAGE_EDITING
    }.eligible)
    assertFalse("Image input must not imply generation", understanding.operationResults.single {
      it.operation == CloudOperation.IMAGE_GENERATION
    }.eligible)

    val imageOutputOnly = model(modalities = setOf(ModelModality.TEXT)).copy(
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT),
        outputModalities = setOf(ModelModality.IMAGE),
      ),
    )
    val outputEligibility = engine.discoverInterface(imageOutputOnly, CloudGalleryInterface.ASK_IMAGE)
    assertFalse("Image output metadata alone is not a tested Gallery generation adapter", outputEligibility.eligible)
    assertTrue(outputEligibility.operationResults.all { !it.eligible })

    val imageEditingCandidate = imageUnderstandingOnly.copy(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-3.1-flash-image",
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
        outputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
      ),
      supportedGenerationMethods = emptySet(),
      generationMethodsReported = false,
      capabilitySourceUrl = CloudCapabilityDiscoveryEngine.GEMINI_IMAGE_MODEL_CAPABILITY_DOC,
      registryMetadata = imageUnderstandingOnly.registryMetadata!!.copy(
        exactModelId = "gemini-3.1-flash-image",
      ),
    )
    val editing = engine.discover(imageEditingCandidate, CloudOperation.IMAGE_EDITING)
    assertEquals(CloudEvidenceStatus.VERIFIED, editing.modelCapability.status)
    assertEquals(CloudEvidenceStatus.VERIFIED, editing.providerOperation.status)
    assertTrue("Documented exact Gemini image models with verified input/output modalities and a tested adapter enable editing", editing.eligible)
    val generateContentOnlyImageModel = imageEditingCandidate.copy(
      id = "gemini-2.5-flash-image",
      registryMetadata = imageEditingCandidate.registryMetadata!!.copy(
        exactModelId = "gemini-2.5-flash-image",
      ),
    )
    val unsupportedInteractionsRoute = engine.discover(
      generateContentOnlyImageModel, CloudOperation.IMAGE_EDITING,
    )
    assertEquals(CloudEvidenceStatus.UNSUPPORTED, unsupportedInteractionsRoute.providerOperation.status)
    assertFalse("GenerateContent-only Gemini image models must not be sent to the Interactions adapter.",
      unsupportedInteractionsRoute.eligible)

    val imageGenerationCandidate = imageEditingCandidate.copy(
      id = "gemini-3.1-flash-image",
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT),
        outputModalities = setOf(ModelModality.IMAGE),
      ),
      registryMetadata = imageEditingCandidate.registryMetadata!!.copy(
        exactModelId = "gemini-3.1-flash-image",
      ),
    )
    assertTrue(engine.discover(imageGenerationCandidate, CloudOperation.IMAGE_GENERATION).eligible)

    val undocumentedModel = imageGenerationCandidate.copy(
      id = "gemini-3.8-flash",
      registryMetadata = imageGenerationCandidate.registryMetadata!!.copy(
        exactModelId = "gemini-3.8-flash",
      ),
    )
    val unsupportedGeneration = engine.discover(undocumentedModel, CloudOperation.IMAGE_GENERATION)
    assertEquals(CloudEvidenceStatus.UNSUPPORTED, unsupportedGeneration.providerOperation.status)
    assertFalse(unsupportedGeneration.eligible)

    val predictOnlyModel = imageGenerationCandidate.copy(
      id = "virtual-try-on-001",
      registryMetadata = imageGenerationCandidate.registryMetadata!!.copy(
        exactModelId = "virtual-try-on-001",
      ),
    )
    assertFalse(
      "The separate virtual try-on prediction model is not in the documented Gemini Interactions image generation/editing set.",
      engine.discover(predictOnlyModel, CloudOperation.IMAGE_GENERATION).eligible,
    )

    val noTextEditModel = imageEditingCandidate.copy(
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.IMAGE),
        outputModalities = setOf(ModelModality.IMAGE),
      ),
    )
    assertEquals(
      CloudEvidenceStatus.UNSUPPORTED,
      engine.discover(noTextEditModel, CloudOperation.IMAGE_EDITING).modelCapability.status,
    )

    val embeddingOnly = model(modalities = setOf(ModelModality.TEXT)).copy(
      id = "openai/exact-embedding-model",
      modelType = CloudModelType.EMBEDDING,
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT),
        outputModalities = setOf(ModelModality.EMBEDDING),
      ),
      registryMetadata = model().registryMetadata!!.copy(
        exactModelId = "openai/exact-embedding-model",
      ),
    )
    val embeddingEligibility = engine.discoverInterface(embeddingOnly, CloudGalleryInterface.ASK_IMAGE)
    assertFalse("Embedding-only models are not conversational Ask Image models", embeddingEligibility.eligible)
    assertTrue(embeddingEligibility.operationResults.all { !it.eligible })

    val staleImageModel = imageUnderstandingOnly.copy(
      registryMetadata = imageUnderstandingOnly.registryMetadata!!.copy(
        observedAtEpochMillis = now - 181L * 24 * 60 * 60 * 1000,
      ),
    )
    val staleEligibility = engine.discoverInterface(staleImageModel, CloudGalleryInterface.ASK_IMAGE)
    assertFalse("Stale exact-model evidence must not enable Ask Image", staleEligibility.eligible)
    assertTrue(staleEligibility.operationResults.all { !it.eligible })
    assertTrue(staleEligibility.reasons.isNotEmpty())
  }

  @Test
  fun askImageEligibilityDoesNotRequireFunctionCalling() {
    val imageModelWithoutTools = model(
      modalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
      functionCalling = CapabilitySupport.UNSUPPORTED,
    )
    val eligibility = engine.discoverInterface(imageModelWithoutTools, CloudGalleryInterface.ASK_IMAGE)

    assertTrue("Gallery-managed image understanding does not require model-directed tools", eligibility.eligible)
    assertEquals(null, eligibility.functionCallingEvidence)
  }

  @Test
  fun openRouterImagesApiRequiresExactFreshEndpointAndOperationEvidence() {
    val editingModel = openRouterImageModel(
      supportedParameters = setOf("input_references", "response_format"),
      endpointInput = setOf("text", "image"),
    )
    assertTrue(engine.discover(editingModel, CloudOperation.IMAGE_GENERATION).eligible)
    assertTrue(engine.discover(editingModel, CloudOperation.IMAGE_EDITING).eligible)

    val generationOnly = openRouterImageModel(
      supportedParameters = setOf("response_format"),
      endpointInput = setOf("text"),
    )
    assertTrue(engine.discover(generationOnly, CloudOperation.IMAGE_GENERATION).eligible)
    assertFalse(engine.discover(generationOnly, CloudOperation.IMAGE_EDITING).eligible)
    val imageOnlyPicker = engine.discoverInterface(generationOnly, CloudGalleryInterface.ASK_IMAGE)
    assertTrue("Image-only OpenRouter catalog models must enter Ask Image when generation is verified.", imageOnlyPicker.eligible)
    assertTrue(imageOnlyPicker.operationResults.single {
      it.operation == CloudOperation.IMAGE_GENERATION
    }.eligible)
    assertFalse("A dedicated Images API model is not implicitly a Chat Completions understanding model.",
      imageOnlyPicker.operationResults.single {
        it.operation == CloudOperation.IMAGE_UNDERSTANDING
      }.eligible)

    val stale = editingModel.copy(
      registryMetadata = editingModel.registryMetadata!!.copy(
        fieldEvidence = editingModel.registryMetadata!!.fieldEvidence.mapValues { (_, field) ->
          field.copy(observedAtEpochMillis = now - 8L * 24L * 60L * 60L * 1000L)
        },
      ),
    )
    assertFalse(engine.discover(stale, CloudOperation.IMAGE_GENERATION).eligible)
    assertFalse(engine.discover(stale, CloudOperation.IMAGE_EDITING).eligible)
  }

  private fun openRouterImageModel(
    supportedParameters: Set<String>,
    endpointInput: Set<String>,
  ): CloudModel {
    val id = "vendor/exact-image-model"
    val source = "https://openrouter.ai/api/v1/images/models"
    val endpointSource = "$source/$id/endpoints"
    val fields = mapOf(
      "canonical_model_id" to verifiedField(source),
      "input_modalities" to verifiedField(source),
      "output_modalities" to verifiedField(source),
      "image_api_input_modalities" to verifiedField(source),
      "image_api_output_modalities" to verifiedField(source),
      "image_api_supported_parameters" to verifiedField(source),
      "image_api_provider_endpoints" to verifiedField(endpointSource),
    )
    val base = model(
      modalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
      metadata = metadata(fields).copy(
        exactModelId = id,
        stableRecordId = "openrouter-images:$id",
        providerApiCapabilitiesJson = kotlinx.serialization.json.buildJsonObject {
          put("image_api", kotlinx.serialization.json.buildJsonObject {
            put("model_id", id)
            put("endpoint_path", "/api/v1/images/models/$id/endpoints")
            put("is_stale", false)
            put("input_modalities", kotlinx.serialization.json.buildJsonArray {
              add(kotlinx.serialization.json.JsonPrimitive("text"))
              add(kotlinx.serialization.json.JsonPrimitive("image"))
            })
            put("output_modalities", kotlinx.serialization.json.buildJsonArray {
              add(kotlinx.serialization.json.JsonPrimitive("image"))
            })
            put("supported_parameters", kotlinx.serialization.json.buildJsonArray {
              supportedParameters.sorted().forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
            })
            put("provider_endpoints", kotlinx.serialization.json.buildJsonArray {
              add(kotlinx.serialization.json.buildJsonObject {
                put("provider_tag", "verified-provider")
                if ("input_references" in supportedParameters) {
                  put("input_image_role", "edit")
                  put("min_reference_images", 1)
                  put("max_reference_images", 4)
                }
                put("input_modalities", kotlinx.serialization.json.buildJsonArray {
                  endpointInput.sorted().forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                })
                put("output_modalities", kotlinx.serialization.json.buildJsonArray {
                  add(kotlinx.serialization.json.JsonPrimitive("image"))
                })
                put("supported_parameters", kotlinx.serialization.json.buildJsonArray {
                  supportedParameters.sorted().forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                })
              })
            })
          })
        }.toString(),
        observedAtEpochMillis = now,
        fieldEvidence = fields.mapValues { (_, value) ->
          value.copy(sources = listOf(source, endpointSource), observedAtEpochMillis = now)
        } + ("supported_parameters_and_endpoints" to verifiedField(source)),
      ),
    )
    return base.copy(
      id = id,
      displayName = "Exact Images API model",
      modelType = CloudModelType.IMAGE,
      chatCompatibility = CloudChatCompatibility.SPECIALIZED,
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
        outputModalities = setOf(ModelModality.IMAGE),
      ),
      capabilitySourceUrl = source,
      registryMetadata = base.registryMetadata,
    )
  }

  private fun model(
    modalities: Set<ModelModality> = setOf(ModelModality.TEXT, ModelModality.IMAGE),
    capabilitySource: String? = "https://openrouter.ai/api/v1/models",
    metadata: CloudRegistryPickerMetadata = metadata(
      mapOf(
        "canonical_model_id" to verifiedField("https://example.invalid/model-id"),
        "input_modalities" to verifiedField("https://example.invalid/input"),
        "output_modalities" to verifiedField("https://example.invalid/output"),
        "supported_parameters_and_endpoints" to verifiedField("https://example.invalid/endpoints"),
        "function_calling_support" to verifiedField("https://example.invalid/function-calling"),
        "account_access" to field("HIGH", "https://example.invalid/account"),
      ),
      accountAccess = "SUPPORTED",
    ),
    functionCalling: CapabilitySupport = CapabilitySupport.UNKNOWN,
  ) = CloudModel(
    provider = CloudProvider.OPENROUTER,
    id = "openai/exact-test-model",
    displayName = "Exact test model",
    pricing = CloudModelPricing(PricingClass.FREE),
    capabilities = CloudModelCapabilities(
      inputModalities = modalities,
      outputModalities = setOf(ModelModality.TEXT),
      functionCalling = functionCalling,
    ),
    availability = CloudModelAvailability.AVAILABLE,
    capabilitySourceUrl = capabilitySource,
    registryMetadata = metadata,
  )

  private fun metadata(
    fields: Map<String, CloudRegistryFieldEvidence> = emptyMap(),
    accountAccess: String = "NOT_TESTED_ACCOUNT_ACCESS",
  ) = CloudRegistryPickerMetadata(
    stableRecordId = "test-record",
    exactModelId = "openai/exact-test-model",
    confidence = "HIGH",
    reviewStatus = "ACCEPTED",
    catalogListingState = "LISTED",
    providerApiCapabilitiesJson = """{"api_methods":["/api/v1/chat/completions"],"supported_parameters":["max_tokens","temperature"]}""",
    galleryAdapterSupport = "TEST_ONLY",
    accountAccess = accountAccess,
    observedAtEpochMillis = now,
    fieldEvidence = fields + (
      "supported_parameters_and_endpoints" to CloudRegistryFieldEvidence(
        status = "OPENROUTER_CURRENT_CATALOG",
        confidence = "HIGH",
        sources = listOf("https://openrouter.ai/api/v1/models"),
        note = "Synthetic current exact-model route evidence.",
        observedAtEpochMillis = now,
      )
    ),
    unresolvedFields = emptySet(),
  )

  private fun openRouterChatModel(apiCapabilities: String): CloudModel {
    val base = model()
    return base.copy(registryMetadata = base.registryMetadata!!.copy(
      providerApiCapabilitiesJson = apiCapabilities,
      fieldEvidence = base.registryMetadata!!.fieldEvidence + (
        "supported_parameters_and_endpoints" to CloudRegistryFieldEvidence(
          status = "OPENROUTER_CURRENT_CATALOG",
          confidence = "HIGH",
          sources = listOf("https://openrouter.ai/api/v1/models", "https://openrouter.ai/docs/api_reference/models"),
          note = "Exact-model endpoint evidence for the offline test.",
          observedAtEpochMillis = now,
        )
      ),
    ))
  }

  private fun verifiedField(source: String) = CloudRegistryFieldEvidence(
    status = "VERIFIED",
    confidence = "HIGH",
    sources = listOf(source),
    note = "Synthetic exact-field verification for an offline discovery test.",
  )

  private fun field(confidence: String, source: String) = CloudRegistryFieldEvidence(
    status = "REPORTED",
    confidence = confidence,
    sources = listOf(source),
    note = "Offline discovery test evidence.",
  )
}
