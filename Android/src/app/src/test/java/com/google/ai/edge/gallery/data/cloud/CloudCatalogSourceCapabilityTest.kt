/*
 * Copyright 2026 Google LLC
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.data.cloud

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudCatalogSourceCapabilityTest {
  private val credentials = object : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String = "synthetic-key"
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }

  @Test
  fun geminiCatalogUsesDocumentedCapabilityProfileAndKeepsPricingUnknown() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"models":[{"name":"models/gemini-3.1-pro-preview","displayName":"Gemini 3.1 Pro Preview","supportedGenerationMethods":["generateContent","streamGenerateContent"],"inputTokenLimit":1048576,"outputTokenLimit":65536}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val model = GeminiCloudCatalogResolverSource(client, credentials)
        .retrieveForPicker("synthetic-key").toPickerCatalog().models.single()
      assertEquals("gemini-3.1-pro-preview", model.id)
      assertEquals(
        setOf(ModelModality.TEXT, ModelModality.IMAGE, ModelModality.AUDIO, ModelModality.VIDEO, ModelModality.FILE),
        model.capabilities.inputModalities,
      )
      assertEquals(CapabilitySupport.SUPPORTED, model.capabilities.functionCalling)
      assertEquals(CapabilitySupport.SUPPORTED, model.capabilities.structuredOutput)
      assertEquals(CapabilitySupport.SUPPORTED, model.capabilities.streaming)
      assertEquals(1_048_576L, model.capabilities.contextWindowTokens)
      assertEquals(65_536L, model.capabilities.maxOutputTokens)
      assertEquals(PricingClass.UNKNOWN, model.pricing.classification)
      assertNull(model.pricing.inputUsdPerMillionTokens)
      assertEquals(CloudModelAvailability.AVAILABLE, model.availability)
      assertEquals(setOf("generateContent", "streamGenerateContent"), model.supportedGenerationMethods)
      assertEquals(true, model.generationMethodsReported)
      assertEquals("Gemini", model.family)
      assertEquals(CloudChatCompatibility.CHAT_COMPATIBLE, model.chatCompatibility)
      assertEquals(setOf(ModelModality.TEXT), model.capabilities.outputModalities)
      assertEquals("https://aistudio.google.com/docs/models/gemini-3.1-pro-preview", model.capabilitySourceUrl)
    } finally {
      client.close()
    }
  }

  @Test
  fun geminiSpecializedAndUnknownEntriesKeepTheirClassification() = runBlocking {
    val client = HttpClient(MockEngine {
      respond(
        """{"models":[{"name":"models/gemini-embedding-001","supportedGenerationMethods":["embedContent"]},{"name":"models/future-model","supportedGenerationMethods":[]},{"name":"models/future-no-method-field"},{"name":"models/gemini-3.1-pro-preview","supportedGenerationMethods":[]},{"name":"models/imagen-4.0-generate-001","supportedGenerationMethods":["predict"]}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val models = GeminiCloudCatalogResolverSource(client, credentials)
        .retrieveForPicker("synthetic-key").toPickerCatalog().models.associateBy { it.id }
      assertEquals(5, models.size)
      assertEquals(CloudChatCompatibility.SPECIALIZED, models.getValue("gemini-embedding-001").chatCompatibility)
      assertEquals("Gemini Embedding", models.getValue("gemini-embedding-001").family)
      assertEquals(CloudChatCompatibility.UNKNOWN, models.getValue("future-model").chatCompatibility)
      assertEquals(CloudModelAvailability.UNKNOWN, models.getValue("future-model").availability)
      assertEquals(CloudModelAvailability.UNKNOWN, models.getValue("future-no-method-field").availability)
      assertEquals(false, models.getValue("future-no-method-field").generationMethodsReported)
      assertEquals(null, models.getValue("future-model").family)
      assertEquals(CloudModelAvailability.UNAVAILABLE, models.getValue("gemini-3.1-pro-preview").availability)
      assertEquals(CloudChatCompatibility.SPECIALIZED, models.getValue("imagen-4.0-generate-001").chatCompatibility)
      assertEquals("Imagen", models.getValue("imagen-4.0-generate-001").family)
      assertEquals(CloudModelAvailability.UNAVAILABLE, models.getValue("imagen-4.0-generate-001").availability)
      assertEquals(setOf("predict"), models.getValue("imagen-4.0-generate-001").supportedGenerationMethods)
      assertEquals("https://aistudio.google.com/docs/models/imagen",
        models.getValue("imagen-4.0-generate-001").capabilitySourceUrl)
      assertEquals("https://aistudio.google.com/docs/deprecations",
        models.getValue("imagen-4.0-generate-001").availabilitySourceUrl)
      assertEquals("https://aistudio.google.com/api-reference/models/list-models",
        models.getValue("gemini-embedding-001").availabilitySourceUrl)
    } finally {
      client.close()
    }
  }

  @Test
  fun openRouterCatalogNormalizesFileAndRequiresExplicitToolsParameter() = runBlocking {
    val client = HttpClient(MockEngine { request ->
      assertEquals("Bearer synthetic-key", request.headers[HttpHeaders.Authorization])
      assertEquals("all", request.url.parameters["output_modalities"])
      respond(
        """{"data":[{"id":"provider/document-model","name":"Document model","architecture":{"input_modalities":["text","file"],"output_modalities":["text"]},"supported_parameters":["tool_choice","structured_outputs"],"context_length":64000,"top_provider":{"max_completion_tokens":4096},"pricing":{"prompt":"0.000001","completion":"0.000002"}},{"id":"provider/tool-model","architecture":{"input_modalities":["text"],"output_modalities":["text"]},"supported_parameters":["tools"],"pricing":{"prompt":"0","completion":"0"}},{"id":"provider/unknown-capabilities","architecture":{"input_modalities":["text"],"output_modalities":["text"]},"pricing":{"prompt":"0.000001","completion":"0.000001"}},{"id":"provider/vector","architecture":{"input_modalities":["text"],"output_modalities":["embedding"]},"pricing":{"prompt":"0","completion":"0"}}],"total_count":4,"links":{"next":null}}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val fetched = OpenRouterCloudCatalogResolverSource(client, credentials).retrieveForPicker("synthetic-key")
      val catalog = fetched.toPickerCatalog()
      val models = catalog.models
      assertEquals(fetched.observations.map { it.exactModelId }, models.map { it.id })
      assertEquals(fetched.retrievedAtEpochMillis, catalog.fetchedAtEpochMillis)
      val documentModel = models.first()
      assertEquals(setOf(ModelModality.TEXT, ModelModality.FILE), documentModel.capabilities.inputModalities)
      assertEquals(CapabilitySupport.UNSUPPORTED, documentModel.capabilities.functionCalling)
      assertEquals(CapabilitySupport.SUPPORTED, documentModel.capabilities.structuredOutput)
      assertEquals(64_000L, documentModel.capabilities.contextWindowTokens)
      assertEquals(4_096L, documentModel.capabilities.maxOutputTokens)
      assertEquals(CapabilitySupport.SUPPORTED, models[1].capabilities.functionCalling)
      assertEquals(CapabilitySupport.UNKNOWN, models.last().capabilities.functionCalling)
      assertTrue(models[1].capabilities.inputModalities.contains(ModelModality.TEXT))
      assertEquals(PricingClass.PAID, documentModel.pricing.classification)
      assertEquals(1.0, documentModel.pricing.inputUsdPerMillionTokens!!, 0.0)
      assertEquals(2.0, documentModel.pricing.outputUsdPerMillionTokens!!, 0.0)
      assertEquals(CloudModelAvailability.AVAILABLE, models[2].availability)
      assertEquals(
        CloudChatCompatibility.CHAT_COMPATIBLE,
        models[2].chatCompatibility,
      )
      assertEquals(CloudModelType.EMBEDDING, models[3].modelType)
      assertEquals(CloudChatCompatibility.SPECIALIZED, models[3].chatCompatibility)
    } finally {
      client.close()
    }
  }
}
