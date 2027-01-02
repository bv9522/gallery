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
  fun malformedAndUnknownFuturePriceDimensionsFailClosed() {
    assertNotNull(openRouterFreePricingGuard(model("{not-json"), CloudOperation.TEXT_CONVERSATION))
    assertNotNull(openRouterFreePricingGuard(model("""{"future_modality":"0"}"""), CloudOperation.TEXT_CONVERSATION))
  }

  private fun model(otherRatesJson: String) = CloudModel(
    provider = CloudProvider.OPENROUTER,
    id = "vendor/model:free",
    displayName = "Free model",
    pricing = CloudModelPricing(
      classification = PricingClass.FREE,
      requiresFundedAccount = false,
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
