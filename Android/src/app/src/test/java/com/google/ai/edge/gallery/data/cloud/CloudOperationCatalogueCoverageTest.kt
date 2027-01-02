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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudOperationCatalogueCoverageTest {
  @Test
  fun everyLegacyOperationMapsToAStableCatalogueDefinition() {
    val catalogue = CloudOperationCatalogue.default

    CloudOperation.entries.forEach { operation ->
      assertNotNull(
        "Missing catalogue definition for ${operation.name} -> ${operation.catalogueOperationId()}",
        catalogue.get(operation.catalogueOperationId()),
      )
    }
  }

  @Test
  fun textEmbeddingIsDistinctFromDocumentAndMediaEmbeddings() {
    val catalogue = CloudOperationCatalogue.default

    assertNotNull(catalogue.get("text-embedding"))
    assertNotNull(catalogue.get("document-embedding"))
    assertNotNull(catalogue.get("image-embedding"))
    assertNotNull(catalogue.get("audio-embedding"))
    assertNotNull(catalogue.get("video-embedding"))
    assertEquals(
      CloudCapabilityGroup.EMBEDDING,
      catalogue.get("text-embedding")!!.pickerGroups.single(),
    )
  }

  @Test
  fun catalogueCoversEveryDeclaredMediaDomain() {
    val domains = CloudOperationCatalogue.default.all().map { it.domain }.toSet()

    assertTrue(domains.containsAll(CloudMediaDomain.entries))
    assertTrue(CloudOperationCatalogue.default.all().size >= 57)
  }
}
