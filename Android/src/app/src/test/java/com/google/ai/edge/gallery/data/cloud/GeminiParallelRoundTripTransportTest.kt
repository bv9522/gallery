/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.data.cloud

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Before
import org.junit.Test

class GeminiParallelRoundTripTransportTest {
  @Before
  fun installPassingValidationEvidenceForTests() {
    GalleryAdapterValidationEvidence.installForTest(
      GalleryAdapterValidationEvidence.validForTest(
        "0123456789abcdef0123456789abcdef01234567",
        GalleryAdapterTestCase.entries.map { it.name }.toSet(),
      ),
    )
  }

  @After
  fun clearValidationEvidenceAfterTests() {
    GalleryAdapterValidationEvidence.installForTest(null)
  }

  @Test
  fun gemini3ParallelToolRoundTripPreservesSignedCallsAndGroupsOrderedResponses() = runBlocking {
    var capturedBody = ""
    val client = HttpClient(MockEngine { request ->
      capturedBody = (request.body as TextContent).text
      respond(
        """{"candidates":[{"content":{"parts":[{"text":"Both lookups are complete."}]},"finishReason":"STOP"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType to listOf("application/json")),
      )
    })

    try {
      val firstCallPart = Json.parseToJsonElement(
        """{"functionCall":{"name":"lookup_weather","id":"provider-call-1","args":{"city":"New York"}},"thoughtSignature":"opaque-batch-signature"}""",
      )
      val secondCallPart = Json.parseToJsonElement(
        """{"functionCall":{"name":"lookup_time","id":"provider-call-2","args":{"city":"London"}}}""",
      )
      val source = geminiSource(
        client,
        FakeCloudCredentialStore(mapOf(CloudProvider.GEMINI_DEVELOPER to "gemini-test-key")),
      )

      source.generate(
        CloudInferenceRequest(
          model = CloudOperationProjection.project(CloudModel(
            provider = CloudProvider.GEMINI_DEVELOPER,
            id = "gemini-3.8-flash",
            displayName = "Gemini 3 test model",
            pricing = CloudModelPricing(PricingClass.FREE, observedAtEpochMillis = System.currentTimeMillis()),
            pricingObservedAtEpochMillis = System.currentTimeMillis(),
            availability = CloudModelAvailability.AVAILABLE,
            availabilityObservedAtEpochMillis = System.currentTimeMillis(),
            capabilities = CloudModelCapabilities(
              inputModalities = setOf(ModelModality.TEXT),
              outputModalities = setOf(ModelModality.TEXT),
            ),
            chatCompatibility = CloudChatCompatibility.CHAT_COMPATIBLE,
            supportedGenerationMethods = setOf("generateContent"),
            generationMethodsReported = true,
            capabilitySourceUrl = "https://example.invalid/gemini-3-test-model",
            registryMetadata = CloudRegistryPickerMetadata(
              stableRecordId = "gemini-round-trip-test",
              exactModelId = "gemini-3.8-flash",
              confidence = "HIGH",
              reviewStatus = "ACCEPTED",
              catalogListingState = "LISTED",
              providerApiCapabilitiesJson = "{}",
              galleryAdapterSupport = "TEST_ONLY",
              accountAccess = "SUPPORTED",
              observedAtEpochMillis = System.currentTimeMillis(),
              fieldEvidence = mapOf(
                "canonical_model_id" to CloudRegistryFieldEvidence(
                  status = "EXACT_MODEL_DOCUMENTATION", confidence = "HIGH",
                  sources = listOf("https://example.invalid/test-model-id"), note = "Exact Gemini model ID for transport test.",
                ),
                "input_modalities" to CloudRegistryFieldEvidence(
                  status = "VERIFIED", confidence = "HIGH",
                  sources = listOf("https://example.invalid/test-input"), note = "Exact-model transport-test evidence.",
                ),
                "output_modalities" to CloudRegistryFieldEvidence(
                  status = "VERIFIED", confidence = "HIGH",
                  sources = listOf("https://example.invalid/test-output"), note = "Exact-model transport-test evidence.",
                ),
                "supported_parameters_and_endpoints" to CloudRegistryFieldEvidence(
                  status = "VERIFIED", confidence = "HIGH",
                  sources = listOf("https://example.invalid/test-generation-method"),
                  note = "Gemini generation method evidence for transport test.",
                ),
                "account_access" to CloudRegistryFieldEvidence(
                  status = "VERIFIED", confidence = "HIGH",
                  sources = listOf("https://example.invalid/test-account-access"),
                  note = "Synthetic access evidence for this offline transport test.",
                ),
              ),
              unresolvedFields = emptySet(),
            ),
          )),
          messages = listOf(
            CloudChatMessage(
              role = CloudMessageRole.ASSISTANT,
              content = "",
              toolCalls = listOf(
                CloudToolCall(
                  id = "gallery-call-1",
                  name = "lookup_weather",
                  argumentsJson = """{"city":"New York"}""",
                  providerToolCallId = "provider-call-1",
                  providerCallPartJson = firstCallPart.toString(),
                ),
                CloudToolCall(
                  id = "gallery-call-2",
                  name = "lookup_time",
                  argumentsJson = """{"city":"London"}""",
                  providerToolCallId = "provider-call-2",
                  providerCallPartJson = secondCallPart.toString(),
                ),
              ),
            ),
            CloudChatMessage(
              role = CloudMessageRole.TOOL,
              content = """{"result":"72 F and sunny"}""",
              toolCallId = "gallery-call-1",
              toolName = "lookup_weather",
              providerToolCallId = "provider-call-1",
            ),
            CloudChatMessage(
              role = CloudMessageRole.TOOL,
              content = """{"result":"15:30 local time"}""",
              toolCallId = "gallery-call-2",
              toolName = "lookup_time",
              providerToolCallId = "provider-call-2",
            ),
          ),
          consentGranted = true,
          stream = false,
        ),
      )

      val contents = Json.parseToJsonElement(capturedBody)
        .jsonObject["contents"]!!.jsonArray
      assertEquals(2, contents.size)

      val assistantContent = contents[0].jsonObject
      assertEquals("model", assistantContent["role"]!!.jsonPrimitive.content)
      val assistantParts = assistantContent["parts"]!!.jsonArray
      assertEquals(2, assistantParts.size)
      assertEquals(firstCallPart, assistantParts[0])
      assertEquals(secondCallPart, assistantParts[1])

      val responseContent = contents[1].jsonObject
      assertEquals("user", responseContent["role"]!!.jsonPrimitive.content)
      val responseParts = responseContent["parts"]!!.jsonArray
      assertEquals(
        listOf("lookup_weather", "lookup_time"),
        responseParts.map { it.jsonObject["functionResponse"]!!.jsonObject["name"]!!.jsonPrimitive.content },
      )
      assertEquals(
        listOf("provider-call-1", "provider-call-2"),
        responseParts.map { it.jsonObject["functionResponse"]!!.jsonObject["id"]!!.jsonPrimitive.content },
      )
      assertEquals(
        listOf("72 F and sunny", "15:30 local time"),
        responseParts.map {
          it.jsonObject["functionResponse"]!!.jsonObject["response"]!!
            .jsonObject["result"]!!.jsonPrimitive.content
        },
      )
    } finally {
      client.close()
    }
  }

  private fun geminiSource(client: HttpClient, credentials: CloudCredentialStore) =
    GeminiDeveloperInferenceSource(client, credentials, object : CloudRuntimeAccountEligibilityChecker {
      override suspend fun check(provider: CloudProvider, exactModelId: String, apiKey: String) =
        CapabilitySupport.SUPPORTED
    })

  private class FakeCloudCredentialStore(
    private val keys: Map<CloudProvider, String>,
  ) : CloudCredentialStore {
    override fun getApiKey(provider: CloudProvider): String? = keys[provider]
    override fun setApiKey(provider: CloudProvider, apiKey: String) = Unit
    override fun clearApiKey(provider: CloudProvider) = Unit
  }
}
