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

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudFieldEvidenceFreshnessTest {
  private val now = 1_800_000_000_000L
  private val day = 24L * 60L * 60L * 1_000L

  @Test
  fun freshnessWindowsAreFieldSpecificAndFailClosedForInvalidObservations() {
    assertTrue(cloudEvidenceObservationIsFresh(now - 100L * day, now, CloudEvidenceField.IDENTITY_AND_DOCUMENTATION))
    assertTrue(cloudEvidenceObservationIsFresh(now - 6L * day, now, CloudEvidenceField.PROVIDER_ENDPOINT))
    assertFalse(cloudEvidenceObservationIsFresh(now - 8L * day, now, CloudEvidenceField.PROVIDER_ENDPOINT))
    assertTrue(cloudEvidenceObservationIsFresh(now - 6L * day, now, CloudEvidenceField.LIFECYCLE))
    assertFalse(cloudEvidenceObservationIsFresh(now - 8L * day, now, CloudEvidenceField.LIFECYCLE))
    assertTrue(cloudEvidenceObservationIsFresh(now - 29L * day, now, CloudEvidenceField.PRICING))
    assertFalse(cloudEvidenceObservationIsFresh(now - 31L * day, now, CloudEvidenceField.PRICING))
    assertTrue(cloudEvidenceObservationIsFresh(now, now, CloudEvidenceField.RUNTIME_ACCOUNT))
    assertFalse(cloudEvidenceObservationIsFresh(now - 1L, now, CloudEvidenceField.RUNTIME_ACCOUNT))

    listOf(null, 0L, -1L, now + 1L, now + 5L * 60L * 1_000L, now + 5L * 60L * 1_000L + 1L).forEach { invalid ->
      assertFalse(cloudEvidenceObservationIsFresh(invalid, now, CloudEvidenceField.PRICING))
    }

    assertEquals(CloudEvidenceField.IDENTITY_AND_DOCUMENTATION, cloudEvidenceFieldPolicy("family"))
    assertEquals(CloudEvidenceField.IDENTITY_AND_DOCUMENTATION, cloudEvidenceFieldPolicy("input_modalities"))
    assertEquals(CloudEvidenceField.PRICING, cloudEvidenceFieldPolicy("pricing"))
    assertEquals(CloudEvidenceField.LIFECYCLE, cloudEvidenceFieldPolicy("availability"))
    assertEquals(CloudEvidenceField.PROVIDER_ENDPOINT, cloudEvidenceFieldPolicy("supported_parameters_and_endpoints"))
    assertEquals(CloudEvidenceField.RUNTIME_ACCOUNT, cloudEvidenceFieldPolicy("account_access"))
  }

  @Test
  fun providerCatalogNormalizationAttachesRetrievalObservationToPriceAndLifecycle() {
    val retrievedAt = now
    val rawModel = """
      {
        "id": "vendor/test-model",
        "name": "Test Model",
        "pricing": {"prompt": "0.000001", "completion": "0.000002"},
        "architecture": {"input_modalities": ["text"], "output_modalities": ["text"]},
        "supported_parameters": ["max_tokens"],
        "context_length": 8000,
        "top_provider": {"max_completion_tokens": 1000}
      }
    """.trimIndent()
    val fetched = CloudCatalogFetchResult(
      provider = CloudProvider.OPENROUTER,
      sourceUrl = "https://openrouter.ai/api/v1/models",
      retrievedAtEpochMillis = retrievedAt,
      rawResponsePages = listOf("{}"),
      observations = listOf(
        CloudCatalogObservation(
          provider = CloudProvider.OPENROUTER,
          exactModelId = "vendor/test-model",
          sourceUrl = "https://openrouter.ai/api/v1/models",
          rawModelJson = rawModel,
          fields = JsonObject(emptyMap()),
        ),
      ),
      isComplete = true,
    )

    val model = fetched.toPickerCatalog().models.single()
    assertEquals(retrievedAt, model.providerCatalogObservedAtEpochMillis)
    assertEquals(retrievedAt, model.pricingObservedAtEpochMillis)
    assertEquals(CloudPricingEvidenceSource.PROVIDER_CATALOG, model.pricingEvidenceSource)
    assertEquals(retrievedAt, model.pricing.observedAtEpochMillis)
    assertEquals(retrievedAt, model.availabilityObservedAtEpochMillis)

    // Pricing remains current at 8 days while provider-catalog lifecycle is already stale.
    val afterEightDays = model.currentAt(retrievedAt + 8L * day)
    assertEquals(PricingClass.PAID, afterEightDays.pricing.classification)
    assertEquals(CloudModelAvailability.UNKNOWN, afterEightDays.availability)
    assertTrue(afterEightDays.availabilityNotes.orEmpty().contains("missing, stale, future-dated, or conflicting"))

    // After 30 days pricing also degrades to UNKNOWN and never becomes Free.
    val afterThirtyOneDays = model.currentAt(retrievedAt + 31L * day)
    assertEquals(PricingClass.UNKNOWN, afterThirtyOneDays.pricing.classification)
    assertNotEquals(PricingClass.FREE, afterThirtyOneDays.pricing.classification)
    assertEquals(null, afterThirtyOneDays.pricing.inputUsdPerMillionTokens)
    assertEquals(null, afterThirtyOneDays.pricing.outputUsdPerMillionTokens)
  }

  @Test
  fun explicitOpenRouterFreeVariantGetsIndependentCatalogTimestamp() {
    val rawModel = """
      {
        "id": "vendor/free-model:free",
        "name": "Free Model",
        "pricing": {"prompt": "0", "completion": "0"},
        "architecture": {"input_modalities": ["text"], "output_modalities": ["text"]}
      }
    """.trimIndent()
    val fetched = CloudCatalogFetchResult(
      provider = CloudProvider.OPENROUTER,
      sourceUrl = "https://openrouter.ai/api/v1/models",
      retrievedAtEpochMillis = now,
      rawResponsePages = listOf("{}"),
      observations = listOf(
        CloudCatalogObservation(
          provider = CloudProvider.OPENROUTER,
          exactModelId = "vendor/free-model:free",
          sourceUrl = "https://openrouter.ai/api/v1/models",
          rawModelJson = rawModel,
          fields = JsonObject(emptyMap()),
        ),
      ),
      isComplete = true,
    )

    val model = fetched.toPickerCatalog().models.single()
    assertEquals(PricingClass.FREE, model.pricing.classification)
    assertEquals(CloudFreeTierAvailability.AVAILABLE, model.pricing.freeTierEvidence.availability)
    assertEquals(now, model.pricing.freeTierEvidence.observedAtEpochMillis)

    val stale = model.currentAt(now + 31L * day)
    assertEquals(PricingClass.UNKNOWN, stale.pricing.classification)
    assertEquals(CloudFreeTierAvailability.UNKNOWN, stale.pricing.freeTierEvidence.availability)
  }

  @Test
  fun missingFutureDatedAndInvalidCatalogEvidenceDoesNotEstablishCurrentClaims() {
    val base = CloudModel(
      provider = CloudProvider.OPENROUTER,
      id = "vendor/model",
      displayName = "Test Model",
      providerCatalogObservedAtEpochMillis = now,
      pricing = CloudModelPricing(PricingClass.FREE, observedAtEpochMillis = now),
      pricingObservedAtEpochMillis = now,
      availability = CloudModelAvailability.AVAILABLE,
      availabilityObservedAtEpochMillis = now,
    )

    val missing = base.copy(
      pricingObservedAtEpochMillis = null,
      pricing = base.pricing.copy(observedAtEpochMillis = null),
      availabilityObservedAtEpochMillis = null,
    )
    assertEquals(PricingClass.UNKNOWN, missing.currentAt(now).pricing.classification)
    assertEquals(CloudModelAvailability.UNKNOWN, missing.currentAt(now).availability)
    assertEquals(CloudModelAvailability.UNKNOWN, missing.currentAt(now, catalogObservedAtEpochMillis = null).availability)

    val future = base.copy(
      pricingObservedAtEpochMillis = now + 6L * 60L * 1_000L,
      pricing = base.pricing.copy(observedAtEpochMillis = now + 6L * 60L * 1_000L),
      availabilityObservedAtEpochMillis = now + 6L * 60L * 1_000L,
    )
    assertEquals(PricingClass.UNKNOWN, future.currentAt(now).pricing.classification)
    assertEquals(CloudModelAvailability.UNKNOWN, future.currentAt(now).availability)

    val invalid = base.copy(
      pricingObservedAtEpochMillis = 0L,
      pricing = base.pricing.copy(observedAtEpochMillis = 0L),
      availabilityObservedAtEpochMillis = -1L,
    )
    assertEquals(PricingClass.UNKNOWN, invalid.currentAt(now).pricing.classification)
    assertEquals(CloudModelAvailability.UNKNOWN, invalid.currentAt(now).availability)

    val catalogFallback = base.copy(
      pricingObservedAtEpochMillis = null,
      pricing = base.pricing.copy(observedAtEpochMillis = null),
      availabilityObservedAtEpochMillis = null,
    )
    assertEquals(PricingClass.FREE, catalogFallback.currentAt(now, now).pricing.classification)
    assertEquals(CloudModelAvailability.AVAILABLE, catalogFallback.currentAt(now, now).availability)
  }

  @Test
  fun stalePublishedPricingClearsNormalizedAuxiliaryRatesButRetainsSourceProvenance() {
    val source = """{"prompt":"0","completion":"0","internal_reasoning":"0"}"""
    val stale = CloudModelPricing(
      classification = PricingClass.FREE,
      observedAtEpochMillis = now - 31L * day,
      otherRatesJson = """{"internal_reasoning":"0"}""",
      sourceDetailsJson = source,
      pricingMode = "MULTI_UNIT",
      evidenceConfidence = "HIGH",
    ).currentAt(now)

    assertEquals(PricingClass.UNKNOWN, stale.classification)
    assertNull(stale.otherRatesJson)
    assertNull(stale.pricingMode)
    assertNull(stale.evidenceConfidence)
    assertEquals(source, stale.sourceDetailsJson)

    val unknownClassification = CloudModelPricing(
      classification = PricingClass.UNKNOWN,
      observedAtEpochMillis = now - 31L * day,
      otherRatesJson = """{"internal_reasoning":"0"}""",
      sourceDetailsJson = source,
    ).currentAt(now)
    assertEquals(PricingClass.UNKNOWN, unknownClassification.classification)
    assertNull(unknownClassification.otherRatesJson)
    assertEquals(source, unknownClassification.sourceDetailsJson)
  }

  @Test
  fun documentedFreeTierEvidenceAgesIndependentlyFromPublishedRates() {
    val staleFreeTier = CloudModelPricing(
      classification = PricingClass.PAID,
      inputUsdPerMillionTokens = 1.0,
      observedAtEpochMillis = now,
      freeTierEvidence = CloudFreeTierEvidence(
        availability = CloudFreeTierAvailability.AVAILABLE,
        sourceUrl = "https://example.test/free-tier",
        observedAtEpochMillis = now - 31L * day,
        confidence = "HIGH",
      ),
    ).currentAt(now)
    assertEquals(PricingClass.PAID, staleFreeTier.classification)
    assertEquals(CloudFreeTierAvailability.UNKNOWN, staleFreeTier.freeTierEvidence.availability)
    assertTrue(staleFreeTier.notes.orEmpty().contains("free-tier evidence is stale", ignoreCase = true))

    val freshFreeTier = CloudModelPricing(
      classification = PricingClass.PAID,
      inputUsdPerMillionTokens = 1.0,
      observedAtEpochMillis = now - 31L * day,
      freeTierEvidence = CloudFreeTierEvidence(
        availability = CloudFreeTierAvailability.AVAILABLE,
        sourceUrl = "https://example.test/free-tier",
        observedAtEpochMillis = now,
        confidence = "HIGH",
      ),
    ).currentAt(now)
    assertEquals(PricingClass.UNKNOWN, freshFreeTier.classification)
    assertEquals(CloudFreeTierAvailability.AVAILABLE, freshFreeTier.freeTierEvidence.availability)

    val undatedFreeTier = CloudModelPricing(
      classification = PricingClass.PAID,
      inputUsdPerMillionTokens = 1.0,
      observedAtEpochMillis = now,
      freeTierEvidence = CloudFreeTierEvidence(
        availability = CloudFreeTierAvailability.AVAILABLE,
        sourceUrl = "https://example.test/free-tier",
      ),
    ).currentAt(now)
    assertEquals(PricingClass.PAID, undatedFreeTier.classification)
    assertEquals(CloudFreeTierAvailability.UNKNOWN, undatedFreeTier.freeTierEvidence.availability)
  }

  @Test
  fun conflictingRegistryPricingAndLifecycleEvidenceDoesNotEstablishCurrentClaims() {
    val metadata = CloudRegistryPickerMetadata(
      stableRecordId = "conflict",
      exactModelId = "vendor/model",
      confidence = "HIGH",
      reviewStatus = "ACCEPTED",
      catalogListingState = "PRESENT",
      providerApiCapabilitiesJson = "{}",
      galleryAdapterSupport = "NOT_TESTED",
      accountAccess = "NOT_TESTED",
      observedAtEpochMillis = now,
      fieldEvidence = mapOf(
        "pricing" to CloudRegistryFieldEvidence("CONFLICTING", "HIGH", emptyList(), "conflict", now),
        "availability" to CloudRegistryFieldEvidence("CONFLICTING", "HIGH", emptyList(), "conflict", now),
      ),
      unresolvedFields = emptySet(),
    )
    val model = CloudModel(
      provider = CloudProvider.OPENROUTER,
      id = "vendor/model",
      displayName = "Test Model",
      pricing = CloudModelPricing(PricingClass.FREE, observedAtEpochMillis = now),
      pricingObservedAtEpochMillis = now,
      availability = CloudModelAvailability.AVAILABLE,
      availabilityObservedAtEpochMillis = now,
      registryMetadata = metadata,
    )

    val current = model.currentAt(now)
    assertEquals(PricingClass.UNKNOWN, current.pricing.classification)
    assertTrue(current.pricing.notes.orEmpty().contains("Conflicting pricing evidence", ignoreCase = true))
    assertEquals(CloudModelAvailability.UNKNOWN, current.availability)
    assertTrue(current.availabilityNotes.orEmpty().contains("Conflicting Registry lifecycle evidence", ignoreCase = true))
  }

  @Test
  fun cachedSnapshotDecodingPreservesObservationTimestampsAndLegacyFallback() {
    val cached = """
      {
        "cacheSchemaVersion": 3,
        "fetchedAtEpochMillis": $now,
        "models": [
          {
            "id": "vendor/model",
            "displayName": "Test Model",
            "providerCatalogObservedAtEpochMillis": $now,
            "pricing": {
              "classification": "PAID",
              "observedAtEpochMillis": $now
            },
            "pricingObservedAtEpochMillis": $now,
            "pricingEvidenceSource": "PROVIDER_CATALOG",
            "availability": "AVAILABLE",
            "availabilityObservedAtEpochMillis": $now,
            "capabilities": {
              "inputModalities": ["TEXT"],
              "outputModalities": ["TEXT"]
            }
          }
        ]
      }
    """.trimIndent()
    val decoded = cached.toCloudCatalogSnapshot(CloudProvider.OPENROUTER).models.single()
    assertEquals(now, decoded.providerCatalogObservedAtEpochMillis)
    assertEquals(now, decoded.pricingObservedAtEpochMillis)
    assertEquals(CloudPricingEvidenceSource.PROVIDER_CATALOG, decoded.pricingEvidenceSource)
    assertEquals(now, decoded.pricing.observedAtEpochMillis)
    assertEquals(now, decoded.availabilityObservedAtEpochMillis)

    val legacy = """
      {
        "cacheSchemaVersion": 2,
        "fetchedAtEpochMillis": $now,
        "models": [
          {
            "id": "vendor/legacy",
            "displayName": "Legacy Model",
            "pricing": {"classification": "FREE"},
            "availability": "AVAILABLE",
            "capabilities": {"inputModalities": ["TEXT"], "outputModalities": ["TEXT"]}
          }
        ]
      }
    """.trimIndent()
    val legacyModel = legacy.toCloudCatalogSnapshot(CloudProvider.OPENROUTER).models.single()
    assertEquals(now, legacyModel.providerCatalogObservedAtEpochMillis)
    assertEquals(now, legacyModel.pricingObservedAtEpochMillis)
    assertEquals(CloudPricingEvidenceSource.PROVIDER_CATALOG, legacyModel.pricingEvidenceSource)
    // No field timestamp exists in legacy data; the snapshot retrieval time is the explicit
    // freshness fallback, and each field still ages under its own policy window.
    assertEquals(PricingClass.FREE, legacyModel.currentAt(now).pricing.classification)
    assertEquals(CloudModelAvailability.AVAILABLE, legacyModel.currentAt(now).availability)
    assertEquals(PricingClass.UNKNOWN, legacyModel.currentAt(now + 31L * day).pricing.classification)
    assertEquals(CloudModelAvailability.UNKNOWN, legacyModel.currentAt(now + 8L * day).availability)
  }

  @Test
  fun projectedRegistryPricingCacheRoundTripPreservesSourceAndTimestampAndMigratesOldData() {
    val registryObservedAt = now - 29L * day
    val metadata = CloudRegistryPickerMetadata(
      stableRecordId = "registry-cache",
      exactModelId = "models/exact-id",
      confidence = "HIGH",
      reviewStatus = "ACCEPTED",
      catalogListingState = "PRESENT",
      providerApiCapabilitiesJson = "{}",
      galleryAdapterSupport = "NOT_TESTED",
      accountAccess = "NOT_TESTED",
      observedAtEpochMillis = registryObservedAt,
      fieldEvidence = mapOf(
        "pricing" to CloudRegistryFieldEvidence(
          "FIRST_PARTY_PRICE_EXACT_ID", "HIGH", listOf("https://example.test/pricing"), "registry", registryObservedAt,
        ),
      ),
      unresolvedFields = emptySet(),
    )
    val projected = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "models/exact-id",
      displayName = "Registry priced",
      providerCatalogObservedAtEpochMillis = now,
      pricing = CloudModelPricing(PricingClass.FREE, observedAtEpochMillis = registryObservedAt),
      pricingObservedAtEpochMillis = registryObservedAt,
      pricingEvidenceSource = CloudPricingEvidenceSource.REGISTRY,
      availability = CloudModelAvailability.AVAILABLE,
      availabilityObservedAtEpochMillis = now,
      registryMetadata = metadata,
    )
    val encoded = CloudCatalogSnapshot(CloudProvider.GEMINI_DEVELOPER, listOf(projected), now).toCacheJson()
    val decoded = encoded.toCloudCatalogSnapshot(CloudProvider.GEMINI_DEVELOPER).models.single()

    assertEquals(CloudPricingEvidenceSource.REGISTRY, decoded.pricingEvidenceSource)
    assertEquals(registryObservedAt, decoded.pricingObservedAtEpochMillis)
    assertEquals(registryObservedAt, decoded.pricing.observedAtEpochMillis)
    assertEquals(now, decoded.providerCatalogObservedAtEpochMillis)
    assertEquals(PricingClass.FREE, decoded.currentAt(now).pricing.classification)
    val afterThirtyOneDays = decoded.currentAt(now + 2L * day)
    assertEquals(PricingClass.UNKNOWN, afterThirtyOneDays.pricing.classification)
    assertNotEquals(PricingClass.FREE, afterThirtyOneDays.pricing.classification)

    // Schema 3 data written before this fix could carry a newer provider timestamp beside older
    // Registry pricing. Decoding must prefer the pricing evidence's own timestamp.
    val legacySchema3 = """
      {
        "cacheSchemaVersion": 3,
        "fetchedAtEpochMillis": $now,
        "models": [
          {
            "id": "vendor/migrated",
            "displayName": "Migrated Registry priced",
            "providerCatalogObservedAtEpochMillis": $now,
            "pricing": {"classification": "FREE", "observedAtEpochMillis": $registryObservedAt},
            "pricingObservedAtEpochMillis": $now,
            "pricingEvidenceSource": "REGISTRY",
            "availability": "AVAILABLE",
            "availabilityObservedAtEpochMillis": $now,
            "capabilities": {"inputModalities": ["TEXT"], "outputModalities": ["TEXT"]}
          }
        ]
      }
    """.trimIndent()
    val migrated = legacySchema3.toCloudCatalogSnapshot(CloudProvider.GEMINI_DEVELOPER).models.single()
    assertEquals(CloudPricingEvidenceSource.REGISTRY, migrated.pricingEvidenceSource)
    assertEquals(registryObservedAt, migrated.pricingObservedAtEpochMillis)
    assertEquals(registryObservedAt, migrated.pricing.observedAtEpochMillis)
    assertEquals(PricingClass.UNKNOWN, migrated.currentAt(now + 2L * day).pricing.classification)
  }

  @Test
  fun registryFreshnessLabelsUseFieldSpecificPolicies() {
    val freshPricing = CloudRegistryFieldEvidence("FIRST_PARTY_PRICE_EXACT_ID", "HIGH", emptyList(), "", now)
    val stalePricing = freshPricing.copy(observedAtEpochMillis = now - 31L * day)
    val staleLifecycle = CloudRegistryFieldEvidence("VERIFIED", "HIGH", emptyList(), "", now - 8L * day)
    val freshIdentity = CloudRegistryFieldEvidence("EXACT_MODEL_DOCUMENTATION", "HIGH", emptyList(), "", now - 100L * day)
    val staleIdentity = freshIdentity.copy(observedAtEpochMillis = now - 181L * day)
    val conflict = freshPricing.copy(status = "CONFLICTING")

    assertEquals("CURRENT", cloudRegistryEvidenceFreshnessLabel("pricing", freshPricing, now, now))
    assertEquals("STALE OR UNVERIFIED", cloudRegistryEvidenceFreshnessLabel("pricing", stalePricing, now, now))
    assertEquals("STALE OR UNVERIFIED", cloudRegistryEvidenceFreshnessLabel("lifecycle", staleLifecycle, now, now))
    assertEquals("CURRENT", cloudRegistryEvidenceFreshnessLabel("canonical_model_id", freshIdentity, now, now))
    assertEquals("STALE OR UNVERIFIED", cloudRegistryEvidenceFreshnessLabel("canonical_model_id", staleIdentity, now, now))
    assertEquals("CONFLICTING", cloudRegistryEvidenceFreshnessLabel("pricing", conflict, now, now))
    assertEquals("CONFLICTING", cloudRegistryEvidenceFreshnessLabel("canonical_model_id", conflict, now, now))
    assertEquals("RUNTIME CHECK REQUIRED", cloudRegistryEvidenceFreshnessLabel("account_access", freshPricing, now, now))
  }
}
