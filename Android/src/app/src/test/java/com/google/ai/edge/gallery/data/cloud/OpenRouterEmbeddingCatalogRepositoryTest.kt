package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenRouterEmbeddingCatalogRepositoryTest {
  @Test
  fun cacheRoundTripPreservesDedicatedCatalogAndRejectsIncompleteSnapshots() {
    val original = OpenRouterEmbeddingCatalogSnapshot(
      retrievedAtEpochMillis = 1234L,
      totalCount = 1,
      models = listOf(
        OpenRouterEmbeddingModel(
          id = "vendor/embed",
          canonicalSlug = "vendor/embed-v1",
          name = "Embedding model",
          description = "Text embeddings",
          contextLength = 8192L,
          providerInputModalities = setOf(EmbeddingModality.TEXT, EmbeddingModality.IMAGE),
          promptPricePerToken = "0.0000001",
          endpointPaths = setOf("/api/v1/embeddings"),
        ),
      ),
    )
    val restored = original.toEmbeddingCacheJson().toOpenRouterEmbeddingSnapshot()
    assertEquals(original.totalCount, restored.totalCount)
    assertEquals(original.models, restored.models)
    assertTrue(restored.isStale)
    org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
      """{"schemaVersion":1,"retrievedAtEpochMillis":1,"totalCount":2,"models":[]}"""
        .toOpenRouterEmbeddingSnapshot()
    }
  }
}
