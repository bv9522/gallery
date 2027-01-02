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

class CloudEffectiveTierPolicyTest {
  private val now = 1_800_000_000_000L

  private fun model(
    provider: CloudProvider = CloudProvider.GEMINI_DEVELOPER,
    classification: PricingClass = PricingClass.PAID,
    freeTier: CloudFreeTierAvailability = CloudFreeTierAvailability.AVAILABLE,
    fundedAccount: Boolean? = null,
  ) = CloudModel(
    provider = provider,
    id = if (provider == CloudProvider.OPENROUTER) {
      if (freeTier == CloudFreeTierAvailability.AVAILABLE) "vendor/model:free" else "vendor/model"
    } else "gemini-test",
    displayName = "Test model",
    pricing = CloudModelPricing(
      classification = classification,
      requiresFundedAccount = fundedAccount,
      observedAtEpochMillis = now,
      freeTierEvidence = CloudFreeTierEvidence(
        availability = freeTier,
        observedAtEpochMillis = now,
        confidence = "HIGH",
      ),
    ),
  )

  private fun geminiEntitlement(
    paid: CloudPaidTierAccess = CloudPaidTierAccess.ENABLED,
    billing: Boolean? = true,
    api: Boolean? = true,
    allowed: Boolean? = true,
    checkedAt: Long = now,
  ) = CloudAccountEntitlementSnapshot(
    provider = CloudProvider.GEMINI_DEVELOPER,
    verificationStatus = CloudAccountVerificationStatus.VERIFIED,
    paidTierAccess = paid,
    paidUsageReadiness = CloudPaidUsageReadiness.READY,
    projectBillingEnabled = billing,
    generativeLanguageApiEnabled = api,
    apiKeyAllowedForGenerativeLanguage = allowed,
    evidenceSourceUrl = "https://cloud.google.com/",
    checkedAtEpochMillis = checkedAt,
    explanation = "test evidence",
  )

  @Test
  fun dualTierModelDefaultsToFreeWhenPaidUsageIsNotEnabled() {
    val decision = resolveCloudEffectiveTier(
      model(), geminiEntitlement(billing = false), CapabilitySupport.SUPPORTED, paidUsageEnabled = false, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.FREE, decision.tier)
    assertTrue(decision.mayDispatch)
    assertFalse(decision.requiresPaidUsageConsent)
  }

  @Test
  fun dualTierModelUsesPaidOnlyWithVerifiedEntitlementAndExplicitConsent() {
    val decision = resolveCloudEffectiveTier(
      model(), geminiEntitlement(), CapabilitySupport.SUPPORTED, paidUsageEnabled = true, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.PAID, decision.tier)
    assertTrue(decision.mayDispatch)
    assertTrue(decision.requiresPaidUsageConsent)
  }

  @Test
  fun unknownOrStaleGeminiBillingCannotAuthorizeFreeOrPaidRoute() {
    val unknown = resolveCloudEffectiveTier(
      model(), geminiEntitlement(paid = CloudPaidTierAccess.UNKNOWN),
      CapabilitySupport.SUPPORTED, paidUsageEnabled = true, nowEpochMillis = now,
    )
    val stale = resolveCloudEffectiveTier(
      model(), geminiEntitlement(checkedAt = now - 25L * 60L * 60L * 1_000L),
      CapabilitySupport.SUPPORTED, paidUsageEnabled = true, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.UNKNOWN, unknown.tier)
    assertEquals(CloudEffectiveTier.UNKNOWN, stale.tier)
    assertFalse(unknown.mayDispatch)
    assertFalse(stale.mayDispatch)
  }

  @Test
  fun billingEnabledGeminiProjectRequiresPaidUsageConsentEvenWithDocumentedFreeTier() {
    val decision = resolveCloudEffectiveTier(
      model(), geminiEntitlement(billing = true), CapabilitySupport.SUPPORTED,
      paidUsageEnabled = false, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.UNKNOWN, decision.tier)
    assertFalse(decision.mayDispatch)
  }

  @Test
  fun zeroPricedGeminiCatalogEntryCannotBypassEnabledProjectBilling() {
    val zeroPriced = model(
      classification = PricingClass.FREE,
      freeTier = CloudFreeTierAvailability.UNKNOWN,
      fundedAccount = false,
    )
    val decision = resolveCloudEffectiveTier(
      zeroPriced, geminiEntitlement(billing = true), CapabilitySupport.SUPPORTED,
      paidUsageEnabled = false, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.UNKNOWN, decision.tier)
    assertFalse(decision.mayDispatch)
  }

