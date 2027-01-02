/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */

package com.google.ai.edge.gallery.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudSemanticOperationDiscoveryTest {

  @Test
  fun freshExactGeminiEmbedding2MethodEvidenceVerifiesMultimodalOperationWithoutRegistryGuessing() {
    val now = 1_800_000_000_000L
    val model = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "models/gemini-embedding-2",
      displayName = "Gemini Embedding 2",
      providerCatalogObservedAtEpochMillis = now,
      supportedGenerationMethods = setOf("embedContent"),
      generationMethodsReported = true,
    )
    val engine = CloudCapabilityDiscoveryEngine(nowEpochMillis = { now })

    val result = engine.discover(model, "image-embedding", "gemini-developer:image-embedding:embed-content")

    assertEquals(CloudEvidenceStatus.VERIFIED, result.modelCapability.status)
    assertEquals(CloudEvidenceStatus.VERIFIED, result.providerOperation.status)
    assertTrue(result.modelCapability.sources.contains("https://ai.google.dev/gemini-api/docs/embeddings"))
    // Evidence is established, but the adapter remains partial until its full acceptance gate passes.
    assertFalse(result.eligible)
  }

  @Test
  fun geminiEmbedding2EvidenceFailsClosedForStaleOrMissingMethodMetadata() {
    val now = 1_800_000_000_000L
    val stale = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-embedding-2",
      displayName = "Gemini Embedding 2",
      providerCatalogObservedAtEpochMillis = now - 8L * 24L * 60L * 60L * 1_000L,
      supportedGenerationMethods = setOf("embedContent"),
      generationMethodsReported = true,
    )
    val methodsMissing = stale.copy(
      providerCatalogObservedAtEpochMillis = now,
      supportedGenerationMethods = emptySet(),
      generationMethodsReported = false,
    )
    val engine = CloudCapabilityDiscoveryEngine(nowEpochMillis = { now })

    assertEquals(CloudEvidenceStatus.UNKNOWN, engine.discover(stale, "audio-embedding").modelCapability.status)
    assertEquals(CloudEvidenceStatus.UNKNOWN, engine.discover(methodsMissing, "video-embedding").modelCapability.status)

    val explicitlyUnsupported = methodsMissing.copy(
      supportedGenerationMethods = setOf("generateContent"),
      generationMethodsReported = true,
    )
    assertEquals(
      CloudEvidenceStatus.UNSUPPORTED,
      engine.discover(explicitlyUnsupported, "document-embedding").modelCapability.status,
    )
  }

  @Test
  fun unknownCatalogueOperationFailsClosedWithoutLegacyEnum() {
    val model = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-test",
      displayName = "Gemini test",
    )
    val engine = CloudCapabilityDiscoveryEngine(
      providers = ProviderOperationRegistry(emptyList()),
      adapters = GalleryAdapterRegistry(),
    )

    val result = engine.discover(model, "unknown-semantic-operation")

    assertEquals("unknown-semantic-operation", result.semanticOperationId)
    assertEquals(CloudEvidenceStatus.UNKNOWN, result.modelCapability.status)
    assertFalse(result.eligible)
    assertNull(result.adapter)
  }

  @Test
  fun semanticRouteAndAdapterAreResolvedWithoutLegacyEnum() {
    val route = ProviderOperationDefinition(
      provider = CloudProvider.GEMINI_DEVELOPER,
      endpointTemplate = "https://example.invalid/v1/models/{model}:ocr",
      requiredHeaders = setOf("x-api-key"),
      requestFormat = "OCR JSON",
      responseFormat = "OCR text",
      evidenceSource = "https://example.invalid/ocr",
      lifecycle = "Single response",
      semanticOperationId = "image-ocr",
      routeId = "gemini:image-ocr:dedicated",
    )
    val adapter = GalleryAdapterContract(
      provider = CloudProvider.GEMINI_DEVELOPER,
      modelMatchingRule = "Exact model and operation evidence",
      endpointSelection = "Exact semantic route",
      httpMethod = "POST",
      requiredHeaders = setOf("x-api-key"),
      requestSerialization = "OCR serializer",
      inputRequirements = setOf(ModelModality.IMAGE),
      contentFormatting = "Image bytes",
      responseParsing = "OCR response parser",
      resultDelivery = "Structured text",
      streamingOrAsyncLifecycle = "Single response",
      errorHandling = "Normalized provider errors",
      cancellationBehavior = "Coroutine cancellation",
      authenticationRequirement = "Configured key",
      consentRequirement = "User consent",
      costRequirement = "Existing pricing gate",
      implementationStatus = GalleryAdapterImplementationStatus.PARTIALLY_IMPLEMENTED,
      testCoverage = emptySet(),
      evidenceSources = listOf("https://example.invalid/ocr"),
      semanticOperationId = "image-ocr",
      routeId = "gemini:image-ocr:dedicated",
    )
    val model = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-test",
      displayName = "Gemini test",
    )
    val engine = CloudCapabilityDiscoveryEngine(
      providers = ProviderOperationRegistry(listOf(route)),
      adapters = GalleryAdapterRegistry(listOf(adapter)),
    )

    val result = engine.discover(model, "image-ocr", "gemini:image-ocr:dedicated")

    assertEquals("image-ocr", result.semanticOperationId)
    assertNotNull(result.adapter)
    assertEquals("gemini:image-ocr:dedicated", result.adapter?.routeId)
    assertEquals(null, result.adapter?.operation)
    assertFalse(result.eligible)
    assertTrue(result.reasons.isNotEmpty())
  }
}
