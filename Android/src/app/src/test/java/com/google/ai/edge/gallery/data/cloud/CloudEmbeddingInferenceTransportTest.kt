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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudEmbeddingInferenceTransportTest {
  @Test
  fun geminiEmbeddingAdapterRemainsFailClosedUntilTransportTestsAreAccepted() {
    val adapter = GalleryAdapterRegistry.default.contract(
      CloudProvider.GEMINI_DEVELOPER,
      "text-embedding",
    )
    val route = ProviderOperationRegistry.default.definition(
      CloudProvider.GEMINI_DEVELOPER,
      "text-embedding",
    )

    assertNotNull(adapter)
    assertNotNull(route)
    assertEquals("https://generativelanguage.googleapis.com/v1beta/models/{model}:embedContent", route?.endpointTemplate)
    assertTrue(adapter?.testCoverage?.any { it == GalleryAdapterTestCase.GEMINI_EMBEDDING_JSON } == true)
    assertEquals(GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED, adapter?.implementationStatus)
    assertFalse(adapter?.completeAndTested == true)
  }

  @Test
  fun multimodalEmbeddingRoutesAreDeclaredButRemainPartiallyImplemented() {
    val geminiOperations = listOf("image-embedding", "audio-embedding", "video-embedding", "document-embedding")
    geminiOperations.forEach { operationId ->
      val route = ProviderOperationRegistry.default.definition(
        CloudProvider.GEMINI_DEVELOPER,
        operationId,
      )
      val adapter = GalleryAdapterRegistry.default.contract(
        CloudProvider.GEMINI_DEVELOPER,
        operationId,
      )
      assertNotNull(route)
      assertNotNull(adapter)
      assertEquals(GalleryAdapterImplementationStatus.PARTIALLY_IMPLEMENTED, adapter?.implementationStatus)
      assertFalse(adapter?.completeAndTested == true)
    }

    assertNotNull(ProviderOperationRegistry.default.definition(
      CloudProvider.OPENROUTER,
      "image-embedding",
    ))
    assertNotNull(GalleryAdapterRegistry.default.contract(
      CloudProvider.OPENROUTER,
      "image-embedding",
    ))
  }

  @Test
  fun openRouterEmbeddingAdapterRemainsFailClosedUntilTransportTestsAreAccepted() {
    val adapter = GalleryAdapterRegistry.default.contract(
      CloudProvider.OPENROUTER,
      "text-embedding",
    )
    val route = ProviderOperationRegistry.default.definition(
      CloudProvider.OPENROUTER,
      "text-embedding",
    )

    assertNotNull(adapter)
    assertNotNull(route)
    assertEquals("https://openrouter.ai/api/v1/embeddings", route?.endpointTemplate)
    assertTrue(adapter?.testCoverage?.any { it == GalleryAdapterTestCase.OPENROUTER_EMBEDDING_JSON } == true)
    assertEquals(GalleryAdapterImplementationStatus.IMPLEMENTED_NOT_FULLY_TESTED, adapter?.implementationStatus)
    assertFalse(adapter?.completeAndTested == true)
  }
}
