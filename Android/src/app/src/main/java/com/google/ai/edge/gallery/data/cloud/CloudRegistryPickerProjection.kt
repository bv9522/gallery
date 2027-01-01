/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.proto.CloudModelRegistryData
import com.google.ai.edge.gallery.proto.CloudResolverChangeManifest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Provenance retained alongside the existing picker DTO. Provider listing, provider API access,
 * Gallery adapter support, and user/account access intentionally remain independent facts.
 */
data class CloudRegistryPickerMetadata(
  val stableRecordId: String,
  /** Canonical ID to prevent evidence copied for one record authorizing another model. */
  val exactModelId: String? = null,
  val confidence: String,
  val reviewStatus: String,
  val catalogListingState: String,
  val providerApiCapabilitiesJson: String,
  val galleryAdapterSupport: String,
  val accountAccess: String,
  val observedAtEpochMillis: Long,
  val fieldEvidence: Map<String, CloudRegistryFieldEvidence>,
  val unresolvedFields: Set<String>,
)

data class CloudRegistryFieldEvidence(
  val status: String,
  val confidence: String,
  val sources: List<String>,
  val note: String,
  /** Field observation time when available; otherwise the containing Registry record time is used. */
  val observedAtEpochMillis: Long? = null,
)

data class CloudPickerFieldChange(
  val fieldPath: String,
  val previousValueJson: String?,
  val currentValueJson: String?,
  val sourceUrl: String,
  val evidenceJson: String,
  val reviewStatus: String,
  val confidence: String,
)

data class CloudPickerManifestEntry(
  val category: String,
  val provider: CloudProvider,
  val exactModelId: String,
  val snapshotId: String,
  val observedAtEpochMillis: Long,
  val changeEventIds: List<String>,
  val discoveryId: String,
  val unresolvedFields: Set<String>,
  val sourceReferences: List<String>,
  val fieldChanges: List<CloudPickerFieldChange>,
)

data class CloudPickerChangeManifest(
  val manifestId: String,
  val runId: String,
  val provider: CloudProvider,
  val createdAtEpochMillis: Long,
  val entries: List<CloudPickerManifestEntry>,
  val dismissedAtEpochMillis: Long,
  val acknowledgedAtEpochMillis: Long,
) {
  val isAcknowledged: Boolean get() = acknowledgedAtEpochMillis > 0L
  val isDismissed: Boolean get() = dismissedAtEpochMillis > 0L
  val isMeaningful: Boolean get() = entries.any { it.category in USER_VISIBLE_CATEGORIES }
  val addedCount: Int get() = entries.count { it.category == "ADDED" }
  val changedCount: Int get() = entries.count { it.category == "CHANGED" }
  val disappearedCount: Int get() = entries.count { it.category == "DISAPPEARED" }
  val reappearedCount: Int get() = entries.count { it.category == "REAPPEARED" }

  companion object {
    val USER_VISIBLE_CATEGORIES = setOf("ADDED", "CHANGED", "DISAPPEARED", "REAPPEARED")
  }
}

/** Dismissal suppresses automatic presentation; explicit reopening is handled separately. */
internal fun CloudPickerChangeManifest.isEligibleForAutomaticPresentation(): Boolean =
  isMeaningful && !isAcknowledged && !isDismissed

internal fun findRefreshManifestForAutomaticPresentation(
  manifests: List<CloudPickerChangeManifest>,
  runId: String,
  provider: CloudProvider,
): CloudPickerChangeManifest? = manifests.firstOrNull {
  it.runId == runId && it.provider == provider && it.isEligibleForAutomaticPresentation()
}

/**
 * Keep an already-open, unacknowledged summary (including one explicitly reopened after dismissal),
 * otherwise discover only a fresh, undismissed manifest. A new ViewModel starts with no active ID.
 */
internal fun selectPickerManifestForLifecycle(
  manifests: List<CloudPickerChangeManifest>,
  activeManifestId: String?,
  eligibleManifestIds: Set<String>,
  explicitlyReopenedManifestId: String? = null,
): CloudPickerChangeManifest? =
  manifests.firstOrNull {
    it.manifestId == activeManifestId && !it.isAcknowledged &&
      (!it.isDismissed || it.manifestId == explicitlyReopenedManifestId)
  } ?: manifests.firstOrNull {
    it.manifestId in eligibleManifestIds && it.isEligibleForAutomaticPresentation()
  }

