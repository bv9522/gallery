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
import org.junit.Test

class CloudProviderRouteRegistryTest {
  @Test
  fun providerRegistryRetainsMultipleRoutesForOneSemanticOperation() {
    val chat = providerRoute("chat-route", "https://api.example/v1/chat/completions")
    val responses = providerRoute("responses-route", "https://api.example/v1/responses")
    val registry = ProviderOperationRegistry(listOf(chat, responses))

    assertEquals(2, registry.routes(CloudProvider.OPENROUTER, CloudOperation.TEXT_CONVERSATION).size)
    assertEquals(chat.endpointTemplate, registry.definition(
      CloudProvider.OPENROUTER, CloudOperation.TEXT_CONVERSATION, "chat-route",
    )!!.endpointTemplate)
    assertEquals(responses.endpointTemplate, registry.definition(
      CloudProvider.OPENROUTER, CloudOperation.TEXT_CONVERSATION, "responses-route",
    )!!.endpointTemplate)
    assertEquals(null, registry.definition(CloudProvider.OPENROUTER, CloudOperation.TEXT_CONVERSATION))
  }

  @Test
  fun endpointResolverRequiresExplicitRouteWhenMultipleCompleteRoutesExist() {
    val chat = providerRoute("chat-route", "https://api.example/v1/chat/completions")
    val responses = providerRoute("responses-route", "https://api.example/v1/responses")
    val providerRegistry = ProviderOperationRegistry(listOf(chat, responses))
    val adapterRegistry = GalleryAdapterRegistry(listOf(
      completeAdapterRoute("chat-route"),
      completeAdapterRoute("responses-route"),
    ))

    assertEquals(null, cloudOperationEndpoint(
      CloudProvider.OPENROUTER,
      CloudOperation.TEXT_CONVERSATION,
      "openai/example",
      streaming = false,
      adapters = adapterRegistry,
      providerOperations = providerRegistry,
    ))
    assertEquals(
      "https://api.example/v1/responses",
      cloudOperationEndpoint(
        CloudProvider.OPENROUTER,
        CloudOperation.TEXT_CONVERSATION,
        "openai/example",
        streaming = false,
        adapters = adapterRegistry,
        providerOperations = providerRegistry,
        routeId = "responses-route",
      ),
    )
  }

  @Test
  fun semanticCatalogueOperationCanResolveWithoutLegacyOperationLookup() {
    val providerRoute = providerRoute("ocr-route", "https://api.example/v1/image/ocr").copy(
      operation = CloudOperation.IMAGE_UNDERSTANDING,
      semanticOperationId = "image-ocr",
    )
    val adapter = completeAdapterRoute("ocr-route").copy(
      operation = CloudOperation.IMAGE_UNDERSTANDING,
      semanticOperationId = "image-ocr",
    )
    val providerRegistry = ProviderOperationRegistry(listOf(providerRoute))
    val adapterRegistry = GalleryAdapterRegistry(listOf(adapter))

    assertEquals(
      "https://api.example/v1/image/ocr",
      cloudOperationEndpoint(
        provider = CloudProvider.OPENROUTER,
        semanticOperationId = "image-ocr",
        modelId = "openai/example",
        streaming = false,
        adapters = adapterRegistry,
        providerOperations = providerRegistry,
        routeId = "ocr-route",
      ),
    )
  }

  @Test
  fun adapterRegistryKeepsRouteSpecificImplementationsSeparate() {
    val chat = adapterRoute("chat-route")
    val responses = adapterRoute("responses-route")
    val registry = GalleryAdapterRegistry(listOf(chat, responses))

    assertEquals(2, registry.routes(CloudProvider.OPENROUTER, CloudOperation.TEXT_CONVERSATION).size)
    assertEquals("chat-route", registry.contract(
      CloudProvider.OPENROUTER, CloudOperation.TEXT_CONVERSATION, "chat-route",
    )!!.routeId)
    assertEquals("responses-route", registry.contract(
      CloudProvider.OPENROUTER, CloudOperation.TEXT_CONVERSATION, "responses-route",
    )!!.routeId)
    assertEquals(null, registry.contract(CloudProvider.OPENROUTER, CloudOperation.TEXT_CONVERSATION))
  }

  private fun providerRoute(routeId: String, endpoint: String) = ProviderOperationDefinition(
    provider = CloudProvider.OPENROUTER,
    operation = CloudOperation.TEXT_CONVERSATION,
    endpointTemplate = endpoint,
    streamingEndpointTemplate = endpoint,
    requiredHeaders = setOf("Authorization"),
    requestFormat = "route-specific request",
    responseFormat = "route-specific response",
    evidenceSource = "https://example.invalid/provider-route",
    lifecycle = "single response",
    routeId = routeId,
  )

  private fun completeAdapterRoute(routeId: String) = adapterRoute(routeId).copy(
    implementationStatus = GalleryAdapterImplementationStatus.IMPLEMENTED_AND_TESTED,
    testCoverage = GalleryAdapterTestCase.entries.toSet(),
  )

  private fun adapterRoute(routeId: String) = GalleryAdapterContract(
    provider = CloudProvider.OPENROUTER,
    operation = CloudOperation.TEXT_CONVERSATION,
    modelMatchingRule = "Exact model ID",
    endpointSelection = "Exact route ID",
    httpMethod = "POST",
    requiredHeaders = setOf("Authorization"),
    requestSerialization = "$routeId serializer",
    inputRequirements = setOf(ModelModality.TEXT),
    contentFormatting = "Text",
    responseParsing = "$routeId parser",
    resultDelivery = "Text result",
    streamingOrAsyncLifecycle = "Streaming",
    errorHandling = "Normalized",
    cancellationBehavior = "Cancellation propagates",
    authenticationRequirement = "Configured key",
    consentRequirement = "Existing consent",
    costRequirement = "Existing cost gate",
    implementationStatus = GalleryAdapterImplementationStatus.PARTIALLY_IMPLEMENTED,
    testCoverage = emptySet(),
    evidenceSources = listOf("https://example.invalid/adapter"),
    routeId = routeId,
  )
}
