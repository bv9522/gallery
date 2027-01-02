/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CloudRegistryPickerProjectionTest {
  private val now = System.currentTimeMillis()

  private fun metadata() = CloudRegistryPickerMetadata(
    stableRecordId = "stable",
    exactModelId = "models/exact-id",
    confidence = "HIGH",
    reviewStatus = "NO_UNRESOLVED_REVIEW_NOTE",
    catalogListingState = "PRESENT",
    providerApiCapabilitiesJson = "{\"generateContent\":\"SUPPORTED\"}",
    galleryAdapterSupport = "NOT_TESTED",
    accountAccess = "NOT_TESTED_ACCOUNT_ACCESS",
    observedAtEpochMillis = now,
    fieldEvidence = mapOf(
      "developer" to CloudRegistryFieldEvidence("FIRST_PARTY_PROVIDER_CONTEXT", "HIGH", listOf("https://example.test/developer"), "verified", now),
      "primary_task_and_experiences" to CloudRegistryFieldEvidence("MODEL_DOC_AND_PRICE", "HIGH", listOf("https://example.test/model"), "verified", now),
      "modalities_context_api_methods" to CloudRegistryFieldEvidence("EXACT_MODEL_DOC", "HIGH", listOf("https://example.test/capabilities"), "verified", now),
      "pricing" to CloudRegistryFieldEvidence("FIRST_PARTY_PRICE_EXACT_ID", "HIGH", listOf("https://ai.google.dev/gemini-api/docs/pricing"), "exact model price", now),
    ),
    unresolvedFields = emptySet(),
  )

  private fun record(
    provider: CloudProvider = CloudProvider.GEMINI_DEVELOPER,
    id: String = "models/exact-id",
    confidence: String = "HIGH",
    reviewStatus: String = "NO_UNRESOLVED_REVIEW_NOTE",
    observedAt: Long = now,
    pricingJson: String = "{}",
  ) = CloudRegistryRecordInput(
    provider = provider,
    exactModelId = id,
    developerAttribution = "Curated developer",
    family = "Curated family",
    modelSeries = "Curated series",
    modelType = "CONVERSATIONAL_MULTIMODAL",
    inputModalities = listOf("TEXT", "IMAGE"),
    outputModalities = listOf("TEXT"),
    contextWindowTokens = 32_000,
    maximumOutputTokens = 4_000,
    streamingSupport = "SUPPORTED",
    functionCallingSupport = "SUPPORTED",
    structuredOutputSupport = "UNKNOWN",
    pricingJson = pricingJson,
    confidence = confidence,
    reviewStatus = reviewStatus,
    observedAtEpochMillis = observedAt,
    metadata = metadata().copy(
      exactModelId = id,
      confidence = confidence,
      reviewStatus = reviewStatus,
      observedAtEpochMillis = observedAt,
    ),
  )

  private fun snapshot(
    provider: CloudProvider = CloudProvider.GEMINI_DEVELOPER,
    fetchedAt: Long = 100,
    models: List<CloudModel> = listOf(
      CloudModel(
        provider = provider,
        id = "models/exact-id",
        displayName = "Live name",
        capabilities = CloudModelCapabilities(contextWindowTokens = 8_000),
      ),
    ),
  ) = CloudCatalogSnapshot(provider, models, fetchedAt)

  @Test
  fun exactProviderAndIdProjectionFillsOnlyUnknownFieldsAndPreservesLiveFacts() {
    val projected = CloudRegistryPickerProjection.project(snapshot(), listOf(record())).models.single()

    assertEquals("Live name", projected.displayName)
    assertEquals("Curated developer", projected.providerAttribution)
    assertEquals("Curated family", projected.family)
    assertEquals(CloudModelType.MULTIMODAL, projected.modelType)
    assertEquals(setOf(ModelModality.TEXT, ModelModality.IMAGE), projected.capabilities.inputModalities)
    assertEquals(8_000L, projected.capabilities.contextWindowTokens)
    assertEquals(CapabilitySupport.SUPPORTED, projected.capabilities.functionCalling)
    assertEquals(CapabilitySupport.UNKNOWN, projected.capabilities.structuredOutput)
    assertEquals("PRESENT", projected.registryMetadata?.catalogListingState)
    assertEquals("NOT_TESTED", projected.registryMetadata?.galleryAdapterSupport)
    assertEquals("NOT_TESTED_ACCOUNT_ACCESS", projected.registryMetadata?.accountAccess)
  }


  @Test
  fun exactHighConfidenceGeminiPriceEvidenceFillsUnknownWithoutConfusingFreeTierWithFreePrice() {
    val exactId = "gemini-2.5-flash-preview-tts"
    val curated = record(id = exactId, pricingJson = """{"input_usd_per_1m_tokens":0.5,"output_usd_per_1m_tokens":10,"other_rates":{"audio_per_second":0.0001},"free_tier":"FREE_TIER_AVAILABLE","free_tier_qualification":"A free tier is documented independently.","pricing_mode":"PER_TOKEN_AND_MEDIA","currency":"USD","effective_from":"2026-01-01","effective_until":"2026-12-31","requires_funded_account":true,"notes":"Input text / generated-audio output."}""")
    val live = snapshot(models = listOf(CloudModel(CloudProvider.GEMINI_DEVELOPER, exactId, "Gemini 2.5 Flash Preview TTS")))
    val projected = CloudRegistryPickerProjection.project(live, listOf(curated)).models.single()

    assertEquals(PricingClass.PAID, projected.pricing.classification)
    assertEquals(CloudFreeTierAvailability.AVAILABLE, projected.pricing.freeTierEvidence.availability)
    assertEquals("A free tier is documented independently.", projected.pricing.freeTierEvidence.qualification)
    assertEquals(now, projected.pricing.freeTierEvidence.observedAtEpochMillis)
    assertEquals("HIGH", projected.pricing.freeTierEvidence.confidence)
    assertEquals(0.5, projected.pricing.inputUsdPerMillionTokens!!, 0.0)
    assertEquals(10.0, projected.pricing.outputUsdPerMillionTokens!!, 0.0)
    assertEquals("{\"audio_per_second\":0.0001}", projected.pricing.otherRatesJson)
    assertEquals("PER_TOKEN_AND_MEDIA", projected.pricing.pricingMode)
    assertEquals("USD", projected.pricing.currencyCode)
    assertEquals("2026-01-01", projected.pricing.effectiveFrom)
    assertEquals("2026-12-31", projected.pricing.effectiveUntil)
    assertEquals(true, projected.pricing.requiresFundedAccount)
    assertEquals("HIGH", projected.pricing.evidenceConfidence)
    assertEquals(curated.pricingJson, projected.pricing.sourceDetailsJson)
    assertEquals("https://ai.google.dev/gemini-api/docs/pricing", projected.pricing.sourceUrl)
    org.junit.Assert.assertTrue(projected.pricing.notes.orEmpty().contains("account/project eligibility"))
  }

  @Test
  fun livePaidRatesDoNotEraseRegistryFreeTierEvidence() {
    val exactId = "gemini-2.5-flash-preview-tts"
    val curated = record(id = exactId, pricingJson = """{"input_usd_per_1m_tokens":0.5,"output_usd_per_1m_tokens":10,"other_rates":{},"free_tier":"FREE_TIER_AVAILABLE"}""")
    val live = snapshot(models = listOf(CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = exactId,
      displayName = "Live priced",
      pricing = CloudModelPricing(PricingClass.PAID, inputUsdPerMillionTokens = 2.0, outputUsdPerMillionTokens = 4.0),
    )))
    val projected = CloudRegistryPickerProjection.project(live, listOf(curated)).models.single()

    assertEquals(PricingClass.PAID, projected.pricing.classification)
    assertEquals(2.0, projected.pricing.inputUsdPerMillionTokens!!, 0.0)
    assertEquals(4.0, projected.pricing.outputUsdPerMillionTokens!!, 0.0)
    assertEquals(CloudFreeTierAvailability.AVAILABLE, projected.pricing.freeTierEvidence.availability)
    assertEquals(now, projected.pricing.freeTierEvidence.observedAtEpochMillis)

    val liveFreeTier = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = exactId,
      displayName = "Live with tier evidence",
      pricing = CloudModelPricing(
        classification = PricingClass.UNKNOWN,
        freeTierEvidence = CloudFreeTierEvidence(
          availability = CloudFreeTierAvailability.AVAILABLE,
          sourceUrl = "https://example.test/live-free-tier",
          observedAtEpochMillis = now,
        ),
      ),
    )
    val registryRates = CloudRegistryPickerProjection.project(
      snapshot(models = listOf(liveFreeTier)),
      listOf(curated),
      now,
    ).models.single()
    assertEquals(PricingClass.PAID, registryRates.pricing.classification)
    assertEquals(CloudFreeTierAvailability.AVAILABLE, registryRates.pricing.freeTierEvidence.availability)
    assertEquals("https://example.test/live-free-tier", registryRates.pricing.freeTierEvidence.sourceUrl)
  }

  @Test
  fun registryPricingUsesResearchAsOfInsteadOfNewerCatalogCaptureTime() {
    val researchAsOf = now - 31L * DAY
    val pricingEvidence = metadata().fieldEvidence.getValue("pricing").copy(observedAtEpochMillis = null)
    val curated = record(
      observedAt = now,
      pricingJson = """{"input_usd_per_1m_tokens":0.5,"free_tier":"FREE_TIER_AVAILABLE"}""",
    ).copy(
      metadata = metadata().copy(
        observedAtEpochMillis = researchAsOf,
        fieldEvidence = metadata().fieldEvidence + ("pricing" to pricingEvidence),
      ),
    )
    val projected = CloudRegistryPickerProjection.project(
      snapshot(fetchedAt = now),
      listOf(curated),
      now,
    ).models.single()

    assertEquals(researchAsOf, projected.registryMetadata?.observedAtEpochMillis)
    assertEquals(PricingClass.UNKNOWN, projected.pricing.classification)
    assertEquals(CloudFreeTierAvailability.UNKNOWN, projected.pricing.freeTierEvidence.availability)
  }

  @Test
  fun registryResearchAsOfDateParsesAsUtcAndInvalidDatesRemainUnknown() {
    assertEquals(
      java.time.LocalDate.parse("2026-12-10").atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(),
      registryResearchAsOfEpochMillis("2026-12-10"),
    )
    assertNull(registryResearchAsOfEpochMillis("not-a-date"))
    assertNull(registryResearchAsOfEpochMillis(null))
  }

  @Test
  fun freeTierEvidenceHonorsTheExistingThirtyDayPricingFreshnessWindow() {
    val staleObservedAt = now - 31L * DAY
    val staleMetadata = metadata().copy(
      fieldEvidence = metadata().fieldEvidence + ("pricing" to
        metadata().fieldEvidence.getValue("pricing").copy(observedAtEpochMillis = staleObservedAt)),
    )
    val staleRecord = record(
      observedAt = staleObservedAt,
      pricingJson = """{"input_usd_per_1m_tokens":0.5,"free_tier":"FREE_TIER_AVAILABLE"}""",
    ).copy(metadata = staleMetadata)
    val projected = CloudRegistryPickerProjection.project(
      snapshot(fetchedAt = now),
      listOf(staleRecord),
      now,
    ).models.single()

    assertEquals(PricingClass.UNKNOWN, projected.pricing.classification)
    assertEquals(CloudFreeTierAvailability.UNKNOWN, projected.pricing.freeTierEvidence.availability)
  }

  @Test
  fun freeTierOnlyEvidenceAndZeroRatesNeverInventPublishedFreePricing() {
    val freeTierOnly = record(pricingJson = """{"free_tier":"FREE_TIER_AVAILABLE","free_tier_qualification":"Eligible projects only"}""")
    val freeTierProjected = CloudRegistryPickerProjection.project(snapshot(), listOf(freeTierOnly)).models.single()
    assertEquals(PricingClass.UNKNOWN, freeTierProjected.pricing.classification)
    assertEquals(CloudFreeTierAvailability.AVAILABLE, freeTierProjected.pricing.freeTierEvidence.availability)
    assertEquals("Eligible projects only", freeTierProjected.pricing.freeTierEvidence.qualification)

    val zeroRates = record(pricingJson = """{"input_usd_per_1m_tokens":0,"output_usd_per_1m_tokens":0,"other_rates":{"audio_per_second":0}}""")
    val zeroProjected = CloudRegistryPickerProjection.project(snapshot(), listOf(zeroRates)).models.single()
    assertEquals(PricingClass.UNKNOWN, zeroProjected.pricing.classification)
    assertEquals(CloudFreeTierAvailability.UNKNOWN, zeroProjected.pricing.freeTierEvidence.availability)

    val paidOnly = record(pricingJson = """{"input_usd_per_1m_tokens":0.5,"free_tier":"PAID_TIER_ONLY"}""")
    val paidOnlyProjected = CloudRegistryPickerProjection.project(snapshot(), listOf(paidOnly)).models.single()
    assertEquals(PricingClass.PAID, paidOnlyProjected.pricing.classification)
    assertEquals(CloudFreeTierAvailability.NOT_AVAILABLE, paidOnlyProjected.pricing.freeTierEvidence.availability)

    val conflicting = record(
      pricingJson = """{"classification":"FREE","input_usd_per_1m_tokens":0.5,"free_tier":"FREE_TIER_AVAILABLE"}""",
    )
    val conflictingProjected = CloudRegistryPickerProjection.project(snapshot(), listOf(conflicting)).models.single()
    assertEquals(PricingClass.UNKNOWN, conflictingProjected.pricing.classification)
    assertEquals(CloudFreeTierAvailability.AVAILABLE, conflictingProjected.pricing.freeTierEvidence.availability)
  }

  @Test
  fun unverifiedGeminiPricingStaysUnknownAndLiveProviderPricingWins() {
    val unknown = record(pricingJson = """{"classification":"UNKNOWN","free_tier":"UNKNOWN"}""")
      .copy(metadata = metadata().copy(fieldEvidence = metadata().fieldEvidence +
        ("pricing" to CloudRegistryFieldEvidence("UNRESOLVED", "UNKNOWN", emptyList(), "not established"))))
    val stillUnknown = CloudRegistryPickerProjection.project(snapshot(), listOf(unknown)).models.single()
    assertEquals(PricingClass.UNKNOWN, stillUnknown.pricing.classification)

    val livePriced = snapshot(fetchedAt = now, models = listOf(CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "models/exact-id",
      displayName = "Live priced",
      pricing = CloudModelPricing(PricingClass.PAID, inputUsdPerMillionTokens = 2.0, outputUsdPerMillionTokens = 4.0),
    )))
    val curated = record(pricingJson = """{"input_usd_per_1m_tokens":0.5,"output_usd_per_1m_tokens":10,"other_rates":{}}""")
    val preserved = CloudRegistryPickerProjection.project(livePriced, listOf(curated)).models.single()
    assertEquals(2.0, preserved.pricing.inputUsdPerMillionTokens!!, 0.0)
    assertEquals(4.0, preserved.pricing.outputUsdPerMillionTokens!!, 0.0)
  }

  @Test
  fun staleMissingFutureDatedOrConflictingRegistryPricingIsNotProjected() {
    val live = snapshot(models = listOf(CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "models/exact-id",
      displayName = "Live unknown price",
    )))
    val pricingJson = """{"input_usd_per_1m_tokens":0.5,"output_usd_per_1m_tokens":10,"other_rates":{}}"""
    val fresh = metadata()
    val pricingEvidence = fresh.fieldEvidence.getValue("pricing")
    val invalidMetadata = mapOf(
      "missing field evidence" to fresh.copy(fieldEvidence = fresh.fieldEvidence - "pricing"),
      "missing timestamp with stale record" to fresh.copy(
        observedAtEpochMillis = now - 31L * DAY,
        fieldEvidence = fresh.fieldEvidence + ("pricing" to pricingEvidence.copy(observedAtEpochMillis = null)),
      ),
      "stale" to fresh.copy(
        fieldEvidence = fresh.fieldEvidence + ("pricing" to pricingEvidence.copy(observedAtEpochMillis = now - 31L * DAY)),
      ),
      "future-dated" to fresh.copy(
        fieldEvidence = fresh.fieldEvidence + ("pricing" to pricingEvidence.copy(observedAtEpochMillis = now + 6L * MINUTE)),
      ),
      "conflicting" to fresh.copy(
        fieldEvidence = fresh.fieldEvidence + ("pricing" to pricingEvidence.copy(status = "CONFLICTING")),
      ),
      "low confidence" to fresh.copy(
        fieldEvidence = fresh.fieldEvidence + ("pricing" to pricingEvidence.copy(confidence = "LOW")),
      ),
    )

    invalidMetadata.forEach { (label, invalid) ->
      val curated = record(observedAt = invalid.observedAtEpochMillis, pricingJson = pricingJson)
        .copy(metadata = invalid)
      val projected = CloudRegistryPickerProjection.project(live, listOf(curated)).models.single()
      assertEquals(label, PricingClass.UNKNOWN, projected.pricing.classification)
      assertNull(label, projected.pricing.inputUsdPerMillionTokens)
    }
  }

  @Test
  fun freshRegistryPricingCarriesObservationTimestampAndAgesIndependentlyFromLifecycle() {
    val live = snapshot(models = listOf(CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "models/exact-id",
      displayName = "Live",
      pricing = CloudModelPricing(PricingClass.UNKNOWN),
      pricingObservedAtEpochMillis = now - 3L * DAY,
      pricingEvidenceSource = CloudPricingEvidenceSource.PROVIDER_CATALOG,
      availability = CloudModelAvailability.AVAILABLE,
      availabilityObservedAtEpochMillis = now,
    )))
    val curated = record(pricingJson = """{"input_usd_per_1m_tokens":0.5,"output_usd_per_1m_tokens":10,"other_rates":{}}""")
    val projected = CloudRegistryPickerProjection.project(live, listOf(curated), now).models.single()

    assertEquals(PricingClass.PAID, projected.pricing.classification)
    assertEquals(CloudPricingEvidenceSource.REGISTRY, projected.pricingEvidenceSource)
    assertEquals(now, projected.pricingObservedAtEpochMillis)
    assertEquals(now, projected.pricing.observedAtEpochMillis)
    assertNotEquals(now - 3L * DAY, projected.pricingObservedAtEpochMillis)

    val afterEightDays = projected.currentAt(now + 8L * DAY)
    assertEquals(PricingClass.PAID, afterEightDays.pricing.classification)
    assertEquals(CloudModelAvailability.UNKNOWN, afterEightDays.availability)

    val afterThirtyOneDays = projected.currentAt(now + 31L * DAY)
    assertEquals(PricingClass.UNKNOWN, afterThirtyOneDays.pricing.classification)
    assertNull(afterThirtyOneDays.pricing.inputUsdPerMillionTokens)
  }

  @Test
  fun registryPricingOlderThanThirtyDaysWithFreshProviderCatalogIsUnknownNotFree() {
    val staleRegistryObservedAt = now - 31L * DAY
    val staleMetadata = metadata().let {
      it.copy(
        observedAtEpochMillis = staleRegistryObservedAt,
        fieldEvidence = it.fieldEvidence + ("pricing" to it.fieldEvidence.getValue("pricing").copy(
          observedAtEpochMillis = staleRegistryObservedAt,
        )),
      )
    }
    val live = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "models/exact-id",
      displayName = "Fresh provider catalog",
      providerCatalogObservedAtEpochMillis = now,
      pricing = CloudModelPricing(PricingClass.UNKNOWN),
      pricingObservedAtEpochMillis = now,
      pricingEvidenceSource = CloudPricingEvidenceSource.PROVIDER_CATALOG,
      availability = CloudModelAvailability.AVAILABLE,
      availabilityObservedAtEpochMillis = now,
    )
    val staleRegistryPricedModel = live.copy(
      pricing = CloudModelPricing(
        PricingClass.FREE,
        inputUsdPerMillionTokens = 0.0,
        outputUsdPerMillionTokens = 0.0,
        observedAtEpochMillis = staleRegistryObservedAt,
      ),
      pricingObservedAtEpochMillis = now,
      pricingEvidenceSource = CloudPricingEvidenceSource.REGISTRY,
      registryMetadata = staleMetadata,
    )

    val current = staleRegistryPricedModel.currentAt(now)
    assertEquals(PricingClass.UNKNOWN, current.pricing.classification)
    assertNotEquals(PricingClass.FREE, current.pricing.classification)
    assertNull(current.pricing.inputUsdPerMillionTokens)
    assertEquals(staleRegistryObservedAt, current.pricingObservedAtEpochMillis)

    val curated = record(observedAt = staleRegistryObservedAt, pricingJson = """{"input_usd_per_1m_tokens":0.5,"output_usd_per_1m_tokens":10,"other_rates":{}}""")
      .copy(metadata = staleMetadata)
    val projected = CloudRegistryPickerProjection.project(
      snapshot(fetchedAt = now, models = listOf(live)),
      listOf(curated),
      now,
    ).models.single()
    assertEquals(PricingClass.UNKNOWN, projected.pricing.classification)
    assertNotEquals(PricingClass.FREE, projected.pricing.classification)
  }

  @Test
  fun registryPricingCrossesThirtyDayBoundaryWithoutInheritingFreshProviderTimestamp() {
    val registryObservedAt = now - 29L * DAY
    val metadata = metadata().let {
      it.copy(
        observedAtEpochMillis = registryObservedAt,
        fieldEvidence = it.fieldEvidence + ("pricing" to it.fieldEvidence.getValue("pricing").copy(
          observedAtEpochMillis = registryObservedAt,
        )),
      )
    }
    val live = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "models/exact-id",
      displayName = "Fresh provider catalog",
      providerCatalogObservedAtEpochMillis = now,
      pricing = CloudModelPricing(PricingClass.UNKNOWN),
      pricingObservedAtEpochMillis = now,
      pricingEvidenceSource = CloudPricingEvidenceSource.PROVIDER_CATALOG,
      availability = CloudModelAvailability.AVAILABLE,
      availabilityObservedAtEpochMillis = now,
    )
    val curated = record(observedAt = registryObservedAt, pricingJson = """{"input_usd_per_1m_tokens":0.5,"output_usd_per_1m_tokens":10,"other_rates":{}}""")
      .copy(metadata = metadata)

    val projected = CloudRegistryPickerProjection.project(
      snapshot(fetchedAt = now, models = listOf(live)),
      listOf(curated),
      now,
    ).models.single()
    assertEquals(PricingClass.PAID, projected.pricing.classification)
    assertEquals(CloudPricingEvidenceSource.REGISTRY, projected.pricingEvidenceSource)
    assertEquals(registryObservedAt, projected.pricingObservedAtEpochMillis)
    assertEquals(registryObservedAt, projected.pricing.observedAtEpochMillis)
    assertNotEquals(now, projected.pricingObservedAtEpochMillis)

    val atThirtyDays = projected.currentAt(now + 1L * DAY)
    assertEquals(PricingClass.PAID, atThirtyDays.pricing.classification)
    assertEquals(registryObservedAt, atThirtyDays.pricingObservedAtEpochMillis)

    val atThirtyOneDays = projected.currentAt(now + 2L * DAY)
    assertEquals(PricingClass.UNKNOWN, atThirtyOneDays.pricing.classification)
    assertNotEquals(PricingClass.FREE, atThirtyOneDays.pricing.classification)
    assertNull(atThirtyOneDays.pricing.inputUsdPerMillionTokens)
    assertEquals(registryObservedAt, atThirtyOneDays.pricingObservedAtEpochMillis)
  }

  @Test
  fun providerAndRegistryPricingKeepDistinctObservationTimestamps() {
    val providerObservedAt = now - 10L * DAY
    val providerLive = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "models/exact-id",
      displayName = "Provider priced",
      providerCatalogObservedAtEpochMillis = now,
      pricing = CloudModelPricing(
        PricingClass.PAID,
        inputUsdPerMillionTokens = 1.0,
        outputUsdPerMillionTokens = 2.0,
        observedAtEpochMillis = providerObservedAt,
      ),
      pricingObservedAtEpochMillis = providerObservedAt,
      pricingEvidenceSource = CloudPricingEvidenceSource.PROVIDER_CATALOG,
    )
    val providerCurated = record(pricingJson = """{"input_usd_per_1m_tokens":0.5,"output_usd_per_1m_tokens":10,"other_rates":{}}""")
    val providerProjected = CloudRegistryPickerProjection.project(
      snapshot(fetchedAt = now, models = listOf(providerLive)),
      listOf(providerCurated),
      now,
    ).models.single()
    assertEquals(CloudPricingEvidenceSource.PROVIDER_CATALOG, providerProjected.pricingEvidenceSource)
    assertEquals(providerObservedAt, providerProjected.pricingObservedAtEpochMillis)
    assertEquals(providerObservedAt, providerProjected.pricing.observedAtEpochMillis)
    assertEquals(1.0, providerProjected.pricing.inputUsdPerMillionTokens!!, 0.0)
    assertNotEquals(now, providerProjected.pricingObservedAtEpochMillis)

    val registryObservedAt = now - 20L * DAY
    val registryMetadata = metadata().let {
      it.copy(
        observedAtEpochMillis = registryObservedAt,
        fieldEvidence = it.fieldEvidence + ("pricing" to it.fieldEvidence.getValue("pricing").copy(
          observedAtEpochMillis = registryObservedAt,
        )),
      )
    }
    val unknownProviderLive = providerLive.copy(
      pricing = CloudModelPricing(PricingClass.UNKNOWN),
      pricingObservedAtEpochMillis = now,
      pricingEvidenceSource = CloudPricingEvidenceSource.PROVIDER_CATALOG,
      registryMetadata = null,
    )
    val registryCurated = record(observedAt = registryObservedAt, pricingJson = """{"input_usd_per_1m_tokens":0.5,"output_usd_per_1m_tokens":10,"other_rates":{}}""")
      .copy(metadata = registryMetadata)
    val registryProjected = CloudRegistryPickerProjection.project(
      snapshot(fetchedAt = now, models = listOf(unknownProviderLive)),
      listOf(registryCurated),
      now,
    ).models.single()
    assertEquals(CloudPricingEvidenceSource.REGISTRY, registryProjected.pricingEvidenceSource)
    assertEquals(registryObservedAt, registryProjected.pricingObservedAtEpochMillis)
    assertEquals(registryObservedAt, registryProjected.pricing.observedAtEpochMillis)
    assertEquals(now, registryProjected.providerCatalogObservedAtEpochMillis)
    assertNotEquals(registryProjected.providerCatalogObservedAtEpochMillis, registryProjected.pricingObservedAtEpochMillis)
  }

  @Test
  fun projectionEnforcesDocumentationFreshnessFieldByField() {
    fun projectionFor(
      documentation: CloudRegistryFieldEvidence,
      recordObservedAt: Long = now,
      metadataObservedAt: Long = now,
      status: String = documentation.status,
    ): CloudModel {
      val baseMetadata = metadata()
      val evidence = documentation.copy(status = status)
      val recordMetadata = baseMetadata.copy(
        observedAtEpochMillis = metadataObservedAt,
        fieldEvidence = baseMetadata.fieldEvidence + ("primary_task_and_experiences" to evidence),
      )
      val curated = record(observedAt = recordObservedAt, pricingJson = """{"input_usd_per_1m_tokens":0.5,"output_usd_per_1m_tokens":10,"other_rates":{}}""")
        .copy(metadata = recordMetadata)
      return CloudRegistryPickerProjection.project(
        snapshot(fetchedAt = now, models = listOf(CloudModel(CloudProvider.GEMINI_DEVELOPER, "models/exact-id", "Live"))),
        listOf(curated),
        now,
      ).models.single()
    }

    val freshDocumentation = CloudRegistryFieldEvidence(
      "MODEL_DOC_AND_PRICE", "HIGH", listOf("https://example.test/model"), "verified", now - 179L * DAY,
    )
    val fresh = projectionFor(freshDocumentation)
    assertEquals("Curated family", fresh.family)
    assertEquals("Curated series", fresh.modelSeries)
    assertEquals(CloudModelType.MULTIMODAL, fresh.modelType)

    val stale = projectionFor(freshDocumentation.copy(observedAtEpochMillis = now - 181L * DAY))
    assertNull(stale.family)
    assertNull(stale.modelSeries)
    assertEquals(CloudModelType.UNKNOWN, stale.modelType)
    assertEquals(PricingClass.PAID, stale.pricing.classification)
    assertEquals(setOf(ModelModality.TEXT, ModelModality.IMAGE), stale.capabilities.inputModalities)
    assertEquals(32_000L, stale.capabilities.contextWindowTokens)
    assertEquals("Curated developer", stale.providerAttribution)

    val missingTimestamp = projectionFor(
      freshDocumentation.copy(observedAtEpochMillis = null),
      recordObservedAt = 0L,
      metadataObservedAt = 0L,
    )
    assertNull(missingTimestamp.family)
    assertNull(missingTimestamp.modelSeries)

    val futureDated = projectionFor(
      freshDocumentation.copy(observedAtEpochMillis = now + 6L * MINUTE),
    )
    assertNull(futureDated.family)
    assertNull(futureDated.modelSeries)

    val conflicting = projectionFor(freshDocumentation, status = "CONFLICTING")
    assertNull(conflicting.family)
    assertNull(conflicting.modelSeries)
    assertEquals(PricingClass.PAID, conflicting.pricing.classification)
    assertEquals(setOf(ModelModality.TEXT, ModelModality.IMAGE), conflicting.capabilities.inputModalities)
  }

  @Test
  fun registryModelTypeAliasesNormalizeAudioMusicAndGeneralConversationFromModalities() {
    assertEquals(CloudModelType.AUDIO, "AUDIO/MUSIC".toCloudModelType())
    assertEquals(CloudModelType.AUDIO, "audio_music".toCloudModelType())
    assertEquals(CloudModelType.SPECIALIZED, "OTHER_SPECIALIZED".toCloudModelType())
    assertEquals(CloudModelType.SPECIALIZED, "TASK_ORIENTED".toCloudModelType())
    assertEquals(
      CloudModelType.TEXT,
      "CONVERSATIONAL_GENERAL".toCloudModelType(setOf(ModelModality.TEXT), setOf(ModelModality.TEXT)),
    )
    assertEquals(
      CloudModelType.MULTIMODAL,
      "CONVERSATIONAL_GENERAL".toCloudModelType(
        setOf(ModelModality.TEXT, ModelModality.IMAGE), setOf(ModelModality.TEXT),
      ),
    )
    assertEquals(CloudModelType.UNKNOWN, "CONVERSATIONAL_GENERAL".toCloudModelType())
    assertEquals(CloudModelType.UNKNOWN, "UNRECOGNIZED".toCloudModelType())
  }

  @Test
  fun generalConversationRegistryClassificationUsesEvidenceBackedModalities() {
    val textOnly = record(id = "text-only").copy(
      modelType = "CONVERSATIONAL_GENERAL",
      inputModalities = listOf("TEXT"),
      outputModalities = listOf("TEXT"),
    )
    val multimodal = record(id = "multimodal").copy(
      modelType = "CONVERSATIONAL_GENERAL",
      inputModalities = listOf("TEXT", "IMAGE"),
      outputModalities = listOf("TEXT"),
    )
    val projected = CloudRegistryPickerProjection.project(
      snapshot(models = listOf(
        CloudModel(CloudProvider.GEMINI_DEVELOPER, "text-only", "Text only"),
        CloudModel(CloudProvider.GEMINI_DEVELOPER, "multimodal", "Multimodal"),
      )),
      listOf(textOnly, multimodal),
    ).models.associateBy { it.id }

    assertEquals(CloudModelType.TEXT, projected.getValue("text-only").modelType)
    assertEquals(CloudModelType.MULTIMODAL, projected.getValue("multimodal").modelType)
  }

  @Test
  fun perFieldEvidenceMustBeHighAndCurrentBeforeProjection() {
    val input = record().copy(metadata = metadata().copy(fieldEvidence = mapOf(
      "developer" to CloudRegistryFieldEvidence("FIRST_PARTY_PROVIDER_CONTEXT", "HIGH", emptyList(), "verified"),
      "primary_task_and_experiences" to CloudRegistryFieldEvidence("EXISTING_AUDIT_BASELINE", "HIGH", emptyList(), "not independently established"),
      "modalities_context_api_methods" to CloudRegistryFieldEvidence("GOOGLE_SNAPSHOT_FACTS_NOT_REFRESHED", "MEDIUM", emptyList(), "stale evidence"),
    )))
    val projected = CloudRegistryPickerProjection.project(snapshot(), listOf(input)).models.single()
    assertEquals("Curated developer", projected.providerAttribution)
    assertNull(projected.family)
    assertEquals(CloudModelType.UNKNOWN, projected.modelType)
    assertEquals(emptySet<ModelModality>(), projected.capabilities.inputModalities)
    assertEquals(8_000L, projected.capabilities.contextWindowTokens)
  }

  @Test
  fun exactProviderIdentityPreventsCrossProviderOrFuzzyJoins() {
    val models = listOf(
      CloudModel(CloudProvider.GEMINI_DEVELOPER, "models/exact-id", "Gemini"),
      CloudModel(CloudProvider.OPENROUTER, "models/exact-id", "Router"),
      CloudModel(CloudProvider.GEMINI_DEVELOPER, "exact-id", "Different exact ID"),
    )
    val result = CloudRegistryPickerProjection.project(
      snapshot(models = models),
      listOf(record(provider = CloudProvider.OPENROUTER), record(id = "other-id")),
    )

    assertNull(result.models[0].registryMetadata)
    assertNull(result.models[1].registryMetadata)
    assertNull(result.models[2].registryMetadata)
  }

  @Test
  fun newerCatalogDoesNotInvalidateCuratedClassificationButBlocksOldCapabilityEvidence() {
    val live = snapshot().models.single()
    val inputs = listOf(
      record(observedAt = 99),
      record(id = "low", confidence = "LOW"),
      record(id = "review", reviewStatus = "REVIEW_REQUIRED"),
    )
    val result = CloudRegistryPickerProjection.project(snapshot(models = listOf(
      live.copy(id = "models/exact-id"),
      live.copy(id = "low"),
      live.copy(id = "review"),
    )), inputs)

    assertEquals("Curated family", result.models.first().family)
    assertEquals(emptySet<ModelModality>(), result.models.first().capabilities.inputModalities)
    result.models.drop(1).forEach { model ->
      assertNull(model.family)
      assertEquals(CloudModelType.UNKNOWN, model.modelType)
      assertEquals(emptySet<ModelModality>(), model.capabilities.inputModalities)
      assertNotNull(model.registryMetadata)
    }
  }

  @Test
  fun acceptedExactFieldCorrectionSurvivesRefreshAndDoesNotOverrideProvider() {
    val input = record(observedAt = 99, reviewStatus = "REVIEW_REQUIRED").let {
      it.copy(metadata = it.metadata.copy(fieldEvidence = it.metadata.fieldEvidence +
        ("context_window_tokens" to CloudRegistryFieldEvidence(
          "ACCEPTED_CORRECTION", "HIGH", listOf("https://example.test/correction"), "Reviewed correction", now,
        ))))
    }
    val missing = snapshot().models.single().copy(capabilities = CloudModelCapabilities())
    val projected = CloudRegistryPickerProjection.project(snapshot(models = listOf(missing)), listOf(input)).models.single()
    assertEquals(32_000L, projected.capabilities.contextWindowTokens)
    assertNull(projected.capabilities.maxOutputTokens)
    val provider = CloudRegistryPickerProjection.project(snapshot(), listOf(input)).models.single()
    assertEquals(8_000L, provider.capabilities.contextWindowTokens)
  }

  @Test
  fun unresolvedExactFieldAndSupersededCuratedEvidenceAreNotProjected() {
    val input = record().let {
      it.copy(metadata = it.metadata.copy(fieldEvidence = it.metadata.fieldEvidence + mapOf(
        "family" to CloudRegistryFieldEvidence("SUPERSEDED", "HIGH", emptyList(), "old"),
        "input_modalities" to CloudRegistryFieldEvidence("UNRESOLVED", "HIGH", emptyList(), "unknown"),
      )))
    }
    val model = CloudRegistryPickerProjection.project(snapshot(), listOf(input)).models.single()
    assertNull(model.family)
    assertEquals("Curated series", model.modelSeries)
    assertEquals(emptySet<ModelModality>(), model.capabilities.inputModalities)
  }

  @Test
  fun duplicateExactRegistryIdentitiesAreIgnoredInsteadOfArbitrarilyOverwriting() {
    val result = CloudRegistryPickerProjection.project(snapshot(), listOf(record(), record(family = "duplicate")))
    assertNull(result.models.single().registryMetadata)
    assertNull(result.models.single().family)
  }

  private fun record(family: String) = record().copy(family = family)

  companion object {
    private const val MINUTE = 60L * 1_000L
    private const val DAY = 24L * 60L * MINUTE
  }
}
