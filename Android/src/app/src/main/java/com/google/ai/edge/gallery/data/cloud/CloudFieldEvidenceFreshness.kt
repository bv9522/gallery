/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package com.google.ai.edge.gallery.data.cloud

private const val CLOUD_MILLIS_PER_DAY = 24L * 60L * 60L * 1_000L

/** Purpose-specific freshness windows for independent provider and Registry evidence. */
internal enum class CloudEvidenceField(val maxAgeMillis: Long) {
  IDENTITY_AND_DOCUMENTATION(180L * CLOUD_MILLIS_PER_DAY),
  PROVIDER_ENDPOINT(7L * CLOUD_MILLIS_PER_DAY),
  LIFECYCLE(7L * CLOUD_MILLIS_PER_DAY),
  PRICING(30L * CLOUD_MILLIS_PER_DAY),
  RUNTIME_ACCOUNT(0L),
}

internal fun cloudEvidenceObservationIsFresh(
  observedAtEpochMillis: Long?,
  nowEpochMillis: Long,
  field: CloudEvidenceField,
): Boolean {
  if (observedAtEpochMillis == null || observedAtEpochMillis <= 0L) return false
  if (observedAtEpochMillis > nowEpochMillis) return false
  return nowEpochMillis - observedAtEpochMillis <= field.maxAgeMillis
}

internal fun CloudRegistryFieldEvidence.isUsableCurrentEvidence(
  fallbackObservedAtEpochMillis: Long?,
  nowEpochMillis: Long,
  field: CloudEvidenceField,
): Boolean {
  if (!confidence.equals("HIGH", ignoreCase = true) || status.isBlank()) return false
  if (status.contains("CONFLICT", ignoreCase = true) ||
    listOf(
      "UNRESOLVED", "UNKNOWN", "NOT_REPORTED", "NOT_FOUND", "NOT_TESTED", "NOT_REFRESHED",
      "SNAPSHOT_LISTED_ONLY", "EXISTING_AUDIT_BASELINE", "STALE", "SUPERSEDED",
    ).any { status.contains(it, ignoreCase = true) }
  ) return false
  val observedAt = observedAtEpochMillis ?: fallbackObservedAtEpochMillis
  return cloudEvidenceObservationIsFresh(observedAt, nowEpochMillis, field)
}

/** Field-specific policy matching discovery; capability documentation uses the 180-day window. */
internal fun cloudEvidenceFieldPolicy(field: String): CloudEvidenceField = when (field.lowercase()) {
  "pricing" -> CloudEvidenceField.PRICING
  "availability", "lifecycle", "catalog_listing", "catalog_listing_state" -> CloudEvidenceField.LIFECYCLE
  "supported_parameters_and_endpoints", "provider_api_capabilities", "api_methods", "supported_parameters" ->
    CloudEvidenceField.PROVIDER_ENDPOINT
  "account_access", "runtime_entitlement" -> CloudEvidenceField.RUNTIME_ACCOUNT
  "input_modalities", "output_modalities", "context_window_tokens", "maximum_output_tokens",
  "streaming_support", "function_calling_support", "structured_output_support" ->
    CloudEvidenceField.IDENTITY_AND_DOCUMENTATION
  else -> CloudEvidenceField.IDENTITY_AND_DOCUMENTATION
}

/**
 * Observation time for the active pricing evidence source. Registry pricing never inherits a
 * provider-catalog timestamp; it uses only Registry pricing evidence timestamps. Provider pricing
 * may use the catalog fallback when its own per-field timestamp is absent in legacy data.
 */
internal fun CloudModel.pricingEvidenceObservedAtEpochMillis(
  catalogObservedAtEpochMillis: Long? = null,
): Long? = when (pricingEvidenceSource) {
  CloudPricingEvidenceSource.REGISTRY -> pricing.observedAtEpochMillis
    ?: registryMetadata?.fieldEvidence?.get("pricing")?.observedAtEpochMillis?.takeIf { it > 0L }
    ?: registryMetadata?.observedAtEpochMillis?.takeIf { it > 0L }
  else -> pricing.observedAtEpochMillis
    ?: pricingObservedAtEpochMillis
    ?: catalogObservedAtEpochMillis
}