  @Test
  fun paidOnlyModelIsBlockedWithoutVerifiedAccessOrConsent() {
    val paidOnly = model(freeTier = CloudFreeTierAvailability.NOT_AVAILABLE)
    val noAccess = resolveCloudEffectiveTier(
      paidOnly, geminiEntitlement(paid = CloudPaidTierAccess.UNKNOWN),
      CapabilitySupport.SUPPORTED, paidUsageEnabled = true, nowEpochMillis = now,
    )
    val noConsent = resolveCloudEffectiveTier(
      paidOnly, geminiEntitlement(), CapabilitySupport.SUPPORTED,
      paidUsageEnabled = false, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.UNKNOWN, noAccess.tier)
    assertFalse(noAccess.mayDispatch)
    assertEquals(CloudEffectiveTier.UNKNOWN, noConsent.tier)
    assertFalse(noConsent.mayDispatch)
  }

  @Test
  fun openRouterPaidAccessRequiresExactModelAccountEligibilityAndAvailableBudget() {
    val model = model(
      provider = CloudProvider.OPENROUTER,
      freeTier = CloudFreeTierAvailability.NOT_AVAILABLE,
    )
    val entitlement = CloudAccountEntitlementSnapshot(
      provider = CloudProvider.OPENROUTER,
      verificationStatus = CloudAccountVerificationStatus.VERIFIED,
      paidTierAccess = CloudPaidTierAccess.ENABLED,
      paidUsageReadiness = CloudPaidUsageReadiness.READY,
      keySpendRemainingUsd = 5.0,
      effectiveBudgetRemainingUsd = 4.0,
      evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
      checkedAtEpochMillis = now,
      explanation = "test evidence",
    )
    val allowed = resolveCloudEffectiveTier(
      model, entitlement, CapabilitySupport.SUPPORTED, paidUsageEnabled = true, nowEpochMillis = now,
    )
    val notListed = resolveCloudEffectiveTier(
      model, entitlement, CapabilitySupport.UNKNOWN, paidUsageEnabled = true, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.PAID, allowed.tier)
    assertEquals(CloudEffectiveTier.UNKNOWN, notListed.tier)
    assertFalse(notListed.mayDispatch)
  }

  @Test
  fun openRouterPickerCanOfferPaidChoiceButDispatchRequiresExactModelAccess() {
    val paidOnly = model(
      provider = CloudProvider.OPENROUTER,
      freeTier = CloudFreeTierAvailability.NOT_AVAILABLE,
    )
    val entitlement = CloudAccountEntitlementSnapshot(
      provider = CloudProvider.OPENROUTER,
      verificationStatus = CloudAccountVerificationStatus.VERIFIED,
      paidTierAccess = CloudPaidTierAccess.ENABLED,
      paidUsageReadiness = CloudPaidUsageReadiness.READY,
      keySpendRemainingUsd = 8.0,
      evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
      checkedAtEpochMillis = now,
      explanation = "authenticated key and available spend limit",
    )
    val pickerDecision = resolveCloudEffectiveTier(
      paidOnly, entitlement, CapabilitySupport.UNKNOWN,
      paidUsageEnabled = true, nowEpochMillis = now,
      requireExactModelAccountAccess = false,
    )
    val lockedPaid = paidOnly.copy(selectedEffectiveTier = pickerDecision.tier)
    val dispatchUnknown = resolveCloudEffectiveTier(
      lockedPaid, entitlement, CapabilitySupport.UNKNOWN,
      paidUsageEnabled = true, nowEpochMillis = now,
    )
    val dispatchVerified = resolveCloudEffectiveTier(
      lockedPaid, entitlement, CapabilitySupport.SUPPORTED,
      paidUsageEnabled = true, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.PAID, pickerDecision.tier)
    assertEquals(CloudEffectiveTier.UNKNOWN, dispatchUnknown.tier)
    assertEquals(CloudEffectiveTier.PAID, dispatchVerified.tier)
    assertFalse(dispatchUnknown.mayDispatch)
    assertTrue(dispatchVerified.mayDispatch)
  }

