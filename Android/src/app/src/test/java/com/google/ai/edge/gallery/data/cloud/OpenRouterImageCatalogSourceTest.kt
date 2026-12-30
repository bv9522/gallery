package com.google.ai.edge.gallery.data.cloud

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenRouterImageCatalogSourceTest {
  @Test
  fun dedicatedCatalogFetchesExactProviderEndpointRecords() = runBlocking {
    val requestedPaths = mutableListOf<String>()
    val client = HttpClient(MockEngine { request ->
      val path = request.url.encodedPath
      requestedPaths += path
      val body = when (path) {
        "/api/v1/images/models" -> catalogBody
        "/api/v1/images/models/vendor/generate-model/endpoints" ->
          endpointBody("vendor/generate-model", includeReferences = false)
        "/api/v1/images/models/vendor/edit-model/endpoints" ->
          endpointBody("vendor/edit-model", includeReferences = true)
        else -> error("Unexpected OpenRouter Images API path: $path")
      }
      respond(
        body,
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val snapshot = OpenRouterImageCatalogSource(
        client,
        FakeImageCredentialStore("test-key"),
      ).retrieve()

      assertEquals(2, snapshot.totalCount)
      assertEquals(setOf(
        "/api/v1/images/models",
        "/api/v1/images/models/vendor/generate-model/endpoints",
        "/api/v1/images/models/vendor/edit-model/endpoints",
      ), requestedPaths.toSet())

      val generation = snapshot.models.single { it.id == "vendor/generate-model" }
      assertEquals(setOf(ModelModality.TEXT), generation.inputModalities)
      assertEquals(setOf(ModelModality.IMAGE), generation.outputModalities)
      assertEquals(listOf("provider-generate"), generation.providerEndpoints.map { it.providerSlug })
      assertEquals("provider-generate", generation.providerEndpoints.single().providerTag)
      assertEquals(0, generation.maxReferenceImages)

      val editing = snapshot.models.single { it.id == "vendor/edit-model" }
      assertEquals(setOf(ModelModality.TEXT, ModelModality.IMAGE), editing.inputModalities)
      assertEquals(4, editing.maxReferenceImages)
      assertTrue("input_references" in editing.supportedParameters)
      assertEquals(4, editing.providerEndpoints.single().maxReferenceImages)
      assertEquals(1, editing.providerEndpoints.single().minReferenceImages)
      assertEquals("edit", editing.providerEndpoints.single().inputImageRole)
      assertEquals(setOf("image/png"), editing.providerEndpoints.single().imageInputConstraints.formats)
      assertEquals(10L * 1024L * 1024L,
        editing.providerEndpoints.single().imageInputConstraints.maxContentSizeBytes)
      assertEquals(20L * 1024L * 1024L,
        editing.providerEndpoints.single().imageInputConstraints.maxTotalContentSizeBytes)
      assertEquals(256, editing.providerEndpoints.single().imageInputConstraints.minSideLength)
      assertEquals(4096, editing.providerEndpoints.single().imageInputConstraints.maxSideLength)
      assertEquals(16L * 1024L * 1024L,
        editing.providerEndpoints.single().imageInputConstraints.maxPixels)
      assertEquals(0.04, editing.providerEndpoints.single().prices.single().costUsd, 0.000001)
      assertTrue(!snapshot.isStale)
    } finally {
      client.close()
    }
  }

  @Test
  fun endpointDetailsMustMatchExactCatalogModelId() = runBlocking {
    val client = HttpClient(MockEngine { request ->
      val path = request.url.encodedPath
      val body = when (path) {
        "/api/v1/images/models" -> catalogBody
        "/api/v1/images/models/vendor/generate-model/endpoints" ->
          endpointBody("vendor/wrong-model", includeReferences = false)
        "/api/v1/images/models/vendor/edit-model/endpoints" ->
          endpointBody("vendor/wrong-model", includeReferences = true)
        else -> error("Unexpected OpenRouter Images API path: $path")
      }
      respond(
        body,
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })
    try {
      val failure = runCatching {
        OpenRouterImageCatalogSource(client, FakeImageCredentialStore("test-key")).retrieve()
      }.exceptionOrNull()
      assertTrue(failure is CloudProviderException)
    } finally {
      client.close()
    }
  }

  private val catalogBody = """
    {
      "data": [
        {
          "id": "vendor/generate-model",
          "name": "Generate Model",
          "description": "Text to image model",
          "architecture": {
            "input_modalities": [{"type":"text"}],
            "output_modalities": [{"type":"image"}]
          },
          "supported_parameters": {"response_format":{"type":"enum","values":["b64_json","url"]}},
          "supports_streaming": false,
          "endpoints": "https://openrouter.ai/api/v1/images/models/vendor/generate-model/endpoints"
        },
        {
          "id": "vendor/edit-model",
          "name": "Edit Model",
          "description": "Reference image editing model",
          "architecture": {
            "input_modalities": [
              {"type":"text"},
              {"type":"image","supported_inputs":{"references":{"max":4}}}
            ],
            "output_modalities": [{"type":"image"}]
          },
          "supported_parameters": {
            "input_references":{"type":"range","min":1,"max":4},
            "response_format":{"type":"enum","values":["b64_json","url"]}
          },
          "supports_streaming": false,
          "endpoints": "https://openrouter.ai/api/v1/images/models/vendor/edit-model/endpoints"
        }
      ]
    }
  """.trimIndent()

  private fun endpointBody(modelId: String, includeReferences: Boolean): String {
    val imageInput = if (includeReferences) {
      """,{"type":"image","supported_inputs":{"references":{"min":1,"max":4},"formats":["image/png"],"max_content_size_bytes":10485760,"max_total_content_size_bytes":20971520,"side_length":{"min":256,"max":4096},"max_pixels":16777216}}"""
    } else {
      ""
    }
    val parameters = if (includeReferences) {
      """{"input_references":{"max":4,"min":0,"type":"range"},"response_format":{"type":"enum","values":["b64_json","url"]}}"""
    } else {
      """{"response_format":{"type":"enum","values":["b64_json","url"]}}"""
    }
    return """
      {
        "id": "$modelId",
        "endpoints": [{
          "provider_name": "Example Provider",
          "provider_slug": "provider-${if (includeReferences) "edit" else "generate"}",
          "provider_tag": "provider-${if (includeReferences) "edit" else "generate"}",
          "input_image_role": ${if (includeReferences) "\"edit\"" else "null"},
          "input_modalities": [{"type":"text"}$imageInput],
          "output_modalities": [{"type":"image"}],
          "supported_parameters": $parameters,
          "supports_streaming": false,
          "pricing": [{"billable":"output_image","unit":"image","cost_usd":0.04}]
        }]
      }
    """.trimIndent()
  }

  private class FakeImageCredentialStore(private val key: String?) : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? = key
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }
}