internal fun CloudModelPricing.currentAt(
  nowEpochMillis: Long,
  fallbackObservedAtEpochMillis: Long? = null,
): CloudModelPricing {
  val pricingObservedAt = observedAtEpochMillis ?: fallbackObservedAtEpochMillis
  val pricingIsFresh = classification == PricingClass.UNKNOWN ||
    cloudEvidenceObservationIsFresh(
      pricingObservedAt,
      nowEpochMillis,
      CloudEvidenceField.PRICING,
    )
  // Auxiliary rates can still authorize/block a Free route even when the main classification is
  // UNKNOWN, so they must age independently rather than inheriting that classification shortcut.
  val auxiliaryPricingIsFresh = otherRatesJson == null ||
    cloudEvidenceObservationIsFresh(pricingObservedAt, nowEpochMillis, CloudEvidenceField.PRICING)
  // Free-tier evidence has its own timestamp; a newer/older numeric-price timestamp cannot
  // silently refresh or validate this independent claim.
  val freeTierObservedAt = freeTierEvidence.observedAtEpochMillis
  val freeTierIsFresh = freeTierEvidence.availability == CloudFreeTierAvailability.UNKNOWN ||
    cloudEvidenceObservationIsFresh(freeTierObservedAt, nowEpochMillis, CloudEvidenceField.PRICING)
  val currentClassification = if (pricingIsFresh) classification else PricingClass.UNKNOWN
  val currentFreeTierEvidence = if (freeTierIsFresh) freeTierEvidence else CloudFreeTierEvidence()
  val stalePublishedPricing = classification != PricingClass.UNKNOWN && !pricingIsFresh
  val staleAuxiliaryPricing = otherRatesJson != null && !auxiliaryPricingIsFresh
  val staleFreeTierEvidence = freeTierEvidence.availability != CloudFreeTierAvailability.UNKNOWN &&
    !freeTierIsFresh
  if (!stalePublishedPricing && !staleAuxiliaryPricing && !staleFreeTierEvidence) return this

  val currentNotes = when {
    stalePublishedPricing ->
      "Current pricing has not been established; the available pricing observation is missing, stale, or invalid."
    staleFreeTierEvidence -> listOfNotNull(
      notes?.takeUnless {
        it.contains("free tier is documented", ignoreCase = true) ||
          it.contains("free-tier", ignoreCase = true)
      },
      "Documented free-tier evidence is stale or has no trustworthy observation timestamp.",
    ).joinToString(" ")
    staleAuxiliaryPricing -> listOfNotNull(
      notes?.takeUnless { it.contains("auxiliary pricing", ignoreCase = true) },
      "Auxiliary pricing evidence is stale or has no trustworthy observation timestamp.",
    ).joinToString(" ")
    else -> notes
  }
  return copy(
    classification = currentClassification,
    inputUsdPerMillionTokens = if (stalePublishedPricing) null else inputUsdPerMillionTokens,
    outputUsdPerMillionTokens = if (stalePublishedPricing) null else outputUsdPerMillionTokens,
    notes = currentNotes,
    sourceUrl = if (stalePublishedPricing) null else sourceUrl,
    requiresFundedAccount = if (stalePublishedPricing) null else requiresFundedAccount,
    pricingMode = if (stalePublishedPricing || staleAuxiliaryPricing) null else pricingMode,
    currencyCode = if (stalePublishedPricing || staleAuxiliaryPricing) null else currencyCode,
    otherRatesJson = if (stalePublishedPricing || staleAuxiliaryPricing) null else otherRatesJson,
    effectiveFrom = if (stalePublishedPricing || staleAuxiliaryPricing) null else effectiveFrom,
    effectiveUntil = if (stalePublishedPricing || staleAuxiliaryPricing) null else effectiveUntil,
    evidenceConfidence = if (stalePublishedPricing || staleAuxiliaryPricing) null else evidenceConfidence,
    // Keep sourceDetailsJson as immutable provenance; operational normalized fields above age out.
    freeTierEvidence = currentFreeTierEvidence,
  )
}

