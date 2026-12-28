/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.ui.modelmanager

import com.google.ai.edge.gallery.data.cloud.CloudChatCompatibility
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelAvailability
import com.google.ai.edge.gallery.data.cloud.CloudModelCapabilities
import com.google.ai.edge.gallery.data.cloud.CloudModelPricing
import com.google.ai.edge.gallery.data.cloud.CloudModelType
import com.google.ai.edge.gallery.data.cloud.CloudOperationProjection
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.CloudRegistryFieldEvidence
import com.google.ai.edge.gallery.data.cloud.CloudRegistryPickerMetadata
import com.google.ai.edge.gallery.data.cloud.ModelModality
import com.google.ai.edge.gallery.data.cloud.GalleryAdapterTestCase
import com.google.ai.edge.gallery.data.cloud.GalleryAdapterValidationEvidence
import org.junit.After
import org.junit.Before
import com.google.ai.edge.gallery.data.cloud.PricingClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

import org.junit.Test

class CloudModelPickerFiltersTest {
  @Before
  fun installPassingValidationEvidenceForTests() {
    GalleryAdapterValidationEvidence.installForTest(
      GalleryAdapterValidationEvidence.validForTest(
        "0123456789abcdef0123456789abcdef01234567",
        GalleryAdapterTestCase.entries.map { it.name }.toSet(),
      ),
    )
  }

  @After
  fun clearValidationEvidenceAfterTests() {
    GalleryAdapterValidationEvidence.installForTest(null)
  }

  private companion object {
    const val DAY = 24L * 60L * 60L * 1_000L
  }

  private fun model(
    id: String,
    name: String = id,
    provider: CloudProvider = CloudProvider.GEMINI_DEVELOPER,
    availability: CloudModelAvailability = CloudModelAvailability.AVAILABLE,
    compatibility: CloudChatCompatibility = CloudChatCompatibility.CHAT_COMPATIBLE,
    type: CloudModelType = CloudModelType.TEXT,
    input: Set<ModelModality> = setOf(ModelModality.TEXT),
    output: Set<ModelModality> = setOf(ModelModality.TEXT),
    pricingClass: PricingClass = PricingClass.UNKNOWN,
  ) = CloudOperationProjection.project(CloudModel(
    provider = provider,
    id = id,
    displayName = name,
    pricing = CloudModelPricing(classification = pricingClass),
    availability = availability,
    chatCompatibility = compatibility,
    modelType = type,
    modelSeries = "Flash",
    capabilities = CloudModelCapabilities(inputModalities = input, outputModalities = output),
    supportedGenerationMethods = setOf("generateContent"),
    generationMethodsReported = true,
    capabilitySourceUrl = if (provider == CloudProvider.GEMINI_DEVELOPER) {
      "https://ai.google.dev/gemini-api/docs/models"
    } else {
      "https://openrouter.ai/api/v1/models"
    },
    registryMetadata = CloudRegistryPickerMetadata(
      stableRecordId = "picker-filter-$id",
      exactModelId = id,
      confidence = "HIGH",
      reviewStatus = "ACCEPTED",
      catalogListingState = "LISTED",
      providerApiCapabilitiesJson = if (provider == CloudProvider.OPENROUTER) {
        """{"api_methods":["/api/v1/chat/completions"],"supported_parameters":["max_tokens"]}"""
      } else "{}",

      galleryAdapterSupport = "TEST_ONLY",
      accountAccess = "UNKNOWN",
      observedAtEpochMillis = System.currentTimeMillis(),
      fieldEvidence = mapOf(
        "canonical_model_id" to CloudRegistryFieldEvidence(
          status = "EXACT_SNAPSHOT_ID", confidence = "HIGH",
          sources = listOf("https://example.invalid/$id/identity"), note = "Exact-model filter identity.",
          observedAtEpochMillis = System.currentTimeMillis(),
        ),
        "supported_parameters_and_endpoints" to CloudRegistryFieldEvidence(
          status = "OPENROUTER_CURRENT_CATALOG", confidence = "HIGH",
          sources = listOf("https://openrouter.ai/api/v1/models"), note = "Exact-model interactive endpoint.",
          observedAtEpochMillis = System.currentTimeMillis(),
        ),
        "input_modalities" to CloudRegistryFieldEvidence(
          status = "EXACT_MODEL_DOCUMENTATION", confidence = "HIGH",
          sources = listOf("https://example.invalid/$id/input"), note = "Exact-model filter-test evidence.",
          observedAtEpochMillis = System.currentTimeMillis(),
        ),
        "output_modalities" to CloudRegistryFieldEvidence(
          status = "EXACT_MODEL_DOCUMENTATION", confidence = "HIGH",
          sources = listOf("https://example.invalid/$id/output"), note = "Exact-model filter-test evidence.",
          observedAtEpochMillis = System.currentTimeMillis(),
        ),
      ),
      unresolvedFields = emptySet(),
    ),
  ))

