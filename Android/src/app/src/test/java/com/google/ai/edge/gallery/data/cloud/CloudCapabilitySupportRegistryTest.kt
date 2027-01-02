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
import org.junit.Test

class CloudCapabilitySupportRegistryTest {
  @Test
  fun multipleProviderRoutesForOneOperationRemainDistinctAndResolveTheirOwnAdapters() {
    val chatRoute = route("chat-completions", "/api/v1/chat/completions")
    val responsesRoute = route("responses", "/api/v1/responses")
    val registry = CloudCapabilitySupportRegistry(
      routes = listOf(chatRoute, responsesRoute),
      adapters = listOf(adapter(chatRoute), adapter(responsesRoute)),
    )

    val routes = registry.routesFor(
      provider = CloudProvider.OPENROUTER,
      exactModelId = "openai/example",
      operationId = "text-conversation",
    )

    assertEquals(2, routes.size)
    assertEquals(setOf("chat-completions", "responses"), routes.map { it.route.routeId }.toSet())
    routes.forEach { assertNotNull(registry.adapterFor(it.route)) }
  }

  @Test
  fun exactModelRouteDoesNotLeakToAnotherModel() {
    val generic = route("generic-chat", "/api/v1/chat/completions", exactModelId = null)
    val pinned = route("pinned-chat", "/api/v1/responses", exactModelId = "openai/pinned")
    val registry = CloudCapabilitySupportRegistry(
      routes = listOf(generic, pinned),
      adapters = listOf(adapter(generic), adapter(pinned)),
    )

    val routes = registry.routesFor(
      provider = CloudProvider.OPENROUTER,
      exactModelId = "openai/other",
      operationId = "text-conversation",
    )

    assertEquals(listOf("generic-chat"), routes.map { it.route.routeId })
  }

  private fun route(
    routeId: String,
    endpoint: String,
    exactModelId: String? = "openai/example",
  ) = CloudProviderRouteSupport(
    route = CloudProviderRouteIdentity(
      provider = CloudProvider.OPENROUTER,
      routeId = routeId,
      operationId = "text-conversation",
      endpointFamily = endpoint,
      apiVersion = "v1",
    ),
    exactModelId = exactModelId,
    state = CloudSupportState.VERIFIED,
    endpoint = endpoint,
    requestContractId = "$routeId-request",
    responseContractId = "$routeId-response",
    evidence = listOf(
      CloudSupportEvidence(
        source = "https://example.invalid/$routeId",
        description = "Route variant fixture.",
        observedAtEpochMillis = 1L,
      ),
    ),
    explanation = "Test route.",
  )

  private fun adapter(route: CloudProviderRouteSupport) = CloudGalleryAdapterSupport(
    provider = route.route.provider,
    routeId = route.route.routeId,
    operationId = route.route.operationId,
    implementationState = CloudAdapterImplementationState.IMPLEMENTED,
    requestSerializerId = "${route.route.routeId}-serializer",
    responseParserId = "${route.route.routeId}-parser",
    explanation = "Route-specific test adapter.",
  )
}
