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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudOperationsTest {
  @Test
  fun onlyExactModelEvidenceEstablishesOperationSupport() {
    val exact = model(
      id = "exact/model",
      inputs = setOf(ModelModality.TEXT, ModelModality.IMAGE),
      outputs = setOf(ModelModality.TEXT),
    )
    val noEvidence = model(id = "neighbor/model")
    val projected = CloudRegistryPickerProjection.project(
      CloudCatalogSnapshot(CloudProvider.OPENROUTER, listOf(exact, noEvidence), fetchedAtEpochMillis = 1),
      emptyList(),
    ).models.associateBy(CloudModel::id)

    val verified = projected.getValue("exact/model")
    val imageSupport = verified.operationSupport.getValue(CloudOperation.IMAGE_UNDERSTANDING)
    assertEquals(CapabilitySupport.SUPPORTED, imageSupport.providerAdvertises)
    assertEquals(CapabilitySupport.SUPPORTED, imageSupport.modelEvidence)
    assertEquals(CapabilitySupport.SUPPORTED, imageSupport.galleryAdapter)
    assertEquals(CapabilitySupport.UNKNOWN, imageSupport.accountAccess)
    assertTrue(imageSupport.gallerySupported)
    assertFalse(imageSupport.executable)
    assertTrue(imageSupport.providerEvidenceSources.isNotEmpty())
    assertTrue(imageSupport.galleryAdapterEvidence.orEmpty().contains("image_url/data-URL"))
    assertTrue(verified.supportsAnyCapability(setOf(CloudCapabilityGroup.ANALYSIS)))
    assertEquals(CapabilitySupport.UNKNOWN,
      projected.getValue("neighbor/model").operationSupport.getValue(CloudOperation.TEXT_CONVERSATION).modelEvidence)
    assertFalse(projected.getValue("neighbor/model").supportsAnyCapability(setOf(CloudCapabilityGroup.ANALYSIS)))
    assertFalse(projected.getValue("neighbor/model").supportsAnyCapability(setOf(CloudCapabilityGroup.GENERATION)))

    val copiedToAnotherId = projected.getValue("exact/model").copy(id = "neighbor/model")
    assertFalse(copiedToAnotherId.supportsAnyCapability(setOf(CloudCapabilityGroup.ANALYSIS)))
    assertTrue(resolve(copiedToAnotherId) is CloudOperationResolution.Rejected)
  }

  @Test
  fun analysisEditingAndGenerationAreOrGroupsOfVerifiedGalleryOperations() {
    val imageChat = projected(model(
      id = "image-chat",
      inputs = setOf(ModelModality.TEXT, ModelModality.IMAGE),
      outputs = setOf(ModelModality.TEXT),
    ))
    val imageGenerator = projected(model(
      id = "image-generator",
      inputs = setOf(ModelModality.TEXT),
      outputs = setOf(ModelModality.IMAGE),
      chat = CloudChatCompatibility.SPECIALIZED,
    ))

    assertTrue(imageChat.supportsAnyCapability(setOf(CloudCapabilityGroup.ANALYSIS)))
    assertTrue(imageChat.supportsAnyCapability(setOf(CloudCapabilityGroup.GENERATION)))
    assertFalse(imageChat.supportsAnyCapability(setOf(CloudCapabilityGroup.EDITING)))
    // Provider/model evidence alone is not enough when Gallery cannot render the operation.
    assertEquals(CapabilitySupport.SUPPORTED,
      imageGenerator.operationSupport.getValue(CloudOperation.IMAGE_GENERATION).modelEvidence)
    assertEquals(CapabilitySupport.UNSUPPORTED,
      imageGenerator.operationSupport.getValue(CloudOperation.IMAGE_GENERATION).galleryAdapter)
    assertFalse(imageGenerator.supportsAnyCapability(setOf(CloudCapabilityGroup.GENERATION)))
    assertTrue(imageChat.supportsAnyCapability(setOf(CloudCapabilityGroup.ANALYSIS, CloudCapabilityGroup.GENERATION)))
  }

  @Test
  fun specializedPrimaryTypeDoesNotHideVerifiedImageAnalysis() {
    val model = projected(model(
      id = "image-specialist",
      inputs = setOf(ModelModality.TEXT, ModelModality.IMAGE),
      outputs = setOf(ModelModality.TEXT),
      chat = CloudChatCompatibility.SPECIALIZED,
    ).copy(modelType = CloudModelType.SPECIALIZED))

    assertEquals(CapabilitySupport.SUPPORTED,
      model.operationSupport.getValue(CloudOperation.IMAGE_UNDERSTANDING).modelEvidence)
    assertTrue(model.supportsAnyCapability(setOf(CloudCapabilityGroup.ANALYSIS)))
  }

  @Test
  fun agentConversationDoesNotDependOnFunctionCallingEvidence() {
    val model = projected(model(
      id = "chat-with-unknown-functions",
      inputs = setOf(ModelModality.TEXT),
      outputs = setOf(ModelModality.TEXT),
    ))
    assertEquals(CapabilitySupport.UNKNOWN, model.capabilities.functionCalling)

    val decision = CloudOperationResolver.resolve(
      model = model,
      operation = CloudOperation.TEXT_CONVERSATION,
      adapterProvider = model.provider,
      access = verifiedAccess,
      paidOrUnknownAcknowledged = false,
    )
    assertTrue(decision is CloudOperationResolution.Resolved)
  }

  @Test
  fun resolverTreatsStaleFreePricingAsUnknownAndRequiresAcknowledgement() {
    val now = System.currentTimeMillis()
    val staleFree = projected(model(
      id = "stale-free-chat",
      inputs = setOf(ModelModality.TEXT),
      outputs = setOf(ModelModality.TEXT),
    ).copy(
      pricing = CloudModelPricing(PricingClass.FREE, observedAtEpochMillis = now - 31L * DAY),
      pricingObservedAtEpochMillis = now - 31L * DAY,
    ))

    val unacknowledged = CloudOperationResolver.resolve(
      model = staleFree,
      operation = CloudOperation.TEXT_CONVERSATION,
      adapterProvider = staleFree.provider,
      access = verifiedAccess,
      paidOrUnknownAcknowledged = false,
    )
    assertTrue(unacknowledged is CloudOperationResolution.Rejected)
    assertTrue((unacknowledged as CloudOperationResolution.Rejected).explanation.contains("cost acknowledgement"))

    val acknowledged = CloudOperationResolver.resolve(
      model = staleFree,
      operation = CloudOperation.TEXT_CONVERSATION,
      adapterProvider = staleFree.provider,
      access = verifiedAccess,
      paidOrUnknownAcknowledged = true,
    )
    assertTrue(acknowledged is CloudOperationResolution.Resolved)
  }

  @Test
  fun resolverRejectsUnknownEvidenceProviderMismatchAndExplicitlyDeniedAccess() {
    val known = projected(model(
      id = "known-chat",
      inputs = setOf(ModelModality.TEXT),
      outputs = setOf(ModelModality.TEXT),
    ))
    val unknown = projected(model(id = "unknown-chat"))

    assertTrue(resolve(unknown) is CloudOperationResolution.Rejected)
    assertTrue(resolve(known, adapterProvider = CloudProvider.GEMINI_DEVELOPER) is CloudOperationResolution.Rejected)
    assertTrue(resolve(known, access = CloudOperationAccess(
      credential = CapabilitySupport.UNKNOWN,
      accountEligibility = CapabilitySupport.SUPPORTED,
    )) is CloudOperationResolution.Rejected)
    assertTrue(resolve(known, access = CloudOperationAccess(
      credential = CapabilitySupport.SUPPORTED,
      accountEligibility = CapabilitySupport.UNKNOWN,
    )) is CloudOperationResolution.Rejected)
    assertTrue(resolve(known, access = CloudOperationAccess(
      credential = CapabilitySupport.SUPPORTED,
      accountEligibility = CapabilitySupport.UNSUPPORTED,
    )) is CloudOperationResolution.Rejected)
    listOf(true, false).forEach { streaming ->
      assertTrue("Unknown account must block streaming=$streaming", resolve(known, access =
        verifiedAccess.copy(accountEligibility = CapabilitySupport.UNKNOWN)) is CloudOperationResolution.Rejected)
      assertTrue("Denied account must block streaming=$streaming", resolve(known, access =
        verifiedAccess.copy(accountEligibility = CapabilitySupport.UNSUPPORTED)) is CloudOperationResolution.Rejected)
    }
  }

  @Test
  fun streamingAndNonStreamingUseTheSameOperationDecisionAndProviderSpecificRoutes() {
    val gemini = projected(model(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-exact",
      inputs = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO, ModelModality.FILE),
      outputs = setOf(ModelModality.TEXT),
    ))
    val router = projected(model(
      provider = CloudProvider.OPENROUTER,
      id = "vendor/router-exact",
      inputs = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.FILE),
      outputs = setOf(ModelModality.TEXT),
    ))

    listOf(CloudOperation.TEXT_CONVERSATION, CloudOperation.IMAGE_UNDERSTANDING,
      CloudOperation.DOCUMENT_ANALYSIS).forEach { operation ->
      val model = gemini
      val resolution = resolve(model, operation)
      assertTrue(resolution is CloudOperationResolution.Resolved)
      val streamingEndpoint = cloudOperationEndpoint(model.provider, operation, model.id, streaming = true)
      val singleEndpoint = cloudOperationEndpoint(model.provider, operation, model.id, streaming = false)
      assertTrue(streamingEndpoint.orEmpty().contains("generativelanguage.googleapis.com"))
      assertTrue(singleEndpoint.orEmpty().contains("generativelanguage.googleapis.com"))
      assertTrue(streamingEndpoint != singleEndpoint)
    }
    assertEquals(
      "https://openrouter.ai/api/v1/chat/completions",
      cloudOperationEndpoint(router.provider, CloudOperation.IMAGE_UNDERSTANDING, router.id, streaming = false),
    )
    assertEquals(
      "https://openrouter.ai/api/v1/chat/completions",
      cloudOperationEndpoint(router.provider, CloudOperation.AUDIO_TRANSCRIPTION, router.id, streaming = false),
    )
    // The route is shared with text chat, but the exact model record does not report audio input.
    assertTrue(resolve(router, CloudOperation.AUDIO_TRANSCRIPTION) is CloudOperationResolution.Rejected)
  }

  @Test
  fun endpointSelectionRejectsDeclaredTestStatusWithoutRequiredCoverage() {
    val defaultContracts = GalleryAdapterRegistry.default.all().map { contract ->
      if (contract.provider == CloudProvider.OPENROUTER && contract.operation == CloudOperation.TEXT_CONVERSATION) {
        contract.copy(testCoverage = emptySet())
      } else contract
    }
    val incompleteAdapters = GalleryAdapterRegistry(defaultContracts)

    assertEquals(null, cloudOperationEndpoint(
      CloudProvider.OPENROUTER,
      CloudOperation.TEXT_CONVERSATION,
      "vendor/model",
      streaming = true,
      adapters = incompleteAdapters,
    ))
  }

  @Test
  fun effectiveTierRequiresExplicitPaidConsentAndAcknowledgement() {
    val model = projected(model(
      id = "effective-tier-chat",
      inputs = setOf(ModelModality.TEXT),
      outputs = setOf(ModelModality.TEXT),
    ).copy(pricing = CloudModelPricing(PricingClass.PAID)))

    val freeRoute = CloudOperationResolver.resolve(
      model, CloudOperation.TEXT_CONVERSATION, model.provider, verifiedAccess,
      paidOrUnknownAcknowledged = false, effectiveTier = CloudEffectiveTier.FREE,
      paidUsageEnabled = false,
    )
    val paidWithoutConsent = CloudOperationResolver.resolve(
      model, CloudOperation.TEXT_CONVERSATION, model.provider, verifiedAccess,
      paidOrUnknownAcknowledged = true, effectiveTier = CloudEffectiveTier.PAID,
      paidUsageEnabled = false,
    )
    val paidWithoutAcknowledgement = CloudOperationResolver.resolve(
      model, CloudOperation.TEXT_CONVERSATION, model.provider, verifiedAccess,
      paidOrUnknownAcknowledged = false, effectiveTier = CloudEffectiveTier.PAID,
      paidUsageEnabled = true,
    )
    val paidAllowed = CloudOperationResolver.resolve(
      model, CloudOperation.TEXT_CONVERSATION, model.provider, verifiedAccess,
      paidOrUnknownAcknowledged = true, effectiveTier = CloudEffectiveTier.PAID,
      paidUsageEnabled = true,
    )
    val unknown = CloudOperationResolver.resolve(
      model, CloudOperation.TEXT_CONVERSATION, model.provider, verifiedAccess,
      paidOrUnknownAcknowledged = true, effectiveTier = CloudEffectiveTier.UNKNOWN,
      paidUsageEnabled = true,
    )

    assertTrue(freeRoute is CloudOperationResolution.Resolved)
    assertTrue(paidWithoutConsent is CloudOperationResolution.Rejected)
    assertTrue(paidWithoutAcknowledgement is CloudOperationResolution.Rejected)
    assertTrue(paidAllowed is CloudOperationResolution.Resolved)
    assertTrue(unknown is CloudOperationResolution.Rejected)
  }

  @Test
  fun paidOrUnknownCostNeedsExplicitAcknowledgementBeforeResolution() {
    val model = projected(model(
      id = "paid-chat",
      inputs = setOf(ModelModality.TEXT),
      outputs = setOf(ModelModality.TEXT),
    ).copy(pricing = CloudModelPricing(PricingClass.UNKNOWN)))
    assertTrue(resolve(model) is CloudOperationResolution.Rejected)
    assertTrue(resolve(model, acknowledged = true) is CloudOperationResolution.Resolved)
  }

  private val verifiedAccess = CloudOperationAccess(
    credential = CapabilitySupport.SUPPORTED,
    accountEligibility = CapabilitySupport.SUPPORTED,
  )

  private fun resolve(
    model: CloudModel,
    operation: CloudOperation = CloudOperation.TEXT_CONVERSATION,
    adapterProvider: CloudProvider = model.provider,
    access: CloudOperationAccess = verifiedAccess,
    acknowledged: Boolean = false,
  ) = CloudOperationResolver.resolve(
    model = model,
    operation = operation,
    adapterProvider = adapterProvider,
    access = access,
    paidOrUnknownAcknowledged = acknowledged,
  )

  private fun projected(model: CloudModel) = CloudOperationProjection.project(model)

  private companion object {
    const val DAY = 24L * 60L * 60L * 1_000L
  }

  private fun model(
    provider: CloudProvider = CloudProvider.OPENROUTER,
    id: String,
    inputs: Set<ModelModality> = emptySet(),
    outputs: Set<ModelModality> = emptySet(),
    chat: CloudChatCompatibility = if (ModelModality.TEXT in inputs && ModelModality.TEXT in outputs) {
      CloudChatCompatibility.CHAT_COMPATIBLE
    } else {
      CloudChatCompatibility.UNKNOWN
    },
  ) = CloudModel(
    provider = provider,
    id = id,
    displayName = id,
    pricing = CloudModelPricing(PricingClass.FREE, observedAtEpochMillis = System.currentTimeMillis()),
    pricingObservedAtEpochMillis = System.currentTimeMillis(),
    availability = CloudModelAvailability.AVAILABLE,
    availabilityObservedAtEpochMillis = System.currentTimeMillis(),
    capabilities = CloudModelCapabilities(inputModalities = inputs, outputModalities = outputs),
    supportedGenerationMethods = setOf("generateContent"),
    generationMethodsReported = true,
    chatCompatibility = chat,
    capabilitySourceUrl = if (provider == CloudProvider.GEMINI_DEVELOPER) {
      "https://ai.google.dev/gemini-api/docs/models"
    } else {
      "https://openrouter.ai/api/v1/models"
    },
    registryMetadata = CloudRegistryPickerMetadata(
      stableRecordId = "operation-test-$id",
      exactModelId = id,
      confidence = "HIGH",
      reviewStatus = "ACCEPTED",
      catalogListingState = "LISTED",
      providerApiCapabilitiesJson = if (provider == CloudProvider.OPENROUTER) {
        """{"api_methods":["/api/v1/chat/completions"],"supported_parameters":["max_tokens"]}"""
      } else "{}",
      galleryAdapterSupport = "TEST_ONLY",
      accountAccess = "NOT_TESTED_ACCOUNT_ACCESS",
      observedAtEpochMillis = System.currentTimeMillis(),
      fieldEvidence = mapOf(
        "canonical_model_id" to CloudRegistryFieldEvidence(
          status = "EXACT_SNAPSHOT_ID", confidence = "HIGH",
          sources = listOf(if (provider == CloudProvider.OPENROUTER) "https://openrouter.ai/api/v1/models" else "https://ai.google.dev/gemini-api/docs/models"),
          note = "Synthetic exact model ID for offline resolver test.",
        ),
        "input_modalities" to CloudRegistryFieldEvidence(
          status = "VERIFIED", confidence = "HIGH", sources = listOf("https://example.invalid/input"),
          note = "Synthetic exact model evidence for offline resolver test.",
        ),
        "output_modalities" to CloudRegistryFieldEvidence(
          status = "VERIFIED", confidence = "HIGH", sources = listOf("https://example.invalid/output"),
          note = "Synthetic exact model evidence for offline resolver test.",
        ),
        "supported_parameters_and_endpoints" to CloudRegistryFieldEvidence(
          status = if (provider == CloudProvider.OPENROUTER) "OPENROUTER_CURRENT_CATALOG" else "VERIFIED",
          confidence = "HIGH",
          sources = listOf("https://openrouter.ai/api/v1/models"),
          note = "Synthetic endpoint proof for routing test.",
        ),
      ),
      unresolvedFields = emptySet(),
    ),
  )
}
