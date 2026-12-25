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
  private val engine = CloudCapabilityDiscoveryEngine()

  @Test
  fun exactVerifiedEvidenceAndCompleteAdaptersDriveAllFiveInterfaces() {
    val model = model(
      modalities = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO, ModelModality.FILE),
      functionCalling = CapabilitySupport.SUPPORTED,
    )

    val results = engine.discoverInterfaces(model)

    assertEquals(5, results.size)
    CloudGalleryInterface.entries.forEach { interfaceId ->
      assertTrue("$interfaceId: ${results.getValue(interfaceId).reasons}", results.getValue(interfaceId).eligible)
    }
    assertEquals(CloudEvidenceStatus.VERIFIED, results.getValue(CloudGalleryInterface.AGENT_CHAT).functionCallingEvidence?.status)
  }

  @Test
  fun inferredEvidenceIsRetainedButCannotEnableAnInterface() {
    val fields = mapOf(
      "input_modalities" to field("MEDIUM", "https://example.invalid/input"),
      "output_modalities" to field("MEDIUM", "https://example.invalid/output"),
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
        "input_modalities" to verifiedField("https://example.invalid/input"),
        "output_modalities" to verifiedField("https://example.invalid/output"),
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
        "input_modalities" to verifiedField("https://example.invalid/input"),
        "output_modalities" to verifiedField("https://example.invalid/output"),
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
    val urlOnly = model(capabilitySource = "https://example.invalid/catalog", metadata = metadata())
    val result = engine.discover(urlOnly, CloudOperation.TEXT_CONVERSATION)
    assertEquals(CloudEvidenceStatus.UNKNOWN, result.modelCapability.status)
    assertTrue(result.modelCapability.sources.isEmpty())

    val generic = model(
      capabilitySource = null,
      metadata = metadata(mapOf(
        "modalities_context_api_methods" to field("HIGH", "https://example.invalid/generic"),
      )),
    )
    val genericResult = engine.discover(generic, CloudOperation.TEXT_CONVERSATION)
    assertEquals(CloudEvidenceStatus.UNKNOWN, genericResult.modelCapability.status)
    assertTrue(genericResult.modelCapability.sources.isEmpty())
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
        "input_modalities" to verifiedField("https://example.invalid/input"),
        "output_modalities" to verifiedField("https://example.invalid/output"),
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
    confidence = "HIGH",
    reviewStatus = "ACCEPTED",
    catalogListingState = "LISTED",
    providerApiCapabilitiesJson = "{}",
    galleryAdapterSupport = "TEST_ONLY",
    accountAccess = accountAccess,
    observedAtEpochMillis = 1L,
    fieldEvidence = fields,
    unresolvedFields = emptySet(),
  )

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
