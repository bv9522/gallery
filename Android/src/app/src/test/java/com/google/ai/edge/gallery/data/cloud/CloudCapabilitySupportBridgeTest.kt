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

class CloudCapabilitySupportBridgeTest {
  private val now = 1_800_000_000_000L

  @Test
  fun textDiscoveryProjectsIndependentRecordsWithoutClaimingExecutedAdapterTests() {
    val model = model(setOf(ModelModality.TEXT))
    val records = CloudCapabilitySupportBridge.fromDiscovery(
      model = model,
      operation = CloudOperation.TEXT_CONVERSATION,
      nowEpochMillis = now,
      discoveryEngine = CloudCapabilityDiscoveryEngine(nowEpochMillis = { now }),
    )

    assertNotNull(records)
    records!!
    assertEquals("text-conversation", records.model.operationId)
    assertEquals(CloudSupportState.VERIFIED, records.model.state)
    assertEquals(CloudSupportState.VERIFIED, records.route.state)
    assertTrue(records.route.endpoint!!.endsWith("/chat/completions"))
    assertEquals(CloudAdapterImplementationState.IMPLEMENTED, records.adapter.implementationState)
    assertFalse(records.adapter.hasPassingTestEvidence)
    assertEquals(CloudSupportState.UNKNOWN, records.entitlement.state)
    assertEquals(CloudEffectiveOperationStatus.UNKNOWN, records.resolve(now).status)
  }

  @Test
  fun mediaModalityEvidenceDoesNotBecomeSemanticOperationEvidence() {
    val model = model(setOf(ModelModality.TEXT, ModelModality.IMAGE))
    val legacy = CloudCapabilityDiscoveryEngine(nowEpochMillis = { now })
      .discover(model, CloudOperation.IMAGE_UNDERSTANDING)
    assertEquals(CloudEvidenceStatus.VERIFIED, legacy.modelCapability.status)

    val records = CloudCapabilitySupportBridge.fromDiscovery(
      model = model,
      operation = CloudOperation.IMAGE_UNDERSTANDING,
      nowEpochMillis = now,
      discoveryEngine = CloudCapabilityDiscoveryEngine(nowEpochMillis = { now }),
    )

    assertNotNull(records)
    assertEquals("image-question-answering", records!!.model.operationId)
    assertEquals(CloudSupportState.UNKNOWN, records.model.state)
    assertTrue(records.model.explanation.contains("semantic operation"))
  }

  @Test
  fun failedExecutedAdapterTestIsNotImplementedRatherThanUnknown() {
    val route = CloudProviderRouteIdentity(
      provider = CloudProvider.OPENROUTER,
      routeId = "chat-route",
      operationId = "text-conversation",
      endpointFamily = "/api/v1/chat/completions",
    )
    val model = CloudExactModelOperationSupport(
      provider = CloudProvider.OPENROUTER,
      exactModelId = "openai/example",
      operationId = "text-conversation",
      state = CloudSupportState.VERIFIED,
      evidence = listOf(CloudSupportEvidence(
        source = "https://example.invalid/model",
        description = "Exact operation support.",
        observedAtEpochMillis = now,
      )),
      explanation = "Verified model operation.",
    )
    val providerRoute = CloudProviderRouteSupport(
      route = route,
      exactModelId = "openai/example",
      state = CloudSupportState.VERIFIED,
      requestContractId = "request",
      responseContractId = "response",
      evidence = listOf(CloudSupportEvidence(
        source = "https://example.invalid/route",
        description = "Verified provider route.",
        observedAtEpochMillis = now,
      )),
      explanation = "Verified route.",
    )
    val adapter = CloudGalleryAdapterSupport(
      provider = CloudProvider.OPENROUTER,
      routeId = "chat-route",
      operationId = "text-conversation",
      implementationState = CloudAdapterImplementationState.IMPLEMENTED,
      requestSerializerId = "serializer",
      responseParserId = "parser",
      testEvidence = listOf(CloudAdapterTestEvidence(
        testId = "chat-round-trip",
        executedAtEpochMillis = now,
        passed = false,
        scope = "text-conversation",
      )),
      explanation = "Adapter test failed.",
    )
    val entitlement = CloudOperationEntitlementSupport(
      provider = CloudProvider.OPENROUTER,
      exactModelId = "openai/example",
      operationId = "text-conversation",
      state = CloudSupportState.VERIFIED,
      checkedAtEpochMillis = now,
      explanation = "Entitlement fixture.",
    )

    val result = CloudCapabilitySupportResolver.resolve(
      model, providerRoute, adapter, entitlement, now,
    )

    assertEquals(CloudEffectiveOperationStatus.NOT_IMPLEMENTED, result.status)
    assertTrue(result.reasons.any { it.contains("test failed") })
  }

  @Test
  fun verifiedEvidenceWithoutObservationTimeExpiresToUnknown() {
    val evidence = CloudSupportEvidence(
      source = "https://example.invalid/model",
      description = "Exact model operation documentation.",
    )
    val modelSupport = CloudExactModelOperationSupport(
      provider = CloudProvider.OPENROUTER,
      exactModelId = "openai/example",
      operationId = "text-conversation",
      state = CloudSupportState.VERIFIED,
      evidence = listOf(evidence),
      explanation = "Verified in source, but no observation time was retained.",
    )

    assertEquals(CloudSupportState.UNKNOWN, modelSupport.effectiveStateAt(now))
  }

  private fun model(modalities: Set<ModelModality>): CloudModel {
    val fieldSources = mapOf(
      "canonical_model_id" to verifiedField("https://example.invalid/model-id"),
      "input_modalities" to verifiedField("https://example.invalid/input"),
      "output_modalities" to verifiedField("https://example.invalid/output"),
      "supported_parameters_and_endpoints" to verifiedField("https://openrouter.ai/api/v1/models"),
      "operation:text-conversation" to verifiedField("https://example.invalid/exact-text-operation"),
    )
    val metadata = CloudRegistryPickerMetadata(
      stableRecordId = "bridge-test",
      exactModelId = "openai/example",
      confidence = "HIGH",
      reviewStatus = "ACCEPTED",
      catalogListingState = "LISTED",
      providerApiCapabilitiesJson = """{"api_methods":["/api/v1/chat/completions"],"supported_parameters":["max_tokens"]}""",
      galleryAdapterSupport = "NOT_USED",
      accountAccess = "NOT_TESTED_ACCOUNT_ACCESS",
      observedAtEpochMillis = now,
      fieldEvidence = fieldSources.mapValues { (_, value) ->
        value.copy(observedAtEpochMillis = now)
      },
      unresolvedFields = emptySet(),
    )
    return CloudModel(
      provider = CloudProvider.OPENROUTER,
      id = "openai/example",
      displayName = "Example model",
      providerCatalogObservedAtEpochMillis = now,
      capabilities = CloudModelCapabilities(
        inputModalities = modalities,
        outputModalities = setOf(ModelModality.TEXT),
      ),
      availability = CloudModelAvailability.AVAILABLE,
      registryMetadata = metadata,
    )
  }

  private fun verifiedField(source: String) = CloudRegistryFieldEvidence(
    status = "VERIFIED",
    confidence = "HIGH",
    sources = listOf(source),
    note = "Exact-field bridge test evidence.",
    observedAtEpochMillis = now,
  )
}