internal fun selectPickerManifestAfterRefresh(
  manifests: List<CloudPickerChangeManifest>,
  refreshedManifest: CloudPickerChangeManifest?,
  activeManifestId: String?,
  eligibleManifestIds: Set<String>,
  explicitlyReopenedManifestId: String? = null,
): CloudPickerChangeManifest? = refreshedManifest?.takeIf {
  it.isEligibleForAutomaticPresentation()
} ?: selectPickerManifestForLifecycle(
  manifests, activeManifestId, eligibleManifestIds, explicitlyReopenedManifestId,
)

/** Explicit Picker affordance may reopen a dismissed summary, but never an acknowledged one. */
internal fun selectRecentPickerManifestForReopen(
  manifests: List<CloudPickerChangeManifest>,
): CloudPickerChangeManifest? = manifests.firstOrNull { it.isMeaningful && !it.isAcknowledged }

/**
 * Deterministic, provider-aware enrichment for the existing CloudModel catalog.
 *
 * Authority table:
 * - Provider+exact ID, live listing, directly reported name/description/pricing/capability/limits:
 *   live catalog is authoritative and is never replaced.
 * - Curated Registry classification/attribution/series/modalities/capabilities: may fill only
 *   absent/UNKNOWN live fields. Curated attribution/classification does not expire with a catalog
 *   refresh. Time-sensitive capabilities require current evidence or an accepted exact-field
 *   correction with sources. No ID/display-name fuzzy joins are performed.
 * - Listing presence, provider API access, Gallery adapter support, and account access are retained
 *   as separate provenance fields; none is inferred from another.
 * - Unresolved or low-confidence Registry values remain provenance, not Picker claims.
 */