  @Test
  fun exhaustedOpenRouterBudgetBlocksPaidTier() {
    val model = model(
      provider = CloudProvider.OPENROUTER,
      freeTier = CloudFreeTierAvailability.NOT_AVAILABLE,
    )
    val entitlement = CloudAccountEntitlementSnapshot(
      provider = CloudProvider.OPENROUTER,
      verificationStatus = CloudAccountVerificationStatus.VERIFIED,
      paidUsageReadiness = CloudPaidUsageReadiness.BLOCKED,
      keySpendRemainingUsd = 0.0,
      evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
      checkedAtEpochMillis = now,
      explanation = "exhausted",
    )
    val decision = resolveCloudEffectiveTier(
      model, entitlement, CapabilitySupport.SUPPORTED, paidUsageEnabled = true, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.UNKNOWN, decision.tier)
    assertFalse(decision.mayDispatch)
  }

  @Test
  fun fundedAccountZeroPriceDoesNotBecomeFreeWithoutDocumentedFreeTier() {
    val zeroPrice = model(
      classification = PricingClass.FREE,
      freeTier = CloudFreeTierAvailability.UNKNOWN,
      fundedAccount = true,
    )
    val decision = resolveCloudEffectiveTier(
      zeroPrice, null, CapabilitySupport.UNKNOWN, paidUsageEnabled = false, nowEpochMillis = now,
    )
    val unknownFundedAccount = resolveCloudEffectiveTier(
      model(
        classification = PricingClass.FREE,
        freeTier = CloudFreeTierAvailability.UNKNOWN,
        fundedAccount = null,
      ),
      null,
      CapabilitySupport.UNKNOWN,
      paidUsageEnabled = false,
      nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.UNKNOWN, decision.tier)
    assertEquals(CloudEffectiveTier.UNKNOWN, unknownFundedAccount.tier)
    assertFalse(decision.mayDispatch)
    assertFalse(unknownFundedAccount.mayDispatch)
  }

  @Test
  fun explicitOpenRouterFreeVariantNeverUpgradesToPaid() {
    val freeVariant = model(
      provider = CloudProvider.OPENROUTER,
      freeTier = CloudFreeTierAvailability.AVAILABLE,
    )
    val entitlement = CloudAccountEntitlementSnapshot(
      provider = CloudProvider.OPENROUTER,
      verificationStatus = CloudAccountVerificationStatus.VERIFIED,
      paidTierAccess = CloudPaidTierAccess.UNKNOWN,
      paidUsageReadiness = CloudPaidUsageReadiness.READY,
      keySpendRemainingUsd = 10.0,
      evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
      checkedAtEpochMillis = now,
      explanation = "test evidence",
    )
    val decision = resolveCloudEffectiveTier(
      freeVariant, entitlement, CapabilitySupport.SUPPORTED,
      paidUsageEnabled = true, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.FREE, decision.tier)
    assertEquals(freeVariant.id, decision.routeModelId)
  }

  @Test
  fun openRouterFreeRouterSlugIsExplicitlyFreeEvenWithoutGenericPriceEvidence() {
    val freeRouter = model(
      provider = CloudProvider.OPENROUTER,
      classification = PricingClass.UNKNOWN,
      freeTier = CloudFreeTierAvailability.UNKNOWN,
    ).copy(id = "openrouter/free")
    val decision = resolveCloudEffectiveTier(
      freeRouter, null, CapabilitySupport.UNKNOWN,
      paidUsageEnabled = true, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.FREE, decision.tier)
    assertTrue(decision.mayDispatch)
  }

  @Test
  fun selectedFreeTierCannotBeSilentlyUpgradedAtDispatch() {
    val freeVariant = model(
      provider = CloudProvider.OPENROUTER,
      freeTier = CloudFreeTierAvailability.AVAILABLE,
    ).copy(selectedEffectiveTier = CloudEffectiveTier.FREE)
    val entitlement = CloudAccountEntitlementSnapshot(
      provider = CloudProvider.OPENROUTER,
      verificationStatus = CloudAccountVerificationStatus.VERIFIED,
      paidTierAccess = CloudPaidTierAccess.UNKNOWN,
      paidUsageReadiness = CloudPaidUsageReadiness.READY,
      keySpendRemainingUsd = 10.0,
      effectiveBudgetRemainingUsd = 10.0,
      evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
      checkedAtEpochMillis = now,
      explanation = "test evidence",
    )
    val decision = resolveCloudEffectiveTier(
      freeVariant, entitlement, CapabilitySupport.SUPPORTED,
      paidUsageEnabled = true, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.FREE, decision.tier)
    assertTrue(decision.mayDispatch)
  }

