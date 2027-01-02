/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudCapabilityDiscoveryTest {
  private val now = System.currentTimeMillis()
  private val engine = CloudCapabilityDiscoveryEngine(nowEpochMillis = { now })


  @Test
  fun openRouterFreeRouterIsEligibleOnlyForTestedTextChatAdapter() {
    val router = CloudModel(
      provider = CloudProvider.OPENROUTER,
      id = "openrouter/free",
      displayName = "OpenRouter Free Models Router",
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT),
        outputModalities = setOf(ModelModality.TEXT),
        streaming = CapabilitySupport.SUPPORTED,
      ),
      availability = CloudModelAvailability.AVAILABLE,
      chatCompatibility = CloudChatCompatibility.CHAT_COMPATIBLE,
    )
    assertTrue(engine.discover(router, CloudOperation.TEXT_CONVERSATION).eligible)
    assertTrue(engine.discover(router, CloudOperation.TEXT_ANALYSIS).eligible)
    assertFalse(engine.discover(router, CloudOperation.IMAGE_UNDERSTANDING).eligible)
    assertFalse(engine.discover(router, CloudOperation.AUDIO_TRANSCRIPTION).eligible)
    assertFalse(engine.discover(router, CloudOperation.VIDEO_ANALYSIS).eligible)
    assertFalse(engine.discoverInterfaces(router).getValue(CloudGalleryInterface.AGENT_CHAT).eligible)
  }

  @Test
  fun audioScribeCanOfferImageAttachmentWhenExactModelSupportsBothModalities() {
    val multimodal = model(
      modalities = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO),
    )

    assertTrue(engine.discoverInterface(multimodal, CloudGalleryInterface.AUDIO_SCRIBE).eligible)
    assertTrue(engine.discover(multimodal, CloudOperation.IMAGE_UNDERSTANDING).eligible)
  }

  @Test
  fun mediaInterfaceEligibilityAcceptsAnyVerifiedMediaOperationWithoutTextChat() {
    val audioOnly = model(modalities = setOf(ModelModality.AUDIO))
    val result = engine.discoverInterface(audioOnly, CloudGalleryInterface.AUDIO_SCRIBE)

    assertTrue(result.eligible)
    assertTrue(
      result.operationResults.any { it.operation == CloudOperation.AUDIO_TRANSCRIPTION && it.eligible }
    )
    assertFalse(result.operationResults.any { it.operation == CloudOperation.TEXT_CONVERSATION })
  }

  @Test
  fun verifiedOpenRouterVideoModelIsEligibleForVideoMoment() {
    val videoModel = openRouterChatModel(
      """{"api_methods":["/api/v1/chat/completions"],"supported_parameters":["max_tokens"]}""",
    ).copy(
      capabilities = model().capabilities.copy(
        inputModalities = setOf(ModelModality.TEXT, ModelModality.VIDEO),
        outputModalities = setOf(ModelModality.TEXT),
      ),
    )

    val result = engine.discoverInterface(videoModel, CloudGalleryInterface.VIDEO_MOMENT)

    assertTrue("Video Moment: ${result.reasons}", result.eligible)
    assertTrue(
      result.operationResults.any { it.operation == CloudOperation.VIDEO_ANALYSIS && it.eligible }
    )
  }

  @Test
  fun exactVerifiedEvidenceAndCompleteAdaptersDriveAllFiveInterfaces() {
    val model = model(
      modalities = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO, ModelModality.FILE),
      functionCalling = CapabilitySupport.SUPPORTED,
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
    assertEquals(
      setOf(CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.IMAGE_EDITING, CloudOperation.IMAGE_GENERATION),
      results.getValue(CloudGalleryInterface.ASK_IMAGE).operationResults.map { it.operation }.toSet(),
    )
    assertEquals(
      setOf(CloudOperation.AUDIO_TRANSCRIPTION, CloudOperation.AUDIO_EDITING, CloudOperation.AUDIO_GENERATION),
      results.getValue(CloudGalleryInterface.AUDIO_SCRIBE).operationResults.map { it.operation }.toSet(),
    )
    assertEquals(
      setOf(CloudOperation.VIDEO_ANALYSIS, CloudOperation.VIDEO_EDITING, CloudOperation.VIDEO_GENERATION),
      results.getValue(CloudGalleryInterface.VIDEO_MOMENT).operationResults.map { it.operation }.toSet(),
    )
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
    assertFalse(textAdapter.copy(testCoverage = setOf(GalleryAdapterTestCase.OPENROUTER_TEXT_STREAM)).completeAndTested)
    val declaredCoverage = GalleryAdapterRegistry.default.all().flatMap { it.testCoverage }.toSet()
    declaredCoverage.forEach { testCase ->
      val testClass = Class.forName("com.google.ai.edge.gallery.data.cloud.${testCase.testClassSimpleName}")
      val testMethod = testClass.declaredMethods.singleOrNull { it.name == testCase.testMethodName }
      assertTrue("Missing ${testCase.testClassSimpleName}.${testCase.testMethodName}", testMethod != null)
      assertTrue("Not a JUnit test: ${testCase.testClassSimpleName}.${testCase.testMethodName}",
        testMethod!!.isAnnotationPresent(org.junit.Test::class.java))
    }

    val unsupported = GalleryAdapterRegistry.default.contract(
      CloudProvider.GEMINI_DEVELOPER, CloudOperation.EMBEDDINGS,
    )
    assertEquals(null, unsupported)
    assertFalse(engine.discover(model(), CloudOperation.EMBEDDINGS).eligible)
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
