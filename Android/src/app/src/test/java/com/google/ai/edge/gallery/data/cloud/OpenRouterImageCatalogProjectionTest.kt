package com.google.ai.edge.gallery.data.cloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenRouterImageCatalogProjectionTest {
  @Test
  fun mergesDedicatedImageEvidenceWithoutDiscardingChatEndpointEvidence() {
    val existing = CloudModel(
      provider = CloudProvider.OPENROUTER,
      id = "vendor/shared-model",
      displayName = "Shared Model",
      providerCatalogObservedAtEpochMillis = 100L,
      pricing = CloudModelPricing(classification = PricingClass.UNKNOWN),
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT),
        outputModalities = setOf(ModelModality.TEXT),
      ),
      availability = CloudModelAvailability.AVAILABLE,
      capabilitySourceUrl = "https://openrouter.ai/api/v1/models",
      modelType = CloudModelType.TEXT,
      chatCompatibility = CloudChatCompatibility.CHAT_COMPATIBLE,
      registryMetadata = CloudRegistryPickerMetadata(
        stableRecordId = "registry:vendor/shared-model",
        exactModelId = "vendor/shared-model",
        confidence = "VERIFIED",
        reviewStatus = "VERIFIED",
        catalogListingState = "LISTED",
        providerApiCapabilitiesJson = """{"api_methods":["chat.completions"],"endpoints":["/api/v1/chat/completions"]}""",
        galleryAdapterSupport = "IMPLEMENTED",
        accountAccess = "UNKNOWN",
        observedAtEpochMillis = 100L,
        fieldEvidence = emptyMap(),
        unresolvedFields = emptySet(),
      ),
    )
    val snapshot = snapshot(isStale = false)
    val merged = OpenRouterImageCatalogProjection.mergeModels(listOf(existing), snapshot)

    assertEquals(2, merged.size)
    val enriched = merged.single { it.id == "vendor/shared-model" }
    assertTrue("Images API input must not be merged into Chat Completions capability evidence.",
      ModelModality.IMAGE !in enriched.capabilities.inputModalities)
    assertTrue("Images API output must not be merged into Chat Completions capability evidence.",
      ModelModality.IMAGE !in enriched.capabilities.outputModalities)
    assertTrue(ModelModality.TEXT in enriched.capabilities.outputModalities)
    assertEquals(PricingClass.PAID, enriched.pricing.classification)
    assertTrue(enriched.pricing.notes.orEmpty().contains("\$0.04 per image"))
    val apiJson = Json.parseToJsonElement(
      enriched.registryMetadata!!.providerApiCapabilitiesJson!!,
    ).jsonObject
    assertTrue(apiJson["api_methods"].toString().contains("chat.completions"))
    assertTrue("image_api" in apiJson)

    val imageOnly = merged.single { it.id == "vendor/image-only" }
    val generation = CloudCapabilityDiscoveryEngine().discover(
      imageOnly, CloudOperation.IMAGE_GENERATION,
    )
    assertEquals("Image-only models must use the dedicated Images API modality evidence.",
      CloudEvidenceStatus.VERIFIED, generation.modelCapability.status)
    assertEquals(CloudEvidenceStatus.VERIFIED, generation.providerOperation.status)
    val picker = CloudCapabilityDiscoveryEngine().discoverInterface(
      imageOnly, CloudGalleryInterface.ASK_IMAGE,
    )
    assertEquals(
      CloudEvidenceStatus.UNKNOWN,
      picker.operationResults.single {
        it.operation == CloudOperation.IMAGE_UNDERSTANDING
      }.modelCapability.status,
    )
    val editing = CloudCapabilityDiscoveryEngine().discover(
      imageOnly, CloudOperation.IMAGE_EDITING,
    )
    assertEquals(CloudEvidenceStatus.VERIFIED, editing.providerOperation.status)
    assertEquals(CloudModelType.IMAGE, imageOnly.modelType)
    assertEquals(CloudChatCompatibility.SPECIALIZED, imageOnly.chatCompatibility)
    assertEquals(PricingClass.PAID, imageOnly.pricing.classification)
    assertEquals("vendor/image-only", imageOnly.registryMetadata?.exactModelId)
  }

  @Test
  fun referenceOnlyProviderEndpointCannotBeAdvertisedAsImageEditing() {
    val base = imageModel("vendor/reference-only", "Reference Only")
    val referenceOnly = snapshot(isStale = false).copy(
      models = listOf(base.copy(
        providerEndpoints = listOf(
          base.providerEndpoints.single().copy(inputImageRole = "reference"),
        ),
      )),
    )
    val model = OpenRouterImageCatalogProjection.mergeModels(emptyList(), referenceOnly).single()
    val editing = CloudCapabilityDiscoveryEngine().discover(
      model, CloudOperation.IMAGE_EDITING,
    )
    assertEquals(CloudEvidenceStatus.UNSUPPORTED, editing.providerOperation.status)
    assertTrue(editing.providerOperation.explanation.contains("endpoint"))
  }

  @Test
  fun staleImageCatalogCannotPresentOldPerImagePricingAsCurrent() {
    val stale = snapshot(isStale = true)
    val model = OpenRouterImageCatalogProjection.mergeModels(emptyList(), stale)
      .single { it.id == "vendor/shared-model" }
    assertEquals(PricingClass.UNKNOWN, model.pricing.classification)
    val imageApi = Json.parseToJsonElement(
      model.registryMetadata!!.providerApiCapabilitiesJson!!,
    ).jsonObject["image_api"]!!.jsonObject
    assertTrue(imageApi["is_stale"]!!.jsonPrimitive.boolean)
  }

  private fun snapshot(isStale: Boolean) = OpenRouterImageCatalogSnapshot(
    retrievedAtEpochMillis = System.currentTimeMillis(),
    totalCount = 2,
    isStale = isStale,
    models = listOf(
      imageModel("vendor/shared-model", "Shared Model"),
      imageModel("vendor/image-only", "Image Only"),
    ),
  )

  private fun imageModel(id: String, name: String) = OpenRouterImageModel(
    id = id,
    name = name,
    description = "Image model",
    inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
    outputModalities = setOf(ModelModality.IMAGE),
    supportedParameters = setOf("input_references", "response_format"),
    maxReferenceImages = 4,
    endpointPath = "/api/v1/images/models/$id/endpoints",
    providerEndpoints = listOf(
      OpenRouterImageProviderEndpoint(
        providerName = "Example Provider",
        providerSlug = "example-provider",
        providerTag = "example-provider-tag",
        inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
        outputModalities = setOf(ModelModality.IMAGE),
        supportedParameters = setOf("input_references", "response_format"),
        maxReferenceImages = 4,
        supportsStreaming = false,
        prices = listOf(OpenRouterImagePrice("output_image", "image", 0.04)),
        inputImageRole = "edit",
        minReferenceImages = 1,
      ),
    ),
  )
}
