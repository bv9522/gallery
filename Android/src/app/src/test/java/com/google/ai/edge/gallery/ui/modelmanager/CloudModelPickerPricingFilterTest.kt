/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.ui.modelmanager

import com.google.ai.edge.gallery.data.cloud.CloudAccountEntitlementSnapshot
import com.google.ai.edge.gallery.data.cloud.CloudAccountVerificationStatus
import com.google.ai.edge.gallery.data.cloud.CloudEffectiveTier
import com.google.ai.edge.gallery.data.cloud.CloudFreeTierAvailability
import com.google.ai.edge.gallery.data.cloud.CloudFreeTierEvidence
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelPricing
import com.google.ai.edge.gallery.data.cloud.CloudPaidTierAccess
import com.google.ai.edge.gallery.data.cloud.CloudPaidUsageReadiness
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.PricingClass
import org.junit.Assert.assertEquals
import org.junit.Test

class CloudModelPickerPricingFilterTest {
  private fun model(
    id: String,
    pricing: PricingClass,
    provider: CloudProvider = CloudProvider.OPENROUTER,
    freeTier: Boolean = false,
    entitlement: CloudAccountEntitlementSnapshot? = null,
    paidUsageEnabled: Boolean = false,
  ) = CloudModel(
    provider = provider,
    id = id,
    displayName = id,
    pricing = CloudModelPricing(
      classification = pricing,
      requiresFundedAccount = if (pricing == PricingClass.FREE) false else null,
      freeTierEvidence = CloudFreeTierEvidence(
        availability = if (freeTier) CloudFreeTierAvailability.AVAILABLE else CloudFreeTierAvailability.NOT_AVAILABLE,
        observedAtEpochMillis = System.currentTimeMillis(),
        confidence = "HIGH",
      ),
      observedAtEpochMillis = System.currentTimeMillis(),
    ),
    selectedAccountEntitlement = entitlement,
    paidUsageEnabled = paidUsageEnabled,
  )

  private fun entitlement(
    provider: CloudProvider = CloudProvider.OPENROUTER,
    billingEnabled: Boolean? = null,
  ) = CloudAccountEntitlementSnapshot(
    provider = provider,
    verificationStatus = CloudAccountVerificationStatus.VERIFIED,
    paidTierAccess = CloudPaidTierAccess.ENABLED,
    paidUsageReadiness = CloudPaidUsageReadiness.READY,
    projectBillingEnabled = billingEnabled,
    generativeLanguageApiEnabled = if (provider == CloudProvider.GEMINI_DEVELOPER) true else null,
    apiKeyAllowedForGenerativeLanguage = if (provider == CloudProvider.GEMINI_DEVELOPER) true else null,
    keySpendRemainingUsd = 5.0,
    effectiveBudgetRemainingUsd = 5.0,
    evidenceSourceUrl = "https://example.test/account",
    checkedAtEpochMillis = System.currentTimeMillis(),
    explanation = "Verified test account evidence.",
  )

  private fun pricingOption(models: List<CloudModel>, tier: CloudEffectiveTier) =
    cloudPickerFilterOptions(models).getValue(CloudPickerFilterCategory.PRICING).single { it.value == tier.name }

  @Test
  fun pricingFilterExposesExactlyFreeAndPaidAndNoUnknown() {
    val catalog = listOf(model("free", PricingClass.FREE), model("paid", PricingClass.PAID))
    val options = cloudPickerFilterOptions(catalog).getValue(CloudPickerFilterCategory.PRICING)
    assertEquals(listOf("Free", "Paid"), options.map { it.label })
    assertEquals(listOf("FREE", "PAID"), options.map { it.value })
  }