internal fun CloudModel.currentAt(
  nowEpochMillis: Long,
  catalogObservedAtEpochMillis: Long? = null,
): CloudModel {
  val pricingEvidence = registryMetadata?.fieldEvidence?.get("pricing")
  val pricingConflict = pricingEvidence?.status?.contains("CONFLICT", ignoreCase = true) == true &&
    pricingEvidenceSource != CloudPricingEvidenceSource.PROVIDER_CATALOG
  val activePricingObservedAt = pricingEvidenceObservedAtEpochMillis(catalogObservedAtEpochMillis)
  val pricing = if (pricingConflict) {
    CloudModelPricing(
      PricingClass.UNKNOWN,
      notes = "Conflicting pricing evidence from the Registry was rejected; published pricing and free-tier availability are unknown.",
      sourceDetailsJson = pricing.sourceDetailsJson,
    )
  } else {
    pricing.currentAt(nowEpochMillis, activePricingObservedAt)
  }
  val availabilityEvidence = registryMetadata?.fieldEvidence?.let { fields ->
    fields["availability"] ?: fields["lifecycle"] ?: fields["catalog_listing"] ?: fields["catalog_listing_state"]
  }
  val lifecycleConflict = availabilityEvidence?.status?.contains("CONFLICT", ignoreCase = true) == true
  val lifecycleObservedAt = availabilityObservedAtEpochMillis ?: catalogObservedAtEpochMillis
  val lifecycleCurrent = cloudEvidenceObservationIsFresh(
    lifecycleObservedAt,
    nowEpochMillis,
    CloudEvidenceField.LIFECYCLE,
  )
  val availability = if (lifecycleCurrent && !lifecycleConflict) availability else CloudModelAvailability.UNKNOWN
  val effectiveAvailabilityNotes = if (availability == CloudModelAvailability.UNKNOWN &&
    (this.availability != CloudModelAvailability.UNKNOWN || lifecycleConflict)
  ) {
    if (lifecycleConflict) "Conflicting Registry lifecycle evidence was rejected; availability is unknown."
    else "Current provider-catalog availability has not been established; its lifecycle observation is missing, stale, future-dated, or conflicting."
  } else availabilityNotes
  return copy(
    pricing = pricing,
    pricingObservedAtEpochMillis = activePricingObservedAt,
    availability = availability,
    availabilityObservedAtEpochMillis = lifecycleObservedAt,
    availabilityNotes = effectiveAvailabilityNotes,
  )
}

internal fun CloudCatalogSnapshot.currentAt(nowEpochMillis: Long): CloudCatalogSnapshot = copy(
  models = models.map { model ->
    // The snapshot retrieval time is a compatibility fallback for provider facts written before
    // per-field timestamps existed. Distinct fields still age under their own policy windows.
    model.currentAt(nowEpochMillis, fetchedAtEpochMillis)
  },
)

internal fun cloudRegistryEvidenceFreshnessLabel(
  field: String,
  evidence: CloudRegistryFieldEvidence,
  fallbackObservedAtEpochMillis: Long?,
  nowEpochMillis: Long,
): String {
  if (evidence.status.contains("CONFLICT", ignoreCase = true)) return "CONFLICTING"
  val policy = cloudEvidenceFieldPolicy(field)
  if (policy == CloudEvidenceField.RUNTIME_ACCOUNT) return "RUNTIME CHECK REQUIRED"
  return if (evidence.isUsableCurrentEvidence(fallbackObservedAtEpochMillis, nowEpochMillis, policy)) {
    "CURRENT"
  } else {
    "STALE OR UNVERIFIED"
  }
}