internal object CloudRegistryPickerProjection {
  fun project(
    snapshot: CloudCatalogSnapshot,
    records: List<CloudRegistryRecordInput>,
    nowEpochMillis: Long = System.currentTimeMillis(),
  ): CloudCatalogSnapshot {
    val exactRecords = records.asSequence()
      .filter { it.provider == snapshot.provider }
      .groupBy { it.exactModelId }
      .filterValues { it.size == 1 }
      .mapValues { it.value.single() }
    return snapshot.copy(models = snapshot.models.map { providerModel ->
      val live = providerModel.withCurrentPricingEvidence(snapshot, nowEpochMillis)
      val record = exactRecords[live.id] ?: return@map CloudOperationProjection.project(live)
      if (record.metadata.exactModelId?.let { it != live.id } == true) {
        return@map CloudOperationProjection.project(live)
      }
      val freshEnough = record.observedAtEpochMillis >= snapshot.fetchedAtEpochMillis
      val accepted = record.confidence.equals("HIGH", ignoreCase = true) &&
        record.reviewStatus != "REVIEW_REQUIRED" && freshEnough
      val curated = record.confidence.equals("HIGH", ignoreCase = true) &&
        record.reviewStatus != "REVIEW_REQUIRED"
      fun evidenceIsCurrent(
        evidenceKey: String,
        evidence: CloudRegistryFieldEvidence,
        policy: CloudEvidenceField,
      ): Boolean {
        if (!record.evidenceAllows(evidenceKey)) return false
        val observedAt = evidence.observedAtEpochMillis ?: record.observedAtEpochMillis.takeIf { it > 0L }
        return cloudEvidenceObservationIsFresh(observedAt, nowEpochMillis, policy)
      }
      fun allows(field: String, group: String, groupAllowed: Boolean): Boolean {
        if (field in record.metadata.unresolvedFields || group in record.metadata.unresolvedFields) return false
        val exact = record.metadata.fieldEvidence[field]
        val policy = cloudEvidenceFieldPolicy(field)
        if (exact?.status == "ACCEPTED_CORRECTION") return evidenceIsCurrent(field, exact, policy)
        val evidenceKey = if (exact == null) group else field
        val evidence = record.metadata.fieldEvidence[evidenceKey] ?: return false
        return groupAllowed && evidenceIsCurrent(evidenceKey, evidence, policy)
      }
      fun classification(field: String) = allows(field, "primary_task_and_experiences", curated)
      fun capability(field: String) = allows(field, "modalities_context_api_methods", accepted)
      val inputModalities = live.capabilities.inputModalities.ifEmpty {
        if (capability("input_modalities")) record.inputModalities.toModelModalities() else emptySet()
      }
      val outputModalities = live.capabilities.outputModalities.ifEmpty {
        if (capability("output_modalities")) record.outputModalities.toModelModalities() else emptySet()
      }
      val livePricingKnown = live.pricing.classification != PricingClass.UNKNOWN
      // Registry pricing evidence is evaluated independently of live rates so a live price does
      // not erase a separately documented free tier for the same exact provider/model identity.
      val registryPricing = record.evidenceBackedPricing()?.takeIf {
        record.metadata.fieldEvidence["pricing"]?.isUsableCurrentEvidence(
          record.observedAtEpochMillis,
          nowEpochMillis,
          CloudEvidenceField.PRICING,
        ) == true
      }
      val liveFreeTierEvidence = live.pricing.freeTierEvidence.takeIf {
        it.availability != CloudFreeTierAvailability.UNKNOWN
      }
      val projectedPricing = when {
        registryPricing == null -> live.pricing
        livePricingKnown -> live.pricing.copy(
          freeTierEvidence = liveFreeTierEvidence ?: registryPricing.freeTierEvidence,
          pricingMode = live.pricing.pricingMode ?: registryPricing.pricingMode,
          currencyCode = live.pricing.currencyCode ?: registryPricing.currencyCode,
          otherRatesJson = live.pricing.otherRatesJson ?: registryPricing.otherRatesJson,
          effectiveFrom = live.pricing.effectiveFrom ?: registryPricing.effectiveFrom,
          effectiveUntil = live.pricing.effectiveUntil ?: registryPricing.effectiveUntil,
          evidenceConfidence = live.pricing.evidenceConfidence ?: registryPricing.evidenceConfidence,
          requiresFundedAccount = live.pricing.requiresFundedAccount
            ?: registryPricing.requiresFundedAccount,
        )
        else -> registryPricing.copy(
          freeTierEvidence = liveFreeTierEvidence ?: registryPricing.freeTierEvidence,
          pricingMode = registryPricing.pricingMode ?: live.pricing.pricingMode,
          currencyCode = registryPricing.currencyCode ?: live.pricing.currencyCode,
          otherRatesJson = registryPricing.otherRatesJson ?: live.pricing.otherRatesJson,
          effectiveFrom = registryPricing.effectiveFrom ?: live.pricing.effectiveFrom,
          effectiveUntil = registryPricing.effectiveUntil ?: live.pricing.effectiveUntil,
          evidenceConfidence = registryPricing.evidenceConfidence ?: live.pricing.evidenceConfidence,
          requiresFundedAccount = registryPricing.requiresFundedAccount
            ?: live.pricing.requiresFundedAccount,
        )
      }
      val projectedPricingSource = when {
        livePricingKnown -> live.pricingEvidenceSource.takeUnless { it == CloudPricingEvidenceSource.NONE }
          ?: CloudPricingEvidenceSource.PROVIDER_CATALOG
        registryPricing != null -> CloudPricingEvidenceSource.REGISTRY
        else -> live.pricingEvidenceSource
      }
      val projectedPricingObservedAt = when {
        livePricingKnown -> live.pricingEvidenceObservedAtEpochMillis().let { observedAt ->
          if (projectedPricingSource == CloudPricingEvidenceSource.REGISTRY) observedAt
          else observedAt ?: live.providerCatalogObservedAtEpochMillis
        }
        registryPricing != null -> registryPricing.observedAtEpochMillis
        else -> if (projectedPricingSource == CloudPricingEvidenceSource.REGISTRY) {
          live.pricingEvidenceObservedAtEpochMillis()
        } else {
          live.pricingObservedAtEpochMillis ?: live.providerCatalogObservedAtEpochMillis
        }
      }
      val enriched = live.copy(
        providerAttribution = live.providerAttribution ?: record.developerAttribution.takeIf {
          allows("developer_attribution", "developer", curated) && it.isNotBlank()
        },
        family = live.family ?: record.family.takeIf { classification("family") && it.isNotBlank() },
        modelSeries = live.modelSeries ?: record.modelSeries.takeIf { classification("model_series") && it.isNotBlank() },
        modelType = live.modelType.takeUnless { it == CloudModelType.UNKNOWN }
          ?: record.modelType.toCloudModelType(inputModalities, outputModalities)
            .takeIf { classification("model_type") }
          ?: CloudModelType.UNKNOWN,
        pricing = projectedPricing,
        pricingEvidenceSource = projectedPricingSource,
        pricingObservedAtEpochMillis = projectedPricingObservedAt,
        availabilityObservedAtEpochMillis = live.availabilityObservedAtEpochMillis
          ?: live.providerCatalogObservedAtEpochMillis
          ?: snapshot.fetchedAtEpochMillis.takeIf { it > 0L },
        capabilities = live.capabilities.copy(
          inputModalities = inputModalities,
          outputModalities = outputModalities,
          contextWindowTokens = live.capabilities.contextWindowTokens ?: record.contextWindowTokens.takeIf { capability("context_window_tokens") },
          maxOutputTokens = live.capabilities.maxOutputTokens ?: record.maximumOutputTokens.takeIf { capability("maximum_output_tokens") },
          streaming = live.capabilities.streaming.takeUnless { it == CapabilitySupport.UNKNOWN }
            ?: record.streamingSupport.toCapabilitySupport().takeIf { capability("streaming_support") }
            ?: CapabilitySupport.UNKNOWN,
          functionCalling = live.capabilities.functionCalling.takeUnless { it == CapabilitySupport.UNKNOWN }
            ?: record.functionCallingSupport.toCapabilitySupport().takeIf { capability("function_calling_support") }
            ?: CapabilitySupport.UNKNOWN,
          structuredOutput = live.capabilities.structuredOutput.takeUnless { it == CapabilitySupport.UNKNOWN }
            ?: record.structuredOutputSupport.toCapabilitySupport().takeIf { capability("structured_output_support") }
            ?: CapabilitySupport.UNKNOWN,
        ),
        registryMetadata = record.metadata,
      )
      CloudOperationProjection.project(enriched)
    })
  }
}

