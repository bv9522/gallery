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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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
  fun geminiCatalogAvailabilityRequiresEvidenceForTheRelevantProviderWorkflow() {
    assertEquals(
      CloudModelAvailability.AVAILABLE,
      geminiModelAvailability("gemini-3.1-pro-preview", setOf("generateContent"), true),
    )
    assertEquals(
      CloudModelAvailability.AVAILABLE,
      geminiModelAvailability("gemini-embedding-001", setOf("embedContent"), true),
    )
    assertEquals(
      CloudModelAvailability.UNKNOWN,
      geminiModelAvailability("future-model", emptySet(), false),
    )
    assertEquals(
      CloudModelAvailability.UNKNOWN,
      geminiModelAvailability("future-model", emptySet(), true),
    )
    assertEquals(
      CloudModelAvailability.UNKNOWN,
      geminiModelAvailability("future-model", setOf("countTokens"), true),
    )
    assertEquals(
      CloudModelAvailability.AVAILABLE,
      geminiModelAvailability("future-model", setOf("generateContent"), true),
    )
    assertEquals(
      CloudModelAvailability.UNKNOWN,
      geminiModelAvailability("gemini-3.1-pro-preview", setOf("embedContent"), true),
    )
    assertEquals(
      CloudModelAvailability.AVAILABLE,
      geminiModelAvailability("gemini-embedding-001", setOf("embedContent", "generateContent"), true),
    )
    assertEquals(
      CloudModelAvailability.UNKNOWN,
      geminiModelAvailability("gemini-embedding-001", setOf("generateContent"), true),
    )
    assertEquals(
      CloudModelAvailability.UNAVAILABLE,
      geminiModelAvailability("gemini-3.8-flash", emptySet(), true),
    )
    assertEquals(
      CloudModelAvailability.UNKNOWN,
      geminiModelAvailability("future-model", emptySet(), true),
    )
    assertEquals(
      CloudModelAvailability.UNKNOWN,
      geminiModelAvailability("gemini-3.8-flash", setOf("embedContent"), true),
    )
    assertEquals(
      CloudModelAvailability.AVAILABLE,
      geminiModelAvailability("gemini-3.1-flash-image", setOf("generateContent"), true),
    )
    assertEquals(
      CloudModelAvailability.UNAVAILABLE,
      geminiModelAvailability("gemini-2.0-flash", emptySet(), false),
    )
    assertEquals(CloudChatCompatibility.CHAT_COMPATIBLE, geminiChatCompatibility("gemini-2.5-flash", setOf("generateContent")))
    assertEquals(CloudChatCompatibility.SPECIALIZED, geminiChatCompatibility("gemini-embedding-001", setOf("embedContent")))
    assertEquals(CloudChatCompatibility.UNKNOWN, geminiChatCompatibility("future-model", emptySet()))
    assertEquals(CloudChatCompatibility.UNKNOWN, geminiChatCompatibility("future-model", setOf("generateContent")))
    assertEquals(CloudChatCompatibility.SPECIALIZED, geminiChatCompatibility("imagen-4.0-generate-001", setOf("generateContent")))
    // Image-capable Gemini models use the same generateContent transport and expose text
    // alongside image output, so they remain interactable through Gallery's text response UI.
    assertEquals(
      CloudChatCompatibility.CHAT_COMPATIBLE,
      geminiChatCompatibility("gemini-3.1-flash-image", setOf("generateContent")),
    )
    assertEquals(
      CloudChatCompatibility.SPECIALIZED,
      geminiChatCompatibility("gemini-3.1-flash-tts-preview", setOf("generateContent")),
    )
    assertEquals(
      CloudChatCompatibility.SPECIALIZED,
      geminiChatCompatibility("gemini-3.8-live", setOf("bidiGenerateContent")),
    )
    assertEquals(CloudChatCompatibility.CHAT_COMPATIBLE,
      geminiChatCompatibility("gemini-3.8-flash", setOf("generateContent")))
    assertEquals(CloudChatCompatibility.SPECIALIZED, geminiChatCompatibility("gemini-embedding-001", setOf("generateContent")))
    assertEquals(CloudChatCompatibility.UNKNOWN, geminiChatCompatibility("gemini-2.5-flash-preview", setOf("generateContent")))
    assertEquals(CloudModelType.MULTIMODAL, geminiModelType("gemini-2.5-flash"))
    assertEquals(CloudModelType.UNKNOWN, geminiModelType("gemini-2.5-flash-preview"))
    assertEquals("Flash", geminiModelSeries("gemini-2.5-flash-preview"))
    assertEquals(CloudModelType.EMBEDDING, geminiModelType("gemini-embedding-001"))
    assertEquals(CloudModelType.IMAGE, geminiModelType("imagen-4.0-generate-001"))
    assertEquals(CloudModelType.AUDIO, geminiModelType("lyria-3.5"))
    assertEquals(CloudModelType.SPECIALIZED, geminiModelType("gemini-4-live-translate"))
    assertEquals(CloudModelType.UNKNOWN, geminiModelType("gemini-unregistered-flash"))
    assertEquals(CloudModelType.MULTIMODAL, geminiModelType("gemini-3.8-flash"))
    assertEquals(setOf(ModelModality.EMBEDDING), geminiOutputModalities("gemini-embedding-001"))
    assertEquals(CloudModelType.VIDEO, geminiModelType("gemini-omni-1.2-flash"))
    assertEquals(setOf(ModelModality.VIDEO, ModelModality.AUDIO, ModelModality.TEXT),
      geminiOutputModalities("gemini-omni-1.2-flash"))
    assertEquals(
      CloudModelAvailability.UNAVAILABLE,
      geminiModelAvailability("imagen-4.0-generate-001", setOf("predict"), true),
    )
    assertEquals("Google's Gemini API documentation marks this exact model ID as shut down.",
      geminiAvailabilityNotes("imagen-4.0-generate-001", setOf("predict"), true))
    assertEquals("https://aistudio.google.com/docs/deprecations",
      geminiAvailabilitySourceUrl("imagen-4.0-generate-001", true))
    assertEquals(
      CloudModelAvailability.UNAVAILABLE,
      geminiModelAvailability("veo-3.1-generate-preview", setOf("predictLongRunning"), true),
    )
    assertEquals(
      CloudModelAvailability.AVAILABLE,
      geminiModelAvailability("gemini-2.5-flash-lite", setOf("generateContent"), true),
    )
    // These deprecated endpoints remain callable because Google automatically routes them
    // to successor models; provider-reported workflow methods remain the availability evidence.
    assertEquals(
      CloudModelAvailability.AVAILABLE,
      geminiModelAvailability("gemini-2.5-flash", setOf("generateContent"), true),
    )
    assertEquals(
      CloudModelAvailability.AVAILABLE,
      geminiModelAvailability("gemini-2.5-pro", setOf("generateContent"), true),
    )
    assertEquals(
      CloudModelAvailability.UNKNOWN,
      geminiModelAvailability("gemini-2.5-flash", emptySet(), false),
    )
    assertEquals(
      CloudModelAvailability.UNKNOWN,
      geminiModelAvailability("gemini-2.5-pro", emptySet(), false),
    )
    assertTrue(geminiAvailabilityNotes("gemini-2.5-flash", setOf("generateContent"), true)
      ?.contains("gemini-3.5-flash-lite") == true)
    assertTrue(geminiAvailabilityNotes("gemini-2.5-pro", setOf("generateContent"), true)
      ?.contains("gemini-3.8-flash") == true)
    assertEquals(
      CloudModelAvailability.AVAILABLE,
      geminiModelAvailability("gemini-3.5-live-translate-preview", setOf("bidiGenerateContent"), true),
    )
    assertEquals(
      CloudModelAvailability.UNKNOWN,
      geminiModelAvailability("lyria-3.5", setOf("generateContent"), true),
    )
    assertEquals(
      CloudModelAvailability.UNKNOWN,
      geminiModelAvailability("gemini-omni-1.2-flash", setOf("generateContent"), true),
    )
    assertEquals("https://aistudio.google.com/docs/models/gemini-3.1-pro-preview",
      geminiCapabilitySourceUrl("gemini-3.1-pro-preview"))
    assertEquals(
      "https://aistudio.google.com/api-reference/models/list-models",
      geminiAvailabilitySourceUrl("gemini-3.1-pro-preview", true),
    )
    assertEquals(null, geminiCapabilitySourceUrl("gemini-future-model"))
    assertEquals(
      CloudChatCompatibility.CHAT_COMPATIBLE,
      openRouterChatCompatibility("ordinary/chat-model", setOf(ModelModality.TEXT, ModelModality.IMAGE), setOf(ModelModality.TEXT)),
    )
    assertEquals(
      CloudChatCompatibility.SPECIALIZED,
      openRouterChatCompatibility("ordinary/image-output", setOf(ModelModality.TEXT), setOf(ModelModality.IMAGE)),
    )
  }

  @Test
  fun geminiFamilyLabelsAreBoundedAndMethodsRemainProviderReported() {
    assertEquals("Gemini Embedding", geminiModelFamily("gemini-embedding-001"))
    assertEquals("Imagen", geminiModelFamily("imagen-4.0-generate"))
    assertEquals("Veo", geminiModelFamily("veo-3.1-generate-preview"))
    assertEquals("Gemma", geminiModelFamily("gemma-3-4b-it"))
    assertEquals(null, geminiModelFamily("future-provider-model"))
  }

  @Test
  fun pickerOnlyOffersExplicitlyReportedMediaInputs() {
    assertTrue(CloudModelCapabilities().attachmentMimeTypes().isEmpty())
    assertTrue(CloudModelCapabilities(inputModalities = setOf(ModelModality.TEXT)).attachmentMimeTypes().isEmpty())
    assertEquals(
      listOf("application/pdf"),
      CloudModelCapabilities(inputModalities = setOf(ModelModality.FILE)).attachmentMimeTypes(),
    )
    assertEquals(
      listOf("image/*", "video/*", "application/pdf"),
      CloudModelCapabilities(
        inputModalities = setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.VIDEO, ModelModality.FILE),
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
    assertEquals(setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.FILE),
      parseCloudModelModalities(setOf("text", "image", "file")))
    assertFalse(parseCloudModelModalities(setOf("image")).contains(ModelModality.TEXT))
  }

  @Test
  fun geminiFunctionCallingUsesOnlyExplicitDocumentedModelIds() {
    assertEquals(CapabilitySupport.SUPPORTED, geminiFunctionCallingSupport("gemini-2.5-flash"))
    assertEquals(CapabilitySupport.SUPPORTED, geminiFunctionCallingSupport("gemini-2.0-flash"))
    assertEquals(CapabilitySupport.SUPPORTED, geminiFunctionCallingSupport("gemini-2.0-flash-lite"))
    assertEquals(CapabilitySupport.SUPPORTED, geminiFunctionCallingSupport("gemini-3.1-flash-lite"))
    assertEquals(CapabilitySupport.UNSUPPORTED, geminiFunctionCallingSupport("gemini-2.5-flash-image"))
    assertEquals(CapabilitySupport.UNKNOWN, geminiFunctionCallingSupport("imagen-4.0-generate-001"))
    assertEquals(CapabilitySupport.UNKNOWN, geminiFunctionCallingSupport("gemma-3-4b-it"))
  }

  @Test
  fun gemini38CapabilitiesMatchDocumentedThinkingAndFunctionCallingProfile() {
    assertEquals(CapabilitySupport.SUPPORTED, geminiFunctionCallingSupport("gemini-3.8-flash"))
    assertEquals(CapabilitySupport.SUPPORTED, geminiStructuredOutputSupport("gemini-3.8-flash"))
    assertEquals(
      setOf(CloudThinkingLevel.LOW, CloudThinkingLevel.MEDIUM, CloudThinkingLevel.HIGH),
      geminiThinkingLevels("gemini-3.8-flash"),
    )
    assertTrue(geminiThinkingLevels("gemini-future-model").isEmpty())
  }

  @Test
  fun geminiDocumentedInputsAndUnknownModelsRemainDistinct() {
    assertEquals(
      setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO, ModelModality.FILE),
      geminiInputModalities("gemini-3.1-pro-preview"),
    )
    assertEquals(
      setOf(ModelModality.TEXT),
      geminiInputModalities("imagen-4.0-generate-001"),
    )
    assertEquals(setOf(ModelModality.EMBEDDING), parseCloudModelModalities(setOf("embedding")))
    assertEquals(CloudModelType.EMBEDDING,
      openRouterModelType(setOf(ModelModality.TEXT), setOf(ModelModality.EMBEDDING)))
    assertEquals(CloudModelType.MULTIMODAL,
      openRouterModelType(setOf(ModelModality.TEXT, ModelModality.IMAGE), setOf(ModelModality.TEXT)))
    assertEquals(CloudModelType.TEXT,
      openRouterModelType(setOf(ModelModality.TEXT), setOf(ModelModality.TEXT)))
    // Text-in/text-out remains a conversational workflow when it also emits media.
    assertEquals(CloudModelType.MULTIMODAL,
      openRouterModelType(setOf(ModelModality.TEXT), setOf(ModelModality.TEXT, ModelModality.IMAGE)))
    assertEquals(CloudModelType.MULTIMODAL,
      openRouterModelType(setOf(ModelModality.TEXT), setOf(ModelModality.TEXT, ModelModality.AUDIO)))
    assertEquals(CloudModelType.MULTIMODAL,
      openRouterModelType(setOf(ModelModality.TEXT), setOf(ModelModality.TEXT, ModelModality.VIDEO)))
    // Media generation without text output remains specialized.
    assertEquals(CloudModelType.IMAGE,
      openRouterModelType(setOf(ModelModality.TEXT), setOf(ModelModality.IMAGE)))
    assertEquals(CloudModelType.AUDIO,
      openRouterModelType(setOf(ModelModality.TEXT), setOf(ModelModality.AUDIO)))
    assertEquals(CloudModelType.VIDEO,
      openRouterModelType(setOf(ModelModality.TEXT), setOf(ModelModality.VIDEO)))
    // Media input with text output is a multimodal conversation, not a media-only processor.
    assertEquals(CloudModelType.MULTIMODAL,
      openRouterModelType(setOf(ModelModality.IMAGE), setOf(ModelModality.TEXT)))
    assertEquals(CloudModelType.MULTIMODAL,
      openRouterModelType(setOf(ModelModality.AUDIO), setOf(ModelModality.TEXT)))
    assertEquals(CloudModelType.UNKNOWN,
      openRouterModelType(emptySet(), emptySet()))
    assertEquals(setOf(ModelModality.IMAGE), geminiOutputModalities("imagen-4.0-generate-001"))
    assertEquals(setOf(ModelModality.AUDIO), geminiOutputModalities("gemini-3.1-flash-tts-preview"))
    assertEquals(
      setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO),
      geminiInputModalities("gemini-2.0-flash"),
    )
    assertTrue(geminiInputModalities("gemini-future-model").isEmpty())
    assertEquals(CapabilitySupport.UNKNOWN, geminiFunctionCallingSupport("gemini-future-model"))
  }

  @Test
  fun openRouterChatCompatibilityRequiresChatTextWithOptionalGalleryMediaModalities() {
    // Gallery always sends a text prompt, but any supported media inputs can accompany it.
    listOf(
      setOf(ModelModality.TEXT),
      setOf(ModelModality.TEXT, ModelModality.IMAGE),
      setOf(ModelModality.TEXT, ModelModality.AUDIO),
      setOf(ModelModality.TEXT, ModelModality.VIDEO),
      setOf(ModelModality.TEXT, ModelModality.FILE),
      setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO, ModelModality.FILE),
    ).forEach { inputs ->
      assertEquals(
        inputs.toString(),
        CloudChatCompatibility.CHAT_COMPATIBLE,
        openRouterChatCompatibility("ordinary/chat-model", inputs, setOf(ModelModality.TEXT)),
      )
    }
    // Extra generated media is harmless when the adapter also receives text output.
    assertEquals(
      CloudChatCompatibility.CHAT_COMPATIBLE,
      openRouterChatCompatibility(
        "ordinary/chat-model",
        setOf(ModelModality.TEXT, ModelModality.IMAGE),
        setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO),
      ),
    )
    // Gallery does not yet submit media-only prompts or render media-only model responses.
    assertEquals(
      CloudChatCompatibility.SPECIALIZED,
      openRouterChatCompatibility("ordinary/image-input", setOf(ModelModality.IMAGE), setOf(ModelModality.TEXT)),
    )
    assertEquals(
      CloudChatCompatibility.SPECIALIZED,
      openRouterChatCompatibility("ordinary/image-output", setOf(ModelModality.TEXT), setOf(ModelModality.IMAGE)),
    )
    assertEquals(
      CloudChatCompatibility.SPECIALIZED,
      openRouterChatCompatibility("ordinary/audio-output", setOf(ModelModality.TEXT), setOf(ModelModality.AUDIO)),
    )
    assertEquals(
      CloudChatCompatibility.SPECIALIZED,
      openRouterChatCompatibility("ordinary/audio-model", setOf(ModelModality.AUDIO), setOf(ModelModality.AUDIO)),
    )
    assertEquals(
      CloudChatCompatibility.SPECIALIZED,
      openRouterChatCompatibility("ordinary/embedding-model", setOf(ModelModality.EMBEDDING), setOf(ModelModality.EMBEDDING)),
    )
    assertEquals(
      CloudChatCompatibility.UNKNOWN,
      openRouterChatCompatibility("ordinary/unknown-model", emptySet(), emptySet()),
    )
  }

  @Test
  fun openRouterTaskSpecificModelsNeverBecomeOrdinaryChatFromModalitiesAlone() {
    listOf(
      "inference-net/schematron-v2-small",
      "inference-net/schematron-v2-turbo",
      "openai/gpt-oss-safeguard-20b",
      "meta-llama/llama-guard-4-12b",
    ).forEach { modelId ->
      assertEquals(
        CloudModelType.SPECIALIZED,
        openRouterModelType(modelId, setOf(ModelModality.TEXT), setOf(ModelModality.TEXT)),
      )
      assertEquals(
        CloudChatCompatibility.SPECIALIZED,
        openRouterChatCompatibility(modelId, setOf(ModelModality.TEXT), setOf(ModelModality.TEXT)),
      )
    }
    assertEquals(
      CloudChatCompatibility.CHAT_COMPATIBLE,
      openRouterChatCompatibility("ordinary/chat-model", setOf(ModelModality.TEXT), setOf(ModelModality.TEXT)),
    )
  }

  @Test
  fun modelTypeSeparatesTextChatMultimodalAndTaskSpecificGeneration() {
    assertEquals(CloudModelType.MULTIMODAL, geminiModelType("gemini-2.5-flash"))
    assertEquals(CloudModelType.IMAGE, geminiModelType("imagen-4.0-generate-001"))
    assertEquals(CloudModelType.VIDEO, geminiModelType("veo-3.1-generate-preview"))
    assertEquals(CloudModelType.AUDIO, geminiModelType("gemini-3.1-flash-tts-preview"))
    assertEquals(CloudModelType.EMBEDDING, geminiModelType("gemini-embedding-001"))
    assertEquals(CloudModelType.SPECIALIZED, geminiModelType("gemini-4-live-translate"))
    assertEquals(CloudModelType.SPECIALIZED, geminiModelType("aqa"))
    assertEquals(CloudModelType.SPECIALIZED, geminiModelType("gemini-3.1-flash-live-preview"))
    assertEquals(CloudModelType.SPECIALIZED, geminiModelType("gemini-3.8-live"))
    assertEquals(CloudModelType.SPECIALIZED, geminiModelType("gemini-3.8-live-extended-thinking"))
    assertEquals(CloudModelType.SPECIALIZED, geminiModelType("gemini-4-live"))
    assertEquals(CloudModelType.UNKNOWN, geminiModelType("gemini-unregistered-model"))

    assertEquals(
      CloudModelType.TEXT,
      openRouterModelType("openai/gpt-4.1-mini", setOf(ModelModality.TEXT), setOf(ModelModality.TEXT)),
    )
    assertEquals(
      CloudModelType.MULTIMODAL,
      openRouterModelType("openai/gpt-4.1", setOf(ModelModality.TEXT, ModelModality.IMAGE), setOf(ModelModality.TEXT)),
    )
    assertEquals(
      CloudModelType.SPECIALIZED,
      openRouterModelType("qwen/qwen3-coder", setOf(ModelModality.TEXT), setOf(ModelModality.TEXT)),
    )
    assertEquals(
      CloudModelType.SPECIALIZED,
      openRouterModelType("qwen/qwen3-coder:free", setOf(ModelModality.TEXT), setOf(ModelModality.TEXT)),
    )
    assertEquals(
      CloudModelType.UNKNOWN,
      openRouterModelType("unknown/vendor-model", emptySet(), emptySet()),
    )
    listOf(
      "scaledown/toolcall:free", "scaledown/summarize", "scaledown/extract",
      "tencent/hy-mt2-1.8b", "tencent/hy-mt2-30b-a3b", "tencent/hy-mt2-7b",
      "relace/relace-search", "perplexity/sonar-pro-search", "perplexity/sonar-deep-research",
      "openrouter/auto", "openrouter/auto-code", "openrouter/auto-beta", "openrouter/fusion",
      "openrouter/pareto-code", "openrouter/free", "typesafe/jev-router", "nvidia/switchyard",
    ).forEach { id ->
      assertEquals(id, CloudModelType.SPECIALIZED,
        openRouterModelType(id, setOf(ModelModality.TEXT), setOf(ModelModality.TEXT)))
    }
  }

  @Test
  fun cachedCatalogReappliesExactSeriesAliasesAndTaskSpecificModelTypes() {
    val cached = """
      {
        "cacheSchemaVersion": 2,
        "models": [
          {
            "id": "qwen/qwen3-coder",
            "displayName": "Qwen3 Coder",
            "modelType": "TEXT",
            "chatCompatibility": "CHAT_COMPATIBLE",
            "modelSeries": null,
            "capabilities": {
              "inputModalities": ["TEXT"],
              "outputModalities": ["TEXT"]
            }
          },
          {
            "id": "inference-net/schematron-v2-small",
            "displayName": "Schematron V2 Small",
            "modelType": "MULTIMODAL",
            "chatCompatibility": "CHAT_COMPATIBLE",
            "capabilities": {
              "inputModalities": ["TEXT"],
              "outputModalities": ["TEXT"]
            }
          },
          {
            "id": "nvidia/recorded-model",
            "displayName": "Nemotron 3.5 Super VL",
            "modelType": "SPECIALIZED",
            "modelSeries": null
          }
        ]
      }
    """.trimIndent()

    val models = cached.toCloudCatalogSnapshot(CloudProvider.OPENROUTER).models
    assertEquals(CloudModelType.SPECIALIZED, models.single { it.id == "qwen/qwen3-coder" }.modelType)
    assertEquals(CloudChatCompatibility.SPECIALIZED, models.single { it.id == "qwen/qwen3-coder" }.chatCompatibility)
    assertEquals(CloudChatCompatibility.SPECIALIZED,
      models.single { it.id == "inference-net/schematron-v2-small" }.chatCompatibility)
    assertEquals("Coder", models.single { it.id == "qwen/qwen3-coder" }.modelSeries)
    assertEquals("Super", models.single { it.id == "nvidia/recorded-model" }.modelSeries)
  }

  @Test
  fun cachedCatalogPreservesExactRegistryIdentityAndFieldObservationTimestamps() {
    val observedAt = System.currentTimeMillis()
    val metadata = CloudRegistryPickerMetadata(
      stableRecordId = "cache-evidence-round-trip",
      exactModelId = "vendor/exact-model",
      confidence = "HIGH",
      reviewStatus = "ACCEPTED",
      catalogListingState = "LISTED",
      providerApiCapabilitiesJson = """{"api_methods":["/api/v1/chat/completions"],"supported_parameters":["max_tokens"]}""",
      galleryAdapterSupport = "NOT_TESTED",
      accountAccess = "NOT_TESTED_ACCOUNT_ACCESS",
      observedAtEpochMillis = observedAt,
      fieldEvidence = mapOf(
        "canonical_model_id" to CloudRegistryFieldEvidence(
          "EXACT_SNAPSHOT_ID", "HIGH", listOf("https://example.invalid/model"), "Exact ID", observedAt,
        ),
        "supported_parameters_and_endpoints" to CloudRegistryFieldEvidence(
          "OPENROUTER_CURRENT_CATALOG", "HIGH", listOf("https://openrouter.ai/api/v1/models"), "Current route", observedAt,
        ),
      ),
      unresolvedFields = emptySet(),
    )
    val encoded = metadata.toCacheJsonObject("vendor/exact-model")
    val restored = (Json.parseToJsonElement(encoded.toString()) as JsonObject)
      .toRegistryPickerMetadata()

    assertEquals("vendor/exact-model", restored.exactModelId)
    assertEquals(observedAt, restored.fieldEvidence["canonical_model_id"]?.observedAtEpochMillis)
    assertEquals(observedAt, restored.fieldEvidence["supported_parameters_and_endpoints"]?.observedAtEpochMillis)
    assertEquals(metadata.providerApiCapabilitiesJson, restored.providerApiCapabilitiesJson)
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