  @Test
  fun selectedPaidTierIsRejectedWhenConsentOrEntitlementChanges() {
    val selectedPaid = model(freeTier = CloudFreeTierAvailability.NOT_AVAILABLE)
      .copy(selectedEffectiveTier = CloudEffectiveTier.PAID)
    val noConsent = resolveCloudEffectiveTier(
      selectedPaid, geminiEntitlement(), CapabilitySupport.SUPPORTED,
      paidUsageEnabled = false, nowEpochMillis = now,
    )
    val stale = resolveCloudEffectiveTier(
      selectedPaid, geminiEntitlement(checkedAt = now - 25L * 60L * 60L * 1_000L),
      CapabilitySupport.SUPPORTED, paidUsageEnabled = true, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.UNKNOWN, noConsent.tier)
    assertEquals(CloudEffectiveTier.UNKNOWN, stale.tier)
    assertFalse(noConsent.mayDispatch)
    assertFalse(stale.mayDispatch)
  }

  @Test
  fun entitlementFromReplacedCredentialCannotAuthorizeSelectedRoute() {
    val selected = model().copy(
      selectedAccountEntitlement = geminiEntitlement(billing = false),
      selectedEffectiveTier = CloudEffectiveTier.FREE,
      selectedCredentialFingerprint = "old-credential-fingerprint",
    )
    val matching = resolveCloudEffectiveTier(
      selected, selected.selectedAccountEntitlement, CapabilitySupport.SUPPORTED,
      paidUsageEnabled = false, nowEpochMillis = now, credentialMatches = true,
    )
    val replaced = resolveCloudEffectiveTier(
      selected, selected.selectedAccountEntitlement, CapabilitySupport.SUPPORTED,
      paidUsageEnabled = false, nowEpochMillis = now, credentialMatches = false,
    )
    assertEquals(CloudEffectiveTier.FREE, matching.tier)
    assertEquals(CloudEffectiveTier.UNKNOWN, replaced.tier)
    assertFalse(replaced.mayDispatch)
  }

  @Test
  fun inferenceRequestInheritsTierEvidenceAndConsentFromSelectedModel() {
    val entitlement = geminiEntitlement()
    val selected = model().copy(
      selectedAccountEntitlement = entitlement,
      paidUsageEnabled = true,
      selectedEffectiveTier = CloudEffectiveTier.PAID,
      selectedCredentialFingerprint = "credential-fingerprint",
    )
    val request = CloudInferenceRequest(model = selected, messages = emptyList())
    assertEquals(entitlement, request.accountEntitlement)
    assertTrue(request.paidUsageEnabled)
    assertEquals(CloudEffectiveTier.PAID, request.model.selectedEffectiveTier)
    assertEquals("credential-fingerprint", request.model.selectedCredentialFingerprint)
  }

  @Test
  fun dynamicOpenRouterRoutersCannotQualifyAsFreeFromZeroPriceCatalogData() {
    listOf(
      "openrouter/fusion",
      "openrouter/pareto-code",
      "openrouter/auto",
      "vendor/model:online",
      "vendor/model:nitro",
    ).forEach { routerId ->
      val router = model(
        provider = CloudProvider.OPENROUTER,
        classification = PricingClass.FREE,
        freeTier = CloudFreeTierAvailability.UNKNOWN,
        fundedAccount = false,
      ).copy(id = routerId)
      val decision = resolveCloudEffectiveTier(
        router, null, CapabilitySupport.UNKNOWN,
        paidUsageEnabled = false, nowEpochMillis = now,
      )
      assertEquals(routerId, CloudEffectiveTier.UNKNOWN, decision.tier)
      assertFalse(decision.mayDispatch)
    }
  }