/**
 * Pricing from a cached/provider snapshot is usable only while its own evidence timestamp is
 * current. Preserve raw rates and provenance for inspection, but stale or undated classifications
 * become UNKNOWN and stale free-tier claims become UNKNOWN rather than remaining Free.
 */
private fun CloudModel.withCurrentPricingEvidence(
  snapshot: CloudCatalogSnapshot,
  nowEpochMillis: Long,
): CloudModel {
  val pricingObservedAt = pricingObservedAtEpochMillis
    ?: pricing.observedAtEpochMillis
    ?: providerCatalogObservedAtEpochMillis
    ?: snapshot.fetchedAtEpochMillis.takeIf { it > 0L }
  val pricingIsFresh = cloudEvidenceObservationIsFresh(
    pricingObservedAt,
    nowEpochMillis,
    CloudEvidenceField.PRICING,
  )
  val freeTier = pricing.freeTierEvidence
  val freeTierObservedAt = freeTier.observedAtEpochMillis ?: pricingObservedAt
  val freeTierIsFresh = cloudEvidenceObservationIsFresh(
    freeTierObservedAt,
    nowEpochMillis,
    CloudEvidenceField.PRICING,
  )
  val currentFreeTier = if (
    freeTier.availability != CloudFreeTierAvailability.UNKNOWN && !freeTierIsFresh
  ) {
    CloudFreeTierEvidence()
  } else {
    freeTier
  }
  val currentClassification = if (
    pricing.classification != PricingClass.UNKNOWN && !pricingIsFresh
  ) {
    PricingClass.UNKNOWN
  } else {
    pricing.classification
  }
  if (currentClassification == pricing.classification && currentFreeTier == freeTier) return this
  return copy(pricing = pricing.copy(
    classification = currentClassification,
    freeTierEvidence = currentFreeTier,
    notes = if (currentClassification == PricingClass.UNKNOWN &&
      pricing.classification != PricingClass.UNKNOWN
    ) {
      listOfNotNull(
        pricing.notes,
        "Published pricing evidence is stale or has no trustworthy observation timestamp.",
      ).joinToString(" ")
    } else {
      pricing.notes
    },
  ))
}

