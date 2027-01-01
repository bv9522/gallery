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

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.json.JSONObject
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudModelCatalogCacheProjectionInstrumentedTest {
  private fun rawSnapshot(model: CloudModel = CloudModel(
    provider = CloudProvider.GEMINI_DEVELOPER,
    id = "models/cache-test",
    displayName = "Provider model",
  )) = CloudCatalogSnapshot(
    provider = CloudProvider.GEMINI_DEVELOPER,
    models = listOf(model),
    fetchedAtEpochMillis = 100,
  )

  private fun registryRecord(series: String, observedAt: Long = 200) = CloudRegistryRecordInput(
    provider = CloudProvider.GEMINI_DEVELOPER,
    exactModelId = "models/cache-test",
    developerAttribution = "Curated developer",
    family = "Curated family",
    modelSeries = series,
    modelType = "TEXT",
    inputModalities = listOf("TEXT"),
    outputModalities = listOf("TEXT"),
    contextWindowTokens = 32_000,
    maximumOutputTokens = 4_000,
    streamingSupport = "SUPPORTED",
    functionCallingSupport = "UNKNOWN",
    structuredOutputSupport = "UNKNOWN",
    confidence = "HIGH",
    reviewStatus = "NO_UNRESOLVED_REVIEW_NOTE",
    observedAtEpochMillis = observedAt,
    metadata = CloudRegistryPickerMetadata(
      stableRecordId = "record-cache-test",
      confidence = "HIGH",
      reviewStatus = "NO_UNRESOLVED_REVIEW_NOTE",
      catalogListingState = "PRESENT",
      providerApiCapabilitiesJson = "{}",
      galleryAdapterSupport = "NOT_TESTED",
      accountAccess = "NOT_TESTED_ACCOUNT_ACCESS",
      observedAtEpochMillis = observedAt,
      fieldEvidence = mapOf(
        "developer" to CloudRegistryFieldEvidence("VERIFIED", "HIGH", listOf("https://example.test"), ""),
        "primary_task_and_experiences" to CloudRegistryFieldEvidence("VERIFIED", "HIGH", listOf("https://example.test"), ""),
        "modalities_context_api_methods" to CloudRegistryFieldEvidence("VERIFIED", "HIGH", listOf("https://example.test"), ""),
      ),
      unresolvedFields = emptySet(),
    ),
  )

  private fun cacheReload(snapshot: CloudCatalogSnapshot): CloudCatalogSnapshot =
    snapshot.toCacheJson().toCloudCatalogSnapshot(snapshot.provider)

  @Test
  fun cacheRoundTripPreservesIndependentFreeTierAndPricingEvidence() {
    val evidence = CloudFreeTierEvidence(
      availability = CloudFreeTierAvailability.AVAILABLE,
      qualification = "Eligible API projects only",
      sourceUrl = "https://example.test/pricing",
      observedAtEpochMillis = 1_800_000_000_000,
      confidence = "HIGH",
    )
    val pricing = CloudModelPricing(
      classification = PricingClass.PAID,
      inputUsdPerMillionTokens = 0.5,
      outputUsdPerMillionTokens = 1.0,
      sourceUrl = "https://example.test/pricing",
      observedAtEpochMillis = 1_800_000_000_000,
      freeTierEvidence = evidence,
      pricingMode = "PER_TOKEN_AND_MEDIA",
      currencyCode = "USD",
      otherRatesJson = """{"audio_per_second":0.0001}""",
      effectiveFrom = "2026-01-01",
      effectiveUntil = "2026-12-31",
      evidenceConfidence = "HIGH",
      sourceDetailsJson = """{"source":"preserved-verbatim","effective_date_range":"2026-01-01/2026-12-31"}""",
    )
    val original = rawSnapshot(model = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "models/cache-test",
      displayName = "Provider model",
      pricing = pricing,
    ))

    val serialized = original.toCacheJson()
    val reloaded = cacheReload(original).models.single().pricing

    assertEquals(4, JSONObject(serialized).getInt("cacheSchemaVersion"))
    assertEquals(PricingClass.PAID, reloaded.classification)
    assertEquals(CloudFreeTierAvailability.AVAILABLE, reloaded.freeTierEvidence.availability)
    assertEquals("Eligible API projects only", reloaded.freeTierEvidence.qualification)
    assertEquals(evidence.sourceUrl, reloaded.freeTierEvidence.sourceUrl)
    assertEquals(evidence.observedAtEpochMillis, reloaded.freeTierEvidence.observedAtEpochMillis)
    assertEquals(evidence.confidence, reloaded.freeTierEvidence.confidence)
    assertEquals("PER_TOKEN_AND_MEDIA", reloaded.pricingMode)
    assertEquals("USD", reloaded.currencyCode)
    assertEquals("""{"audio_per_second":0.0001}""", reloaded.otherRatesJson)
    assertEquals("2026-01-01", reloaded.effectiveFrom)
    assertEquals("2026-12-31", reloaded.effectiveUntil)
    assertEquals("HIGH", reloaded.evidenceConfidence)
    assertEquals(pricing.sourceDetailsJson, reloaded.sourceDetailsJson)
  }

  @Test
  fun olderCacheWithoutFreeTierFieldsDefaultsToUnknown() {
    val legacy = JSONObject(rawSnapshot(model = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "models/cache-test",
      displayName = "Provider model",
      pricing = CloudModelPricing(
        classification = PricingClass.PAID,
        inputUsdPerMillionTokens = 0.5,
      ),
    )).toCacheJson())
    legacy.put("cacheSchemaVersion", 3)
    legacy.optJSONArray("models")?.optJSONObject(0)?.optJSONObject("pricing")?.remove("freeTierEvidence")

    val reloaded = legacy.toString()
      .toCloudCatalogSnapshot(CloudProvider.GEMINI_DEVELOPER)
      .models.single().pricing

    assertEquals(PricingClass.PAID, reloaded.classification)
    assertEquals(CloudFreeTierAvailability.UNKNOWN, reloaded.freeTierEvidence.availability)
  }

  @Test
  fun registryFillsMissingProviderFieldAndCorrectionAppearsAfterCachedReload() {
    val rawProviderSnapshot = rawSnapshot()
    val projectedFlash = CloudRegistryPickerProjection.project(
      cacheReload(rawProviderSnapshot), listOf(registryRecord("Flash")),
    )
    assertEquals("Flash", projectedFlash.models.single().modelSeries)

    // The cached representation is raw provider data, not that Registry-derived projection.
    val reloadedProviderSnapshot = cacheReload(rawProviderSnapshot)
    assertNull(reloadedProviderSnapshot.models.single().modelSeries)
    assertNull(reloadedProviderSnapshot.models.single().registryMetadata)
    val projectedCorrection = CloudRegistryPickerProjection.project(
      reloadedProviderSnapshot, listOf(registryRecord("Pro")),
    )
    assertEquals("Pro", projectedCorrection.models.single().modelSeries)
  }

  @Test
  fun legacyProjectedCacheDropsAmbiguousRegistryFieldsInsteadOfTreatingThemAsProviderFacts() {
    val legacyCache = JSONObject(rawSnapshot().toCacheJson())
    legacyCache.remove("cacheSchemaVersion")
    val legacyModel = legacyCache.optJSONArray("models")?.optJSONObject(0)
      ?: error("Expected one cached model")
    legacyModel.put("providerAttribution", "Registry attribution")
      .put("family", "Registry family")
      .put("modelSeries", "Registry series")
      .put("modelType", CloudModelType.TEXT.name)
      .put("registryMetadata", JSONObject().put("stableRecordId", "legacy-registry-projection"))
    legacyModel.optJSONObject("capabilities")
      ?.put("inputModalities", org.json.JSONArray(listOf(ModelModality.TEXT.name)))
      ?.put("outputModalities", org.json.JSONArray(listOf(ModelModality.TEXT.name)))
      ?.put("streaming", CapabilitySupport.SUPPORTED.name)
      ?.put("functionCalling", CapabilitySupport.SUPPORTED.name)
      ?.put("structuredOutput", CapabilitySupport.SUPPORTED.name)
      ?.put("contextWindowTokens", 32_000)
      ?.put("maxOutputTokens", 4_000)

    val migratedLegacySnapshot = legacyCache.toString()
      .toCloudCatalogSnapshot(CloudProvider.GEMINI_DEVELOPER)
    val migratedModel = migratedLegacySnapshot.models.single()

    assertNull(migratedModel.providerAttribution)
    assertNull(migratedModel.family)
    assertNull(migratedModel.modelSeries)
    assertEquals(CloudModelType.UNKNOWN, migratedModel.modelType)
    assertNull(migratedModel.registryMetadata)
    assertNull(migratedModel.capabilities.contextWindowTokens)
    assertNull(migratedModel.capabilities.maxOutputTokens)
    assertEquals(emptySet<ModelModality>(), migratedModel.capabilities.inputModalities)
    assertEquals(CapabilitySupport.UNKNOWN, migratedModel.capabilities.streaming)
    assertEquals(CapabilitySupport.UNKNOWN, migratedModel.capabilities.functionCalling)
    assertEquals(CapabilitySupport.UNKNOWN, migratedModel.capabilities.structuredOutput)
  }

  @Test
  fun providerSuppliedValuesRemainAuthoritativeAfterCachedReload() {
    val rawProviderSnapshot = rawSnapshot().copy(
      models = listOf(rawSnapshot().models.single().copy(modelSeries = "Provider Flash")),
    )
    val projected = CloudRegistryPickerProjection.project(
      cacheReload(rawProviderSnapshot), listOf(registryRecord("Registry Pro")),
    )
    assertEquals("Provider Flash", projected.models.single().modelSeries)
  }

  @Test
  fun cachedCatalogKeepsCuratedClassificationButNotStaleCapabilities() {
    val snapshot = rawSnapshot(model = CloudModel(
      provider = CloudProvider.GEMINI_DEVELOPER,
      id = "models/cache-test",
      displayName = "Provider model",
      availability = CloudModelAvailability.AVAILABLE,
    ))

    val unavailable = projectCloudCatalogWithRegistryFallback(snapshot, registryInputs = null)
    val stale = projectCloudCatalogWithRegistryFallback(
      snapshot, listOf(registryRecord("Stale", observedAt = 99)),
    )

    assertEquals("models/cache-test", unavailable.models.single().id)
    assertEquals("Provider model", unavailable.models.single().displayName)
    assertEquals(CloudModelAvailability.AVAILABLE, unavailable.models.single().availability)
    assertEquals(CloudModelType.TEXT, stale.models.single().modelType)
    assertEquals("Stale", stale.models.single().modelSeries)
    assertNull(stale.models.single().capabilities.contextWindowTokens)
  }
}
