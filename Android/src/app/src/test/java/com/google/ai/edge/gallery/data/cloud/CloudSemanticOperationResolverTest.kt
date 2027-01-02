/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */

package com.google.ai.edge.gallery.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Test

class CloudSemanticOperationResolverTest {
  @Test
  fun resolvesCatalogueOperationWithoutLegacyEnumWhenAllGatesPass() {
    val model = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-test",
      displayName = "Gemini test",
      pricing = CloudModelPricing(PricingClass.FREE),
    )
    val adapter = GalleryAdapterRegistry.default.contract(
      CloudProvider.GEMINI_DEVELOPER,
      "text-conversation",
    )
    val discovery = CloudSemanticOperationDiscovery(
      provider = CloudProvider.GEMINI_DEVELOPER,
      exactModelId = model.id,
      semanticOperationId = "text-conversation",
      routeId = adapter?.routeId,
      modelCapability = CloudCapabilityEvidence(
        CloudEvidenceStatus.VERIFIED,
        exactModelIdentity = "GEMINI_DEVELOPER:gemini-test",
        explanation = "Exact operation evidence",
      ),
      providerOperation = CloudCapabilityEvidence(
        CloudEvidenceStatus.VERIFIED,
        exactModelIdentity = "GEMINI_DEVELOPER:gemini-test",
        explanation = "Exact provider route",
      ),
      adapter = adapter,
      accountAccess = CloudCapabilityEvidence(
        CloudEvidenceStatus.UNKNOWN,
        explanation = "Runtime account access is checked separately",
      ),
      eligible = adapter?.completeAndTested == true,
      reasons = emptyList(),
    )

    val result = CloudSemanticOperationResolver.resolve(
      model = model,
      discovery = discovery,
      adapterProvider = CloudProvider.GEMINI_DEVELOPER,
      access = CloudOperationAccess(
        credential = CapabilitySupport.SUPPORTED,
        accountEligibility = CapabilitySupport.SUPPORTED,
      ),
      paidOrUnknownAcknowledged = false,
      effectiveTier = CloudEffectiveTier.FREE,
    )

    assertEquals(
      CloudSemanticOperationResolution.Resolved(CloudProvider.GEMINI_DEVELOPER, "text-conversation"),
      result,
    )
  }

  @Test
  fun rejectsDiscoveryForDifferentExactModel() {
    val model = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "gemini-current",
      displayName = "Gemini current",
      pricing = CloudModelPricing(PricingClass.FREE),
    )
    val discovery = CloudSemanticOperationDiscovery(
      provider = CloudProvider.GEMINI_DEVELOPER,
      exactModelId = "gemini-previous",
      semanticOperationId = "text-conversation",
      routeId = GalleryAdapterRegistry.default.contract(CloudProvider.GEMINI_DEVELOPER, "text-conversation")?.routeId,
      modelCapability = CloudCapabilityEvidence(CloudEvidenceStatus.VERIFIED, explanation = "stale"),
      providerOperation = CloudCapabilityEvidence(CloudEvidenceStatus.VERIFIED, explanation = "stale"),
      adapter = GalleryAdapterRegistry.default.contract(CloudProvider.GEMINI_DEVELOPER, "text-conversation"),
      accountAccess = CloudCapabilityEvidence(CloudEvidenceStatus.UNKNOWN, explanation = "runtime"),
      eligible = true,
      reasons = emptyList(),
    )

    val result = CloudSemanticOperationResolver.resolve(
      model = model,
      discovery = discovery,
      adapterProvider = CloudProvider.GEMINI_DEVELOPER,
      access = CloudOperationAccess(
        credential = CapabilitySupport.SUPPORTED,
        accountEligibility = CapabilitySupport.SUPPORTED,
      ),
      paidOrUnknownAcknowledged = false,
      effectiveTier = CloudEffectiveTier.FREE,
    )

    assertEquals(true, result is CloudSemanticOperationResolution.Rejected)
  }
}
