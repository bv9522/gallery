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

/** A daily free quota must be refreshed at least once every 24 hours. */
internal const val OPENROUTER_FREE_QUOTA_MAX_AGE_MILLIS = 24L * 60L * 60L * 1000L

/** Effective route tier after catalog evidence, account access, and explicit spending consent. */
enum class CloudEffectiveTier {
  FREE,
  PAID,
  UNKNOWN,
}

/**
 * A dispatch decision for one exact provider/model identity.
 *
 * [routeModelId] is deliberately the provider's canonical ID. The policy never rewrites a model
 * ID, substitutes a paid/free alias, or selects a fallback endpoint.
 */
data class CloudEffectiveTierDecision(
  val tier: CloudEffectiveTier,
  val routeModelId: String,
  val requiresPaidUsageConsent: Boolean,
  val mayDispatch: Boolean,
  val explanation: String,
)

/**
 * Resolves effective tier conservatively. A documented free route remains usable only where the
 * provider can prove it is distinct from paid billing. Paid routing requires fresh provider
 * evidence, exact-model account access at dispatch, and explicit paid-usage consent. Unknown
 * evidence never becomes Free or Paid.
 */
internal fun resolveCloudEffectiveTier(
  model: CloudModel,
  entitlement: CloudAccountEntitlementSnapshot?,
  exactModelAccountAccess: CapabilitySupport,
  paidUsageEnabled: Boolean,
  nowEpochMillis: Long = System.currentTimeMillis(),
  /** Picker may offer a consent-gated Paid choice; dispatch must require exact-model access. */
  requireExactModelAccountAccess: Boolean = true,
  credentialMatches: Boolean = true,
): CloudEffectiveTierDecision {
  val pricing = model.currentAt(nowEpochMillis).pricing
  val freshEntitlement = entitlement
    ?.takeIf { credentialMatches && it.provider == model.provider && it.isFreshAt(nowEpochMillis) }
  val freeTierDocumented =
    pricing.freeTierEvidence.availability == CloudFreeTierAvailability.AVAILABLE &&
      pricing.freeTierEvidence.observedAtEpochMillis?.let {
        it <= nowEpochMillis && nowEpochMillis - it <= CLOUD_PRICING_EVIDENCE_MAX_AGE_MILLIS
      } == true
  // A zero price is not enough: Gallery requires explicit evidence that the route does not need
  // a funded account, or a separate documented free-tier claim.
  val zeroRateIsUsable = pricing.classification == PricingClass.FREE &&
    pricing.requiresFundedAccount == false
  val explicitOpenRouterFreeRoute = model.provider == CloudProvider.OPENROUTER &&
    (model.id.endsWith(":free", ignoreCase = true) ||
      model.id.equals("openrouter/free", ignoreCase = true))
  val usesDynamicOpenRouterRouter = model.provider == CloudProvider.OPENROUTER &&
    (model.id.equals("openrouter/fusion", ignoreCase = true) ||
      model.id.equals("openrouter/pareto-code", ignoreCase = true) ||
      model.id.equals("openrouter/auto", ignoreCase = true) ||
      model.id.endsWith(":online", ignoreCase = true) ||
      model.id.endsWith(":nitro", ignoreCase = true))
  val freshOpenRouterQuotaRemaining = freshEntitlement
    ?.takeIf { it.provider == CloudProvider.OPENROUTER }
    ?.takeIf { quota ->
      quota.freeModelQuotaObservedAtEpochMillis?.let { observedAt ->
        observedAt <= nowEpochMillis &&
          nowEpochMillis - observedAt <= OPENROUTER_FREE_QUOTA_MAX_AGE_MILLIS
      } == true
    }
    ?.freeModelRequestsRemainingToday
  val openRouterFreeQuotaAvailable = model.provider != CloudProvider.OPENROUTER ||
    freshOpenRouterQuotaRemaining?.let { it > 0 } != false
  val freeRouteAvailable = when (model.provider) {
    // Gemini uses the same model endpoint for free and paid project tiers. A documented free
    // tier alone cannot prove that a billing-enabled project will remain on a no-charge route.
    // Only an authoritative, fresh observation that project billing is disabled permits Free.
    CloudProvider.GEMINI_DEVELOPER ->
      (freeTierDocumented || zeroRateIsUsable) &&
        freshEntitlement?.verificationStatus == CloudAccountVerificationStatus.VERIFIED &&
        freshEntitlement.projectBillingEnabled == false &&
        freshEntitlement.generativeLanguageApiEnabled == true &&
        freshEntitlement.apiKeyAllowedForGenerativeLanguage != false
    CloudProvider.OPENROUTER ->
      !usesDynamicOpenRouterRouter &&
        openRouterFreeQuotaAvailable &&
        (explicitOpenRouterFreeRoute || freeTierDocumented || zeroRateIsUsable)
  }
  val paidAccessVerified = when (model.provider) {
    CloudProvider.GEMINI_DEVELOPER ->
      freshEntitlement?.paidTierAccess == CloudPaidTierAccess.ENABLED &&
        freshEntitlement.paidUsageReadiness == CloudPaidUsageReadiness.READY &&
        freshEntitlement.projectBillingEnabled == true &&
        freshEntitlement.generativeLanguageApiEnabled == true &&
        freshEntitlement.apiKeyAllowedForGenerativeLanguage != false
    CloudProvider.OPENROUTER ->
      (!requireExactModelAccountAccess || exactModelAccountAccess == CapabilitySupport.SUPPORTED) &&
        freshEntitlement?.verificationStatus == CloudAccountVerificationStatus.VERIFIED &&
        freshEntitlement.paidTierAccess == CloudPaidTierAccess.ENABLED &&
        freshEntitlement.paidUsageReadiness == CloudPaidUsageReadiness.READY &&
        freshEntitlement.keySpendRemainingUsd?.let { it > 0.0 } != false &&
        freshEntitlement.effectiveBudgetRemainingUsd?.let { it > 0.0 } != false
  }

  // The Picker locks the chosen tier into the selected model. Revalidation may reject that tier
  // if evidence changes, but it must never silently upgrade Free to Paid or downgrade Paid.
  model.selectedEffectiveTier?.let { selectedTier ->
    val stillAuthorized = when (selectedTier) {
      CloudEffectiveTier.FREE -> freeRouteAvailable
      CloudEffectiveTier.PAID -> !explicitOpenRouterFreeRoute && paidAccessVerified && paidUsageEnabled &&
        (pricing.classification == PricingClass.PAID ||
          pricing.freeTierEvidence.availability == CloudFreeTierAvailability.AVAILABLE)
      CloudEffectiveTier.UNKNOWN -> false
    }
    return if (stillAuthorized) {
      CloudEffectiveTierDecision(
        tier = selectedTier,
        routeModelId = model.id,
        requiresPaidUsageConsent = selectedTier == CloudEffectiveTier.PAID,
        mayDispatch = true,
        explanation = if (selectedTier == CloudEffectiveTier.FREE) {
          "The selected Free route remains verified; Gallery will not upgrade it."
        } else {
          "The selected Paid route remains verified and paid usage is enabled."
        },
      )
    } else {
      CloudEffectiveTierDecision(
        tier = CloudEffectiveTier.UNKNOWN,
        routeModelId = model.id,
        requiresPaidUsageConsent = selectedTier == CloudEffectiveTier.PAID,
        mayDispatch = false,
        explanation = "The selected ${selectedTier.name.lowercase()} route is no longer authorized by current evidence or consent. Select the model again after reviewing its tier.",
      )
    }
  }

  if (explicitOpenRouterFreeRoute && freeRouteAvailable) {
    return CloudEffectiveTierDecision(
      tier = CloudEffectiveTier.FREE,
      routeModelId = model.id,
      requiresPaidUsageConsent = false,
      mayDispatch = true,
      explanation = "This canonical OpenRouter route is explicitly Free and cannot be upgraded to Paid.",
    )
  }
  if (freeRouteAvailable && !paidUsageEnabled) {
    return CloudEffectiveTierDecision(
      tier = CloudEffectiveTier.FREE,
      routeModelId = model.id,
      requiresPaidUsageConsent = false,
      mayDispatch = true,
      explanation = "A documented or explicitly zero-priced free route is available. Paid usage is not enabled.",
    )
  }
  if (freeRouteAvailable && !paidAccessVerified) {
    return CloudEffectiveTierDecision(
      tier = CloudEffectiveTier.FREE,
      routeModelId = model.id,
      requiresPaidUsageConsent = false,
      mayDispatch = true,
      explanation = "Paid access is not verified; Gallery retains the free route and will not upgrade it.",
    )
  }
  if (!explicitOpenRouterFreeRoute && paidAccessVerified && paidUsageEnabled &&
    (pricing.classification == PricingClass.PAID ||
      pricing.freeTierEvidence.availability == CloudFreeTierAvailability.AVAILABLE)
  ) {
    return CloudEffectiveTierDecision(
      tier = CloudEffectiveTier.PAID,
      routeModelId = model.id,
      requiresPaidUsageConsent = true,
      mayDispatch = true,
      explanation = "Paid access is verified for this provider/model and paid usage is explicitly enabled.",
    )
  }
  return CloudEffectiveTierDecision(
    tier = CloudEffectiveTier.UNKNOWN,
    routeModelId = model.id,
    requiresPaidUsageConsent = true,
    mayDispatch = false,
    explanation = when {
      !paidAccessVerified -> "Paid access is not verified for this provider/model. No paid request will be sent."
      !paidUsageEnabled -> "Paid access is verified, but paid usage is not enabled. No paid request will be sent."
      else -> "Pricing or tier evidence is incomplete. No request will be sent."
    },
  )
}

private const val CLOUD_PRICING_EVIDENCE_MAX_AGE_MILLIS = 30L * 24L * 60L * 60L * 1000L