/** Minimal pure input makes projection precedence testable without Proto DataStore or Hilt. */
internal data class CloudRegistryRecordInput(
  val provider: CloudProvider,
  val exactModelId: String,
  val developerAttribution: String,
  val family: String,
  val modelSeries: String,
  val modelType: String,
  val inputModalities: List<String>,
  val outputModalities: List<String>,
  val contextWindowTokens: Long?,
  val maximumOutputTokens: Long?,
  val streamingSupport: String,
  val functionCallingSupport: String,
  val structuredOutputSupport: String,
  /** Exact-model pricing details retained by the Registry seed, including non-token units. */
  val pricingJson: String = "{}",
  val confidence: String,
  val reviewStatus: String,
  val observedAtEpochMillis: Long,
  val metadata: CloudRegistryPickerMetadata,
)

internal fun cloudRegistryProjectionInputs(state: CloudModelRegistryData): List<CloudRegistryRecordInput> {
  val presence = state.resolverModelPresenceList.associateBy { it.provider to it.exactModelId }
  val history = state.historyList.groupBy { Triple(it.provider, it.exactModelId, it.stableRecordId) }
  return state.recordsList.map { record ->
    val key = record.provider to record.exactModelId
    val currentPresence = presence[key]
    val observedAt = record.catalogCapturedAtEpochMillis
    val fieldEvidence = parseFieldEvidence(record.fieldEvidenceJson)
    val unresolved = buildSet {
      if (record.ambiguityReviewNote.isNotBlank()) add("review")
      fieldEvidence.filterValues {
        it.status.contains("UNRESOLVED", true) || it.status.contains("UNKNOWN", true) ||
          it.status.contains("NOT_REPORTED", true) || it.status.contains("NOT_FOUND", true) ||
          it.status.contains("NOT_TESTED", true) || it.confidence.equals("LOW", true)
      }.keys.forEach(::add)
    }
    val corrections = history[Triple(record.provider, record.exactModelId, record.stableRecordId)]
      .orEmpty().associateBy { it.fieldPath }.mapValues { (_, event) ->
        val sources = runCatching { Json.parseToJsonElement(event.sourceReferencesJson) as JsonArray }
          .getOrNull()?.mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content }
          .orEmpty().filter(String::isNotBlank)
        CloudRegistryFieldEvidence(
          if (sources.isNotEmpty()) "ACCEPTED_CORRECTION" else "UNRESOLVED_CORRECTION",
          if (sources.isNotEmpty()) "HIGH" else "UNKNOWN",
          sources,
          event.reason,
        )
      }
    val references = record.researchEvidenceUrlsJson
    val metadata = CloudRegistryPickerMetadata(
      stableRecordId = record.stableRecordId,
      exactModelId = record.exactModelId,
      confidence = record.confidence,
      reviewStatus = record.reviewStatus,
      catalogListingState = currentPresence?.status ?: record.catalogListingState,
      providerApiCapabilitiesJson = record.apiSurfacesJson,
      galleryAdapterSupport = record.galleryAdapterCompatibility,
      accountAccess = record.apiAccessState,
      observedAtEpochMillis = observedAt,
      fieldEvidence = fieldEvidence,
      unresolvedFields = unresolved + runCatching {
        (Json.parseToJsonElement(references) as JsonArray).mapNotNull { (it as? JsonPrimitive)?.content }
          .filter { it.startsWith("UNRESOLVED:") || it.startsWith("UNKNOWN:") || it.startsWith("NOT_REPORTED:") }
          .map { it.substringAfter(':') }
      }.getOrDefault(emptyList()),
    )
    CloudRegistryRecordInput(
      provider = CloudProvider.valueOf(record.provider),
      exactModelId = record.exactModelId,
      developerAttribution = record.developerAttribution,
      family = record.family,
      modelSeries = record.modelSeries,
      modelType = record.modelType,
      inputModalities = record.inputModalitiesList,
      outputModalities = record.outputModalitiesList,
      contextWindowTokens = if (record.hasContextWindowTokens()) record.contextWindowTokens else null,
      maximumOutputTokens = if (record.hasMaximumOutputTokens()) record.maximumOutputTokens else null,
      streamingSupport = record.streamingSupport,
      functionCallingSupport = record.functionCallingSupport,
      structuredOutputSupport = record.structuredOutputSupport,
      pricingJson = record.pricingJson,
      confidence = record.confidence,
      reviewStatus = record.reviewStatus,
      observedAtEpochMillis = observedAt,
      metadata = metadata.copy(
        // Keep all exact evidence references, including unresolved/low-confidence evidence.
        fieldEvidence = fieldEvidence + corrections + ("__registry_sources" to CloudRegistryFieldEvidence(
          status = "PRESERVED",
          confidence = record.confidence,
          sources = runCatching { Json.parseToJsonElement(references) as JsonArray }
            .getOrNull()?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
          note = record.ambiguityReviewNote,
        )),
      ),
    )
  }
}