  @Test
  fun freeFilterIncludesOpenRouterFreeAndDualTierButNotPaidOnlyOrUnknown() {
    val catalog = listOf(
      model("static:free", PricingClass.UNKNOWN),
      model("dual-tier", PricingClass.PAID, freeTier = true),
      model("paid-only", PricingClass.PAID),
      model("unknown", PricingClass.UNKNOWN),
    )
    val free = pricingOption(catalog, CloudEffectiveTier.FREE)
    assertEquals(
      setOf("dual-tier", "static:free"),
      filterAndSortCloudModels(catalog, CloudPickerFilterState(selected = setOf(free))).map { it.id }.toSet(),
    )
  }

  @Test
  fun paidFilterRequiresVerifiedAccountAndExplicitPaidUsageConsent() {
    val verified = entitlement()
    val catalog = listOf(
      model("paid-only", PricingClass.PAID, entitlement = verified, paidUsageEnabled = true),
      model("dual-tier", PricingClass.PAID, freeTier = true, entitlement = verified, paidUsageEnabled = true),
      model("dual-tier-consent-off", PricingClass.PAID, freeTier = true, entitlement = verified),
      model("paid-unverified", PricingClass.PAID),
    )
    val paid = pricingOption(catalog, CloudEffectiveTier.PAID)
    assertEquals(
      setOf("dual-tier", "paid-only"),
      filterAndSortCloudModels(catalog, CloudPickerFilterState(selected = setOf(paid))).map { it.id }.toSet(),
    )
    val free = pricingOption(catalog, CloudEffectiveTier.FREE)
    assertEquals(
      setOf("dual-tier-consent-off"),
      filterAndSortCloudModels(catalog, CloudPickerFilterState(selected = setOf(free))).map { it.id }.toSet(),
    )
  }

  @Test
  fun geminiFreeRequiresFreshVerifiedBillingDisabledProject() {
    val verifiedFreeProject = entitlement(CloudProvider.GEMINI_DEVELOPER, billingEnabled = false)
    val catalog = listOf(
      model("gemini-dual", PricingClass.PAID, CloudProvider.GEMINI_DEVELOPER, freeTier = true,
        entitlement = verifiedFreeProject),
      model("gemini-billing-enabled", PricingClass.PAID, CloudProvider.GEMINI_DEVELOPER, freeTier = true,
        entitlement = verifiedFreeProject.copy(projectBillingEnabled = true)),
      model("gemini-unverified", PricingClass.PAID, CloudProvider.GEMINI_DEVELOPER, freeTier = true),
    )
    val free = pricingOption(catalog, CloudEffectiveTier.FREE)
    assertEquals(
      setOf("gemini-dual"),
      filterAndSortCloudModels(catalog, CloudPickerFilterState(selected = setOf(free))).map { it.id }.toSet(),
    )
  }

  @Test
  fun geminiPaidFilterRequiresBillingEnabledProjectAndPaidUsageConsent() {
    val verifiedPaidProject = entitlement(CloudProvider.GEMINI_DEVELOPER, billingEnabled = true)
    val catalog = listOf(
      model("gemini-paid", PricingClass.PAID, CloudProvider.GEMINI_DEVELOPER,
        entitlement = verifiedPaidProject, paidUsageEnabled = true),
      model("gemini-paid-consent-off", PricingClass.PAID, CloudProvider.GEMINI_DEVELOPER,
        entitlement = verifiedPaidProject),
    )
    val paid = pricingOption(catalog, CloudEffectiveTier.PAID)
    assertEquals(
      setOf("gemini-paid"),
      filterAndSortCloudModels(catalog, CloudPickerFilterState(selected = setOf(paid))).map { it.id }.toSet(),
    )
  }

  @Test
  fun selectingFreeOrPaidPricingReplacesTheOtherChoice() {
    val catalog = listOf(model("dual", PricingClass.PAID, freeTier = true))
    val free = pricingOption(catalog, CloudEffectiveTier.FREE)
    val paid = pricingOption(catalog, CloudEffectiveTier.PAID)
    val state = toggleCloudPickerFilter(CloudPickerFilterState(selected = setOf(free)), paid)
    assertEquals(setOf(paid), state.selected)
  }
}