  private fun selected(vararg filters: CloudPickerFilter) = CloudPickerFilterState(selected = filters.toSet())

  private fun option(models: List<CloudModel>, category: CloudPickerFilterCategory, value: String) =
    cloudPickerFilterOptions(models).getValue(category).single { it.value == value }

  @Test
  fun presentationAgesPricingAndLifecycleAndNeverShowsStalePriceAsFree() {
    val now = System.currentTimeMillis()
    val fresh = model("fresh", pricingClass = PricingClass.FREE).copy(
      pricing = CloudModelPricing(PricingClass.FREE, observedAtEpochMillis = now),
      pricingObservedAtEpochMillis = now,
      availability = CloudModelAvailability.AVAILABLE,
      availabilityObservedAtEpochMillis = now,
    )
    val stale = model(
      "stale",
      pricingClass = PricingClass.FREE,
      availability = CloudModelAvailability.AVAILABLE,
    ).copy(
      pricing = CloudModelPricing(PricingClass.FREE, observedAtEpochMillis = now - 31L * DAY),
      pricingObservedAtEpochMillis = now - 31L * DAY,
      availability = CloudModelAvailability.AVAILABLE,
      availabilityObservedAtEpochMillis = now - 8L * DAY,
    )

    val presented = currentCloudPickerModels(listOf(fresh, stale), now).associateBy { it.id }
    assertEquals(PricingClass.FREE, presented.getValue("fresh").pricing.classification)
    assertEquals(CloudModelAvailability.AVAILABLE, presented.getValue("fresh").availability)
    assertEquals(PricingClass.UNKNOWN, presented.getValue("stale").pricing.classification)
    assertEquals(CloudModelAvailability.UNKNOWN, presented.getValue("stale").availability)
    assertEquals(
      listOf("stale"),
      filterAndSortCloudModels(
        presented.values.toList(),
        selected(option(presented.values.toList(), CloudPickerFilterCategory.PRICING, "UNKNOWN")),
      ).map { it.id },
    )
  }

  @Test
  fun sharedPickerHasFourCapabilityGroupsAndKeepsFullCatalogueByDefault() {
    val text = model("text")
    val specialist = model(
      "image-specialist",
      compatibility = CloudChatCompatibility.SPECIALIZED,
      type = CloudModelType.SPECIALIZED,
      input = setOf(ModelModality.TEXT, ModelModality.IMAGE),
    )
    val unknown = model("unknown", input = emptySet(), output = emptySet())
    val catalog = listOf(text, specialist, unknown)
    val options = cloudPickerFilterOptions(catalog)

    assertEquals(
      listOf("Availability", "Pricing", "Capabilities"),
      options.keys.map { it.label() },
    )
    assertEquals(listOf("Analysis", "Editing", "Generation", "Embedding"),
      options.getValue(CloudPickerFilterCategory.CAPABILITIES).map { it.label })
    assertEquals(catalog.map { it.id }.toSet(),
      filterAndSortCloudModels(catalog, defaultCloudPickerFilterState()).map { it.id }.toSet())
    assertTrue(specialist.operationEvidenceModelIdentity == "${specialist.provider}:${specialist.id}")
  }

  @Test
  fun capabilityFilterUsesPositiveExactModelAndAdapterEvidenceAndOrsSelectedGroups() {
    val text = model("text")
    val imageAnalysis = model(
      "image-analysis",
      compatibility = CloudChatCompatibility.SPECIALIZED,
      type = CloudModelType.IMAGE,
      input = setOf(ModelModality.TEXT, ModelModality.IMAGE),
    )
    val imageGenerationWithoutAdapter = model(
      "image-generation",
      compatibility = CloudChatCompatibility.SPECIALIZED,
      type = CloudModelType.IMAGE,
      input = setOf(ModelModality.TEXT),
      output = setOf(ModelModality.IMAGE),
    )
    val unknown = model("unknown", input = emptySet(), output = emptySet())
    val catalog = listOf(text, imageAnalysis, imageGenerationWithoutAdapter, unknown)
    val analysis = option(catalog, CloudPickerFilterCategory.CAPABILITIES, "ANALYSIS")
    val editing = option(catalog, CloudPickerFilterCategory.CAPABILITIES, "EDITING")
    val generation = option(catalog, CloudPickerFilterCategory.CAPABILITIES, "GENERATION")

    assertEquals(setOf("text", "image-analysis"),
      filterAndSortCloudModels(catalog, selected(analysis)).map { it.id }.toSet())
    assertEquals(setOf("text", "image-analysis"),
      filterAndSortCloudModels(catalog, selected(generation)).map { it.id }.toSet())
    assertTrue(filterAndSortCloudModels(catalog, selected(editing)).isEmpty())
    assertEquals(setOf("text", "image-analysis"),
      filterAndSortCloudModels(catalog, selected(analysis, generation)).map { it.id }.toSet())
    // Provider/model modality claims alone cannot make incomplete Gallery image generation appear supported.
    assertFalse(filterAndSortCloudModels(catalog, selected(generation)).any { it.id == "image-generation" })
    assertFalse(filterAndSortCloudModels(catalog, selected(analysis)).any { it.id == "unknown" })
  }