/**
 * Only exact, high-confidence first-party Gemini pricing evidence may enrich the live model.
 * Published rates and documented free-tier availability are projected independently. Positive
 * paid rates remain Paid even when a separate free tier is documented; account entitlement and
 * spending consent are resolved by later policy layers.
 */
private fun CloudRegistryRecordInput.evidenceBackedPricing(): CloudModelPricing? {
  if (provider != CloudProvider.GEMINI_DEVELOPER || !evidenceAllows("pricing")) return null
  val details = runCatching { Json.parseToJsonElement(pricingJson) as? JsonObject }.getOrNull()
    ?: return null
  val input = details.decimalOrNull("input_usd_per_1m_tokens")
  val output = details.decimalOrNull("output_usd_per_1m_tokens")
  val otherRates = details["other_rates"] as? JsonObject
  val declaredClassification = details.stringOrNull("classification")
  val freeTier = details.stringOrNull("free_tier")
  val freeTierAvailability = when {
    freeTier.equals("FREE_TIER_AVAILABLE", ignoreCase = true) ->
      CloudFreeTierAvailability.AVAILABLE
    freeTier.equals("PAID_TIER_ONLY", ignoreCase = true) ->
      CloudFreeTierAvailability.NOT_AVAILABLE
    else -> CloudFreeTierAvailability.UNKNOWN
  }
  val hasPositivePublishedRate = listOfNotNull(input, output).any { it > 0.0 } ||
    otherRates?.values?.any { it.hasPositiveNumericValue() } == true
  val declaredFreeConflictsWithPaidRate =
    declaredClassification.equals("FREE", ignoreCase = true) && hasPositivePublishedRate
  val classification = when {
    declaredFreeConflictsWithPaidRate -> PricingClass.UNKNOWN
    declaredClassification.equals("FREE", ignoreCase = true) -> PricingClass.FREE
    declaredClassification.equals("PAID", ignoreCase = true) -> PricingClass.PAID
    declaredClassification.equals("UNKNOWN", ignoreCase = true) -> PricingClass.UNKNOWN
    hasPositivePublishedRate -> PricingClass.PAID
    else -> PricingClass.UNKNOWN
  }
  // A record containing only a documented free-tier fact is still useful evidence. Conversely,
  // zero/missing rates never manufacture a free-tier claim or a FREE published-price class.
  if (classification == PricingClass.UNKNOWN &&
    freeTierAvailability == CloudFreeTierAvailability.UNKNOWN &&
    input == null && output == null && otherRates.isNullOrEmpty()) return null
  val evidence = metadata.fieldEvidence.getValue("pricing")
  val observedAt = evidence.observedAtEpochMillis ?: observedAtEpochMillis.takeIf { it > 0L }
  val sourceUrl = evidence.sources.firstOrNull()
  val freeTierQualification = details.stringOrNull("free_tier_qualification")
    ?: details.stringOrNull("free_tier_notes")
  val notes = buildList {
    details.stringOrNull("notes")?.takeIf(String::isNotBlank)?.let(::add)
    if (declaredFreeConflictsWithPaidRate) {
      add("Conflicting evidence: the source labels pricing FREE while also declaring positive rates; classification remains UNKNOWN pending review.")
    }
    if (!otherRates.isNullOrEmpty()) add("Additional published rate units: ${otherRates}")
    if (freeTierAvailability == CloudFreeTierAvailability.AVAILABLE) {
      add("A free tier is documented; account/project eligibility must be verified separately.")
    } else if (freeTierAvailability == CloudFreeTierAvailability.NOT_AVAILABLE) {
      add("The reviewed pricing evidence lists paid-tier pricing only.")
    }
    freeTierQualification?.takeIf(String::isNotBlank)?.let(::add)
  }.joinToString(" ").ifBlank { null }
  return CloudModelPricing(
    classification = classification,
    observedAtEpochMillis = observedAt,
    inputUsdPerMillionTokens = input,
    outputUsdPerMillionTokens = output,
    notes = notes,
    sourceUrl = sourceUrl,
    requiresFundedAccount = details.booleanOrNull("requires_funded_account"),
    freeTierEvidence = CloudFreeTierEvidence(
      availability = freeTierAvailability,
      qualification = freeTierQualification,
      sourceUrl = sourceUrl,
      observedAtEpochMillis = observedAt,
      confidence = evidence.confidence,
    ),
    pricingMode = details.stringOrNull("pricing_mode") ?: when {
      !otherRates.isNullOrEmpty() -> "MULTI_UNIT"
      input != null || output != null -> "PER_TOKEN"
      else -> null
    },
    currencyCode = details.stringOrNull("currency") ?: "USD",
    otherRatesJson = otherRates?.toString(),
    effectiveFrom = details.stringOrNull("effective_from"),
    effectiveUntil = details.stringOrNull("effective_until"),
    evidenceConfidence = evidence.confidence,
    sourceDetailsJson = pricingJson,
  )
}

