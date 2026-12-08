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
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudCatalogCapabilityNormalizationTest {
  @Test
  fun geminiStreamingRequiresTheStreamingGenerationMethod() {
    assertEquals(CapabilitySupport.SUPPORTED, geminiStreamingSupport(setOf("generateContent", "streamGenerateContent")))
    assertEquals(CapabilitySupport.UNSUPPORTED, geminiStreamingSupport(setOf("generateContent")))
    assertEquals(CapabilitySupport.UNKNOWN, geminiStreamingSupport(emptySet()))
  }

  @Test
  fun geminiChatEligibilityRequiresGenerateContent() {
    assertEquals(CloudModelAvailability.AVAILABLE, geminiChatAvailability(setOf("generateContent")))
    assertEquals(CloudModelAvailability.UNAVAILABLE, geminiChatAvailability(setOf("embedContent")))
    assertEquals(CloudModelAvailability.UNKNOWN, geminiChatAvailability(emptySet()))
  }

  @Test
  fun pickerOnlyOffersExplicitlyReportedMediaInputs() {
    assertTrue(CloudModelCapabilities().attachmentMimeTypes().isEmpty())
    assertTrue(CloudModelCapabilities(inputModalities = setOf(ModelModality.TEXT)).attachmentMimeTypes().isEmpty())
    assertEquals(
      listOf("image/*", "video/*"),
      CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.VIDEO),
        outputModalities = setOf(ModelModality.AUDIO),
      ).attachmentMimeTypes(),
    )
  }

  @Test
  fun defaultCloudCapabilitiesDoNotInventTextModalities() {
    val capabilities = CloudModelCapabilities()
    assertTrue(capabilities.inputModalities.isEmpty())
    assertTrue(capabilities.outputModalities.isEmpty())
  }

  @Test
  fun omittedOpenRouterModalitiesRemainUnknownInsteadOfDefaultingToText() {
    assertTrue(parseCloudModelModalities(emptySet()).isEmpty())
    assertEquals(setOf(ModelModality.TEXT, ModelModality.IMAGE),
      parseCloudModelModalities(setOf("text", "image")))
    assertFalse(parseCloudModelModalities(setOf("image")).contains(ModelModality.TEXT))
  }

  @Test
  fun geminiFunctionCallingRemainsUnknownWhenCatalogOmitsCapabilityMetadata() {
    assertEquals(CapabilitySupport.UNKNOWN, geminiFunctionCallingSupport("gemini-2.5-flash"))
    assertEquals(CapabilitySupport.UNKNOWN, geminiFunctionCallingSupport("gemini-2.0-flash"))
    assertEquals(CapabilitySupport.UNKNOWN, geminiFunctionCallingSupport("gemma-3-4b-it"))
  }

  @Test
  fun openRouterChatEligibilityRequiresReportedTextInputAndOutput() {
    assertEquals(
      CloudModelAvailability.AVAILABLE,
      openRouterChatAvailability(setOf(ModelModality.TEXT, ModelModality.IMAGE), setOf(ModelModality.TEXT)),
    )
    assertEquals(
      CloudModelAvailability.UNAVAILABLE,
      openRouterChatAvailability(setOf(ModelModality.IMAGE), setOf(ModelModality.TEXT)),
    )
    assertEquals(
      CloudModelAvailability.UNAVAILABLE,
      openRouterChatAvailability(setOf(ModelModality.TEXT), setOf(ModelModality.AUDIO)),
    )
    assertEquals(
      CloudModelAvailability.UNKNOWN,
      openRouterChatAvailability(emptySet(), setOf(ModelModality.TEXT)),
    )
    assertEquals(
      CloudModelAvailability.UNKNOWN,
      openRouterChatAvailability(setOf(ModelModality.TEXT), emptySet()),
    )
  }

  @Test
  fun refreshGenerationRejectsOldKeysAndAcceptsOnlyTheCurrentCredential() {
    assertTrue(isCloudCatalogRefreshCurrent(3L, 3L, "current", "current"))
    assertFalse(isCloudCatalogRefreshCurrent(2L, 3L, "old", "current"))
    assertFalse(isCloudCatalogRefreshCurrent(3L, 3L, "current", null))
  }

  @Test
  fun catalogResponseIsDiscardedWhenCredentialWasChangedOrRemoved() {
    assertTrue(isCloudCatalogCredentialCurrent("same-key", "same-key"))
    assertFalse(isCloudCatalogCredentialCurrent("old-key", "new-key"))
    assertFalse(isCloudCatalogCredentialCurrent("old-key", null))
  }
}