  @Test
  fun availabilityAndPricingAreIndependentAndSelectionsOrWithinCategory() {
    val availableFree = model("available-free", pricingClass = PricingClass.FREE)
    val unavailablePaid = model("unavailable-paid", availability = CloudModelAvailability.UNAVAILABLE,
      pricingClass = PricingClass.PAID, compatibility = CloudChatCompatibility.SPECIALIZED)
    val unknownAvailability = model("unknown-availability", availability = CloudModelAvailability.UNKNOWN,
      pricingClass = PricingClass.UNKNOWN)
    val catalog = listOf(availableFree, unavailablePaid, unknownAvailability)
    val availability = cloudPickerFilterOptions(catalog).getValue(CloudPickerFilterCategory.AVAILABILITY)
    val pricing = cloudPickerFilterOptions(catalog).getValue(CloudPickerFilterCategory.PRICING)
    val available = availability.single { it.value == "AVAILABLE" }
    val unavailable = availability.single { it.value == "UNAVAILABLE" }
    val free = pricing.single { it.value == "FREE" }
    val paid = pricing.single { it.value == "PAID" }

    assertEquals(listOf("available-free"), filterAndSortCloudModels(catalog, selected(available)).map { it.id })
    assertEquals(listOf("unavailable-paid"), filterAndSortCloudModels(catalog, selected(unavailable)).map { it.id })
    assertEquals(setOf("available-free", "unavailable-paid"),
      filterAndSortCloudModels(catalog, selected(available, unavailable)).map { it.id }.toSet())
    assertEquals(listOf("available-free"), filterAndSortCloudModels(catalog, selected(available, free)).map { it.id })
    val paidToggle = toggleCloudPickerFilter(selected(free), paid)
    assertEquals(selected(free), paidToggle)
    assertEquals(setOf("available-free"),
      filterAndSortCloudModels(catalog, paidToggle).map { it.id }.toSet())
    assertEquals("Unknown", availability.single { it.value == "UNKNOWN" }.label)
  }

  @Test
  fun searchSortAndClearSelectionsReevaluateOriginalCatalogue() {
    val catalog = listOf(
      model("alpha", name = "Alpha", pricingClass = PricingClass.FREE),
      model("bravo", name = "Bravo", pricingClass = PricingClass.PAID),
      model("charlie", name = "Charlie", availability = CloudModelAvailability.UNAVAILABLE),
    )
    val available = option(catalog, CloudPickerFilterCategory.AVAILABILITY, "AVAILABLE")
    val filtered = selected(available).copy(query = "a", sortOrder = CloudPickerSortOrder.Z_TO_A)
    assertEquals(listOf("bravo", "alpha"), filterAndSortCloudModels(catalog, filtered).map { it.id })
    assertEquals(listOf("alpha", "bravo", "charlie"),
      filterAndSortCloudModels(catalog, CloudPickerFilterState()).map { it.id })
    assertEquals(emptyList<String>(), filterAndSortCloudModels(catalog, filtered.copy(query = "missing")).map { it.id })
  }

  @Test
  fun pickerViewStateRetainsCapabilitySelectionAndExpandedSection() {
    val catalog = listOf(model("alpha"))
    val capability = option(catalog, CloudPickerFilterCategory.CAPABILITIES, "ANALYSIS")
    val savedFilterState = selected(capability).copy(query = "alp", sortOrder = CloudPickerSortOrder.Z_TO_A)
    val holder = CloudModelPickerUiStateHolder(
      CloudModelPickerUiState(
        filterState = savedFilterState,
        filterSectionExpanded = true,
        expandedCategories = setOf(CloudPickerFilterCategory.CAPABILITIES),
      ),
    )

    assertEquals(savedFilterState, holder.state.filterState)
    assertTrue(holder.state.filterSectionExpanded)
    assertEquals(setOf(CloudPickerFilterCategory.CAPABILITIES), holder.state.expandedCategories)
  }
}