private fun kotlinx.serialization.json.JsonElement.hasPositiveNumericValue(): Boolean = when (this) {
  is JsonPrimitive -> content.toDoubleOrNull()?.let { it.isFinite() && it > 0.0 } == true
  is JsonObject -> values.any { it.hasPositiveNumericValue() }
  is JsonArray -> any { it.hasPositiveNumericValue() }
  else -> false
}

private fun JsonObject.stringOrNull(name: String): String? =
  (this[name] as? JsonPrimitive)?.content?.takeIf(String::isNotBlank)

private fun JsonObject.booleanOrNull(name: String): Boolean? =
  (this[name] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()

private fun JsonObject.decimalOrNull(name: String): Double? =
  (this[name] as? JsonPrimitive)?.content?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }

private fun CloudRegistryRecordInput.evidenceAllows(field: String): Boolean {
  val evidence = metadata.fieldEvidence[field] ?: return false
  if (!evidence.confidence.equals("HIGH", ignoreCase = true) || evidence.status.isBlank() ||
    evidence.status.contains("CONFLICT", ignoreCase = true) ||
    listOf("UNRESOLVED", "UNKNOWN", "NOT_REPORTED", "NOT_FOUND", "NOT_TESTED", "NOT_REFRESHED", "SNAPSHOT_LISTED_ONLY", "EXISTING_AUDIT_BASELINE", "STALE", "SUPERSEDED")
      .any { evidence.status.contains(it, ignoreCase = true) }
  ) return false
  // Status and confidence only; projection and discovery each enforce their own field freshness
  // policy before an evidence-backed claim can be populated or used.
  return true
}

