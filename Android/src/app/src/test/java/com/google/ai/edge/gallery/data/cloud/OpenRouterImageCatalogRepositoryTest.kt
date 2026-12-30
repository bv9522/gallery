package com.google.ai.edge.gallery.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenRouterImageCatalogRepositoryTest {
  @Test
  fun cacheRoundTripPreservesModelEndpointAndPerImagePricing() {
    val original = OpenRouterImageCatalogSnapshot(
      retrievedAtEpochMillis = 1234L,
      totalCount = 1,
      models = listOf(
        OpenRouterImageModel(
          id = "vendor/image-model",
          name = "Image Model",
          description = "Image generation and editing",
          inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE),
          outputModalities = setOf(ModelModality.IMAGE),
          supportedParameters = setOf("input_references", "response_format"),
          maxReferenceImages = 4,
          endpointPath = "/api/v1/images/models/vendor/image-model/endpoints",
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
            ),
          ),
        ),
      ),
    )

    val restored = original.toImageCatalogCacheJson().toOpenRouterImageCatalogSnapshot()
    assertEquals(original.totalCount, restored.totalCount)
    assertEquals(original.models, restored.models)
    assertEquals(original.sourceUrl, restored.sourceUrl)
    assertTrue(restored.isStale)
  }

  @Test
  fun cacheRejectsIncompleteModelLists() {
    val invalid = """
      {"schemaVersion":1,"retrievedAtEpochMillis":1,"totalCount":2,"sourceUrl":"$OPENROUTER_IMAGE_MODELS_URL","models":[]}
    """.trimIndent()
    assertTrue(runCatching { invalid.toOpenRouterImageCatalogSnapshot() }.isFailure)
  }
}
