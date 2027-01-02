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

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OpenRouterFreePricingGuardTest {
  @Test
  fun auxiliaryAudioPriceBlocksAudioButNotTextOperation() {
    val model = model("""{"audio":"0.000001"}""")
    assertNull(openRouterFreePricingGuard(model, CloudOperation.TEXT_CONVERSATION))
    assertNotNull(openRouterFreePricingGuard(model, CloudOperation.AUDIO_TRANSCRIPTION))
  }

  @Test
  fun auxiliaryImageTokenPriceBlocksImageAnalysis() {
    val model = model("""{"image_token":"0.000001"}""")
    assertNotNull(openRouterFreePricingGuard(model, CloudOperation.IMAGE_UNDERSTANDING))
    assertNull(openRouterFreePricingGuard(model, CloudOperation.TEXT_ANALYSIS))
  }

  @Test
  fun unboundedTextCacheAndReasoningPricesBlockTextOperations() {
    assertNotNull(openRouterFreePricingGuard(model("""{"input_cache_read":"0.000001"}"""), CloudOperation.TEXT_CONVERSATION))
    assertNotNull(openRouterFreePricingGuard(model("""{"input_cache_write":"0.000001"}"""), CloudOperation.TEXT_GENERATION))
    assertNotNull(openRouterFreePricingGuard(model("""{"internal_reasoning":"0.000001"}"""), CloudOperation.TEXT_ANALYSIS))
  }

  @Test
  fun providerMaxPriceCoveredDimensionsRemainEligible() {
    assertNull(openRouterFreePricingGuard(
      model("""{"image":"0.000001","request":"0.000001"}"""),
      CloudOperation.IMAGE_UNDERSTANDING,
    ))
  }

  @Test
  fun webSearchPricingBlocksFreeRequestsDespiteRequestLevelPluginDisable() {
    assertNotNull(openRouterFreePricingGuard(model("""{"web_search":"0.01"}"""), CloudOperation.TEXT_CONVERSATION))
  }

  @Test
  fun zeroAuxiliaryPricesAreAllowedButConditionalOverridesAreNot() {
    assertNull(openRouterFreePricingGuard(
      model("""{"audio":"0","image_token":0,"input_cache_read":"0","internal_reasoning":"0","discount":1,"web_search":0}"""),
      CloudOperation.AUDIO_TRANSCRIPTION,
    ))
    assertNotNull(openRouterFreePricingGuard(
      model("""{"overrides":[{"min_prompt_tokens":1000,"prompt":"0.000001"}]}"""),
      CloudOperation.TEXT_CONVERSATION,
    ))
    assertNull(openRouterFreePricingGuard(model("""{"video":"0"}"""), CloudOperation.VIDEO_ANALYSIS))
    assertNull(openRouterFreePricingGuard(model("""{"file":"0","document":"0"}"""), CloudOperation.DOCUMENT_ANALYSIS))
    assertNull(openRouterFreePricingGuard(model("""{"embedding":"0"}"""), CloudOperation.EMBEDDINGS))
  }

  @Test
  fun imageAndPerRequestChargesBlockFreeEmbeddingOperations() {
    assertNotNull(openRouterFreePricingGuard(model("""{"image":"0.000001"}"""), CloudOperation.EMBEDDINGS))
    assertNotNull(openRouterFreePricingGuard(model("""{"request":"0.000001"}"""), CloudOperation.EMBEDDINGS))
    assertNull(openRouterFreePricingGuard(model("""{"image":"0","request":"0","embedding":"0"}"""), CloudOperation.EMBEDDINGS))
  }

  @Test
  fun imageEmbeddingRequiresAnExplicitImagePriceObservation() {
    assertNotNull(openRouterFreePricingGuard(
      model("""{"embedding":"0"}"""),
      CloudOperation.EMBEDDINGS,
      usesImageInput = true,
    ))
    assertNull(openRouterFreePricingGuard(
      model("""{"embedding":"0","image":"0"}"""),
      CloudOperation.EMBEDDINGS,
      usesImageInput = true,
    ))
  }

  @Test
  fun missingPricingMetadataBlocksStaticFreeVariantsButNotDocumentedDynamicRouter() {
    assertNotNull(openRouterFreePricingGuard(
      modelWithoutPricingDetails("vendor/model:free"),
      CloudOperation.TEXT_CONVERSATION,
    ))
    assertNull(openRouterFreePricingGuard(
      modelWithoutPricingDetails("openrouter/free"),
      CloudOperation.TEXT_CONVERSATION,
    ))
  }

  @Test
  fun staleOrUndatedAuxiliaryPricesCannotAuthorizeAFreeOperation() {
    val now = System.currentTimeMillis()
    assertNotNull(openRouterFreePricingGuard(
      model("""{"input_cache_read":"0"}""", now - 31L * 24L * 60L * 60L * 1000L),
      CloudOperation.TEXT_CONVERSATION,
      now,
    ))
    assertNotNull(openRouterFreePricingGuard(
      model("""{"internal_reasoning":"0"}""", 0L),
      CloudOperation.TEXT_CONVERSATION,
      now,
    ))
  }

  @Test
  fun retainedSourcePricingCannotBypassGuardAfterStaleNormalizedRatesExpire() {
    val now = System.currentTimeMillis()
    val staleAt = now - 31L * 24L * 60L * 60L * 1000L
    val sourcePricing = """{"prompt":"0","completion":"0","input_cache_read":"0"}"""
    val model = model("""{"input_cache_read":"0"}""", staleAt).copy(
      pricing = model("""{"input_cache_read":"0"}""", staleAt).pricing.copy(
        otherRatesJson = null,
        sourceDetailsJson = sourcePricing,
      ),
    )
    assertNotNull(openRouterFreePricingGuard(model, CloudOperation.TEXT_CONVERSATION, now))
  }

  @Test
  fun staleMediaSpecificPriceDoesNotBlockUnrelatedTextButBlocksItsMediaOperation() {
    val now = System.currentTimeMillis()
    val staleAudio = model("""{"audio":"0"}""", now - 31L * 24L * 60L * 60L * 1000L)
    assertNull(openRouterFreePricingGuard(staleAudio, CloudOperation.TEXT_CONVERSATION, now))
    assertNotNull(openRouterFreePricingGuard(staleAudio, CloudOperation.AUDIO_TRANSCRIPTION, now))
  }

  @Test
  fun malformedAndUnknownFuturePriceDimensionsFailClosed() {
    assertNotNull(openRouterFreePricingGuard(model("{not-json"), CloudOperation.TEXT_CONVERSATION))
    assertNotNull(openRouterFreePricingGuard(model("""{"future_modality":"0"}"""), CloudOperation.TEXT_CONVERSATION))
  }

  private fun modelWithoutPricingDetails(id: String) = CloudModel(
    provider = CloudProvider.OPENROUTER,
    id = id,
    displayName = "Free route",
    pricing = CloudModelPricing(
      classification = PricingClass.UNKNOWN,
      freeTierEvidence = CloudFreeTierEvidence(
        availability = CloudFreeTierAvailability.AVAILABLE,
      ),
    ),
  )

  private fun model(
    otherRatesJson: String,
    observedAtEpochMillis: Long = System.currentTimeMillis(),
  ) = CloudModel(
    provider = CloudProvider.OPENROUTER,
    id = "vendor/model:free",
    displayName = "Free model",
    pricingObservedAtEpochMillis = observedAtEpochMillis,
    pricing = CloudModelPricing(
      classification = PricingClass.FREE,
      requiresFundedAccount = false,
      observedAtEpochMillis = observedAtEpochMillis,
      otherRatesJson = otherRatesJson,
      freeTierEvidence = CloudFreeTierEvidence(
        availability = CloudFreeTierAvailability.AVAILABLE,
      ),
    ),
    capabilities = CloudModelCapabilities(
      inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO),
      outputModalities = setOf(ModelModality.TEXT),
    ),
  )
}