private fun parseFieldEvidence(raw: String): Map<String, CloudRegistryFieldEvidence> = runCatching {
  val array = Json.parseToJsonElement(raw) as? JsonArray ?: return@runCatching emptyMap()
  array.mapNotNull { element ->
    val obj = element as? JsonObject ?: return@mapNotNull null
    val field = (obj["field"] as? JsonPrimitive)?.content ?: return@mapNotNull null
    val sources = (obj["sources"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
    field to CloudRegistryFieldEvidence(
      status = (obj["status"] as? JsonPrimitive)?.content.orEmpty(),
      confidence = (obj["confidence"] as? JsonPrimitive)?.content.orEmpty(),
      sources = sources,
      note = (obj["note"] as? JsonPrimitive)?.content.orEmpty(),
      observedAtEpochMillis = (obj["observedAtEpochMillis"] as? JsonPrimitive)?.content?.toLongOrNull()
        ?.takeIf { it > 0L },
    )
  }.toMap()
}.getOrDefault(emptyMap())

internal fun String.toCloudModelType(
  input: Set<ModelModality> = emptySet(),
  output: Set<ModelModality> = emptySet(),
) = when (uppercase().trim()) {
  "TEXT", "TEXT_ONLY" -> CloudModelType.TEXT
  "CONVERSATIONAL_GENERAL" -> cloudModelTypeFromModalities(input, output)
  "MULTIMODAL", "CONVERSATIONAL_MULTIMODAL" -> CloudModelType.MULTIMODAL
  "IMAGE", "IMAGE_GENERATION", "IMAGE_PROCESSING" -> CloudModelType.IMAGE
  "AUDIO", "AUDIO/MUSIC", "AUDIO_MUSIC", "AUDIO_GENERATION", "MUSIC_GENERATION" -> CloudModelType.AUDIO
  "VIDEO", "VIDEO_GENERATION" -> CloudModelType.VIDEO
  "EMBEDDING", "EMBEDDINGS" -> CloudModelType.EMBEDDING
  "SPECIALIZED", "OTHER_SPECIALIZED", "TASK_SPECIFIC", "TASK_ORIENTED" -> CloudModelType.SPECIALIZED
  else -> CloudModelType.UNKNOWN
}

private fun List<String>.toModelModalities() = mapNotNull { value ->
  runCatching { ModelModality.valueOf(value.uppercase()) }.getOrNull()
}.toSet()

private fun String.toCapabilitySupport() = when (uppercase()) {
  "YES", "SUPPORTED" -> CapabilitySupport.SUPPORTED
  "NO", "UNSUPPORTED" -> CapabilitySupport.UNSUPPORTED
  else -> CapabilitySupport.UNKNOWN
}

internal fun CloudResolverChangeManifest.toPickerManifest(
  changesById: Map<String, com.google.ai.edge.gallery.proto.CloudResolverChange>,
): CloudPickerChangeManifest = CloudPickerChangeManifest(
  manifestId = manifestId,
  runId = runId,
  provider = CloudProvider.valueOf(provider),
  createdAtEpochMillis = createdAtEpochMillis,
  entries = modelChangesList.mapNotNull { entry ->
    val provider = runCatching { CloudProvider.valueOf(entry.provider) }.getOrNull() ?: return@mapNotNull null
    CloudPickerManifestEntry(
      category = entry.category,
      provider = provider,
      exactModelId = entry.exactModelId,
      snapshotId = entry.snapshotId,
      observedAtEpochMillis = entry.observedAtEpochMillis,
      changeEventIds = entry.changeEventIdsList,
      discoveryId = entry.discoveryId,
      unresolvedFields = runCatching { (Json.parseToJsonElement(entry.unresolvedFieldsJson) as JsonArray).mapNotNull { (it as? JsonPrimitive)?.content }.toSet() }.getOrDefault(emptySet()),
      sourceReferences = runCatching { (Json.parseToJsonElement(entry.sourceReferencesJson) as JsonArray).mapNotNull { (it as? JsonPrimitive)?.content } }.getOrDefault(emptyList()),
      fieldChanges = entry.changeEventIdsList.mapNotNull { eventId -> changesById[eventId] }.map { change ->
        CloudPickerFieldChange(
          fieldPath = change.fieldPath,
          previousValueJson = change.previousValueJson.takeIf { change.previousValuePresent },
          currentValueJson = change.observedValueJson.takeIf { change.observedValuePresent },
          sourceUrl = change.sourceUrl,
          evidenceJson = change.evidenceJson,
          reviewStatus = change.reviewStatus,
          confidence = change.confidence,
        )
      },
    )
  },
  dismissedAtEpochMillis = dismissedAtEpochMillis,
  acknowledgedAtEpochMillis = acknowledgedAtEpochMillis,
)
