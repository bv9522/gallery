/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 */

package com.google.ai.edge.gallery.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test

class CloudFreeRouterCatalogProjectionTest {
  @Test
  fun openRouterProjectionAddsOneDistinctTextOnlyDynamicRouteAndCachesIt() {
    val fetched = openRouterFetch(
      observation(
        "vendor/static-model",
        """{"id":"vendor/static-model","name":"Static model","architecture":{"input_modalities":["text"],"output_modalities":["text"]},"pricing":{"prompt":"0.000001","completion":"0.000001"},"supported_parameters":[]}""",
      ),
    )

    val projected = fetched.toPickerCatalog()
    val router = projected.models.single { it.id == "openrouter/free" }
    assertEquals(2, projected.models.size)
    assertEquals("OpenRouter Free Models Router", router.displayName)
    assertEquals(PricingClass.UNKNOWN, router.pricing.classification)
    assertEquals(CloudFreeTierAvailability.AVAILABLE, router.pricing.freeTierEvidence.availability)
    assertEquals(CloudModelType.TEXT, router.modelType)
    assertEquals(setOf(ModelModality.TEXT), router.capabilities.inputModalities)
    assertEquals(setOf(ModelModality.TEXT), router.capabilities.outputModalities)
    assertEquals(CapabilitySupport.UNKNOWN, router.capabilities.functionCalling)
    assertEquals(CloudChatCompatibility.CHAT_COMPATIBLE, router.chatCompatibility)

    val restored = projected.toCacheJson().toCloudCatalogSnapshot(CloudProvider.OPENROUTER)
    val restoredRouters = restored.models.filter { it.id == "openrouter/free" }
    assertEquals(1, restoredRouters.size)
    assertEquals(CloudFreeTierAvailability.AVAILABLE, restoredRouters.single().pricing.freeTierEvidence.availability)
    assertEquals(CloudPricingEvidenceSource.NONE, restoredRouters.single().pricingEvidenceSource)
    assertEquals(setOf(ModelModality.TEXT), restoredRouters.single().capabilities.inputModalities)
    val registryProjected = CloudRegistryPickerProjection.project(restored, emptyList())
    assertEquals(1, registryProjected.models.count { it.id == "openrouter/free" })
    assertEquals(
      CapabilitySupport.SUPPORTED,
      registryProjected.models.single { it.id == "openrouter/free" }
        .operationSupport.getValue(CloudOperation.TEXT_CONVERSATION).galleryAdapter,
    )
  }

  @Test
  fun existingProviderRouterIdentityIsNotDuplicated() {
    val fetched = openRouterFetch(
      observation(
        "openrouter/free",
        """{"id":"openrouter/free","name":"Provider-listed Free Router","architecture":{"input_modalities":["text"],"output_modalities":["text"]},"pricing":{"prompt":"0","completion":"0"},"supported_parameters":[]}""",
      ),
    )

    val projected = fetched.toPickerCatalog()
    assertEquals(1, projected.models.count { it.id.equals("openrouter/free", ignoreCase = true) })
    assertEquals("Provider-listed Free Router", projected.models.single().displayName)
  }

  @Test
  fun geminiProjectionNeverAddsOpenRouterDynamicRoute() {
    val fetched = CloudCatalogFetchResult(
      provider = CloudProvider.GEMINI_DEVELOPER,
      sourceUrl = "https://generativelanguage.googleapis.com/v1beta/models",
      retrievedAtEpochMillis = 1234L,
      rawResponsePages = listOf("""{"models":[]}"""),
      observations = listOf(
        observation(
          CloudProvider.GEMINI_DEVELOPER,
          "gemini-test",
          "https://generativelanguage.googleapis.com/v1beta/models",
          """{"name":"models/gemini-test","supportedGenerationMethods":["generateContent"]}""",
        ),
      ),
      isComplete = true,
    )

    val projected = fetched.toPickerCatalog()
    assertFalse(projected.models.any { it.id == "openrouter/free" })
    assertNotNull(projected.models.singleOrNull { it.id == "gemini-test" })
  }

  private fun openRouterFetch(vararg observations: CloudCatalogObservation) = CloudCatalogFetchResult(
    provider = CloudProvider.OPENROUTER,
    sourceUrl = "https://openrouter.ai/api/v1/models",
    retrievedAtEpochMillis = 1234L,
    rawResponsePages = listOf("{}"),
    observations = observations.toList(),
    isComplete = true,
  )

  private fun observation(id: String, raw: String) = observation(
    CloudProvider.OPENROUTER,
    id,
    "https://openrouter.ai/api/v1/models",
    raw,
  )

  private fun observation(provider: CloudProvider, id: String, sourceUrl: String, raw: String) =
    CloudCatalogObservation(
      provider = provider,
      exactModelId = id,
      sourceUrl = sourceUrl,
      rawModelJson = raw,
      fields = kotlinx.serialization.json.Json.parseToJsonElement(raw) as kotlinx.serialization.json.JsonObject,
    )
}
