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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudEmbeddingModelCatalogRepositoryTest {
  @Test
  fun parsesDedicatedEmbeddingCatalogWithoutTreatingItAsChatCatalog() {
    val page = parseOpenRouterEmbeddingCatalogPage(
      body = """
        {
          "data": [{
            "id": "openai/text-embedding-3-small",
            "canonical_slug": "openai/text-embedding-3-small",
            "name": "Text Embedding 3 Small",
            "description": "Text embedding model",
            "context_length": 8192,
            "created": 1692901234,
            "architecture": {
              "input_modalities": ["text"],
              "output_modalities": ["embeddings"],
              "modality": "text->embeddings"
            },
            "endpoints": ["/api/v1/embeddings"],
            "supported_parameters": [],
            "pricing": {
              "prompt": "0.00000002",
              "completion": "0",
              "request": "0",
              "image": "0"
            }
          }],
          "total_count": 1
        }
      """.trimIndent(),
      observedAtEpochMillis = 1234L,
    )

    val model = page.models.single()
    assertEquals(1, page.totalCount)
    assertEquals("openai/text-embedding-3-small", model.id)
    assertEquals(setOf(ModelModality.TEXT), model.inputModalities)
    assertEquals(setOf(ModelModality.EMBEDDING), model.outputModalities)
    assertEquals(setOf("/api/v1/embeddings"), model.endpoints)
    assertEquals(PricingClass.PAID, model.pricing.classification)
    assertEquals(0.02, model.pricing.inputUsdPerMillionTokens!!, 0.0000001)
    assertEquals(8192L, model.contextLength)
    assertTrue(!model.pricing.otherRatesJson.orEmpty().contains("\"prompt\""))
    assertTrue(!model.pricing.otherRatesJson.orEmpty().contains("\"completion\""))
  }

  @Test
  fun catalogProjectionCreatesExactSemanticEvidenceWithoutMakingAdapterEligible() {
    val page = parseOpenRouterEmbeddingCatalogPage(
      body = """
        {
          "data": [{
            "id": "provider/multimodal-embed",
            "name": "Multimodal Embed",
            "context_length": 8192,
            "architecture": {
              "input_modalities": ["text", "image"],
              "output_modalities": ["embeddings"]
            },
            "endpoints": ["/api/v1/embeddings"],
            "supported_parameters": ["dimensions"],
            "pricing": {"prompt": "0.00000002", "completion": "0"}
          }],
          "total_count": 1
        }
      """.trimIndent(),
      observedAtEpochMillis = System.currentTimeMillis(),
    )
    val model = page.models.single().toCloudModel()
    val engine = CloudCapabilityDiscoveryEngine()

    val text = engine.discover(model, "text-embedding")
    val image = engine.discover(model, "image-embedding")

    assertEquals(CloudEvidenceStatus.VERIFIED, text.modelCapability.status)
    assertEquals(CloudEvidenceStatus.VERIFIED, text.providerOperation.status)
    assertEquals(CloudEvidenceStatus.VERIFIED, image.modelCapability.status)
    assertEquals(CloudEvidenceStatus.VERIFIED, image.providerOperation.status)
    assertTrue(!text.eligible)
    assertTrue(!image.eligible)
  }

  @Test
  fun rejectsCatalogRowsWithoutEmbeddingEndpointOrEmbeddingOutput() {
    val body = """
      {
        "data": [{
          "id": "provider/not-an-embedding-model",
          "name": "Not an embedding model",
          "architecture": {
            "input_modalities": ["text"],
            "output_modalities": ["text"]
          },
          "endpoints": ["/api/v1/chat/completions"],
          "pricing": {"prompt": "0", "completion": "0"}
        }],
        "total_count": 1
      }
    """.trimIndent()

    val failure = runCatching {
      parseOpenRouterEmbeddingCatalogPage(body, 1234L)
    }.exceptionOrNull()

    assertTrue(failure is CloudProviderException)
  }
}