  @Test
  fun openRouterPaidTierRequiresExplicitVerifiedTierAndReadyState() {
    val paidOnly = model(provider = CloudProvider.OPENROUTER, freeTier = CloudFreeTierAvailability.NOT_AVAILABLE)
    fun entitlement(
      verification: CloudAccountVerificationStatus = CloudAccountVerificationStatus.VERIFIED,
      paidTier: CloudPaidTierAccess = CloudPaidTierAccess.ENABLED,
      readiness: CloudPaidUsageReadiness = CloudPaidUsageReadiness.READY,
    ) = CloudAccountEntitlementSnapshot(
      provider = CloudProvider.OPENROUTER,
      verificationStatus = verification,
      paidTierAccess = paidTier,
      paidUsageReadiness = readiness,
      keySpendRemainingUsd = 5.0,
      effectiveBudgetRemainingUsd = 5.0,
      evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
      checkedAtEpochMillis = now,
      explanation = "test evidence",
    )
    listOf(
      entitlement(verification = CloudAccountVerificationStatus.UNKNOWN),
      entitlement(verification = CloudAccountVerificationStatus.REJECTED),
      entitlement(paidTier = CloudPaidTierAccess.UNKNOWN),
      entitlement(paidTier = CloudPaidTierAccess.DISABLED),
      entitlement(readiness = CloudPaidUsageReadiness.UNKNOWN),
      entitlement(readiness = CloudPaidUsageReadiness.BLOCKED),
    ).forEach { evidence ->
      val decision = resolveCloudEffectiveTier(
        paidOnly, evidence, CapabilitySupport.SUPPORTED,
        paidUsageEnabled = true, nowEpochMillis = now,
        requireExactModelAccountAccess = false,
      )
      assertEquals(CloudEffectiveTier.UNKNOWN, decision.tier)
      assertFalse(decision.mayDispatch)
    }
    val valid = resolveCloudEffectiveTier(
      paidOnly, entitlement(), CapabilitySupport.UNKNOWN,
      paidUsageEnabled = true, nowEpochMillis = now,
      requireExactModelAccountAccess = false,
    )
    assertEquals(CloudEffectiveTier.PAID, valid.tier)
    assertTrue(valid.mayDispatch)
    val dispatchWithoutExactModel = resolveCloudEffectiveTier(
      paidOnly.copy(selectedEffectiveTier = CloudEffectiveTier.PAID),
      entitlement(), CapabilitySupport.UNKNOWN,
      paidUsageEnabled = true, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.UNKNOWN, dispatchWithoutExactModel.tier)
    assertFalse(dispatchWithoutExactModel.mayDispatch)
  }

  @Test
  fun openRouterFreeVariantAndFreeRouterRespectReportedDailyQuota() {
    val freeVariant = model(provider = CloudProvider.OPENROUTER)
    val exhausted = CloudAccountEntitlementSnapshot(
      provider = CloudProvider.OPENROUTER,
      verificationStatus = CloudAccountVerificationStatus.VERIFIED,
      freeModelRequestsRemainingToday = 0,
      freeModelDailyRequestLimit = 50,
      freeModelQuotaObservedAtEpochMillis = now,
      evidenceSourceUrl = "https://openrouter.ai/docs/api_reference/limits",
      checkedAtEpochMillis = now,
      explanation = "free quota exhausted",
    )
    val staticDecision = resolveCloudEffectiveTier(
      freeVariant, exhausted, CapabilitySupport.SUPPORTED,
      paidUsageEnabled = false, nowEpochMillis = now,
    )
    val routerDecision = resolveCloudEffectiveTier(
      freeVariant.copy(id = "openrouter/free"), exhausted, CapabilitySupport.UNKNOWN,
      paidUsageEnabled = false, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.UNKNOWN, staticDecision.tier)
    assertEquals(CloudEffectiveTier.UNKNOWN, routerDecision.tier)
    assertFalse(staticDecision.mayDispatch)
    assertFalse(routerDecision.mayDispatch)
    val unknownQuota = resolveCloudEffectiveTier(
      freeVariant, exhausted.copy(
        freeModelRequestsRemainingToday = null,
        freeModelDailyRequestLimit = null,
        freeModelQuotaObservedAtEpochMillis = null,
      ), CapabilitySupport.SUPPORTED,
      paidUsageEnabled = false, nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.FREE, unknownQuota.tier)
    assertTrue(unknownQuota.mayDispatch)
    val staleZeroQuota = resolveCloudEffectiveTier(
      freeVariant,
      exhausted.copy(
        freeModelQuotaObservedAtEpochMillis = now - 2 * CLOUD_PRICING_EVIDENCE_MAX_AGE_MILLIS,
      ),
      CapabilitySupport.SUPPORTED,
      paidUsageEnabled = false,
      nowEpochMillis = now,
    )
    assertEquals(CloudEffectiveTier.FREE, staleZeroQuota.tier)
    assertTrue(staleZeroQuota.mayDispatch)
  }

  @Test
  fun routeModelIdIsNeverRewrittenByTierResolution() {
    val selected = model(provider = CloudProvider.OPENROUTER)
    val decision = resolveCloudEffectiveTier(
      selected, null, CapabilitySupport.UNKNOWN, paidUsageEnabled = false, nowEpochMillis = now,
    )
    assertEquals(selected.id, decision.routeModelId)
  }
}
