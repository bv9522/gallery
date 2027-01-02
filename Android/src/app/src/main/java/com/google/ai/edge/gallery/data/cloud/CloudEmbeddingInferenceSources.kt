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

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private data class CloudEmbeddingPreflight(
  val apiKey: String,
  val tier: CloudEffectiveTier,
  val endpoint: String,
)

/**
 * Shared exact-operation preflight for native embedding routes.
 *
 * The semantic resolver requires fresh exact-model evidence, the exact registered provider route,
 * a complete/tested adapter, current account access, and the existing effective-tier/consent gates.
 * Until the route's adapter test coverage is complete, this rejects before any HTTP request.
 */
private suspend fun preflightCloudEmbeddingRequest(
  request: CloudEmbeddingRequest,
  provider: CloudProvider,
  credentials: CloudCredentialStore,
  accountEligibilityChecker: CloudRuntimeAccountEligibilityChecker,
): CloudEmbeddingPreflight {
  if (request.model.provider != provider) {
    throw IllegalArgumentException("The selected embedding model belongs to a different provider.")
  }
  val discovery = CloudCapabilityDiscoveryEngine().discover(
    model = request.model,
    semanticOperationId = request.semanticOperationId,
    routeId = request.routeId,
  )
  val apiKey = credentials.getApiKey(provider)
  val credentialCurrent = !apiKey.isNullOrBlank() &&
    isCloudCatalogCredentialCurrent(apiKey, credentials.getApiKey(provider))
  val preAccountResolution = CloudSemanticOperationResolver.resolve(
    model = request.model,
    discovery = discovery,
    adapterProvider = provider,
    access = CloudOperationAccess(
      credential = if (
        credentialCurrent && apiKey != null &&
          request.model.selectedCredentialFingerprint == cloudCredentialFingerprint(apiKey)
      ) CapabilitySupport.SUPPORTED else CapabilitySupport.UNKNOWN,
      accountEligibility = CapabilitySupport.SUPPORTED,
    ),
    // This pass validates only the technical route and credential before a live account check.
    paidOrUnknownAcknowledged = true,
  )
  if (preAccountResolution !is CloudSemanticOperationResolution.Resolved) {
    val explanation = (preAccountResolution as CloudSemanticOperationResolution.Rejected).explanation
    throw CloudProviderException(provider = provider, statusCode = null, message = explanation)
  }
  val accountAccess = accountEligibilityChecker.check(provider, request.model.id, apiKey!!)
  val credentialStillCurrent = isCloudCatalogCredentialCurrent(apiKey, credentials.getApiKey(provider))
  val paidUsageEnabled = request.paidUsageEnabled && credentials.isPaidUsageEnabled(provider)
  val tierDecision = resolveCloudEffectiveTier(
    model = request.model,
    entitlement = request.accountEntitlement,
    exactModelAccountAccess = accountAccess,
    paidUsageEnabled = paidUsageEnabled,
    credentialMatches = credentialStillCurrent && apiKey != null &&
      request.model.selectedCredentialFingerprint == cloudCredentialFingerprint(apiKey),
  )
  if (!tierDecision.mayDispatch) {
    throw CloudProviderException(
      provider = provider,
      statusCode = null,
      message = tierDecision.explanation,
    )
  }
  if (provider == CloudProvider.OPENROUTER && tierDecision.tier == CloudEffectiveTier.FREE) {
    openRouterFreePricingGuard(
      model = request.model,
      operation = CloudOperation.EMBEDDINGS,
      usesImageInput = request.parts.any { it is CloudEmbeddingInputPart.RemoteImage },
    )?.let { explanation ->
      throw CloudProviderException(provider = provider, statusCode = null, message = explanation)
    }
  }
  val resolution = CloudSemanticOperationResolver.resolve(
    model = request.model,
    discovery = discovery,
    adapterProvider = provider,
    access = CloudOperationAccess(
      credential = if (credentialStillCurrent) CapabilitySupport.SUPPORTED else CapabilitySupport.UNKNOWN,
      accountEligibility = accountAccess,
    ),
    paidOrUnknownAcknowledged = request.paidOrUnknownAcknowledged,
    effectiveTier = tierDecision.tier,
    paidUsageEnabled = paidUsageEnabled,
  )
  if (resolution !is CloudSemanticOperationResolution.Resolved) {
    val explanation = (resolution as CloudSemanticOperationResolution.Rejected).explanation
    throw CloudProviderException(provider = provider, statusCode = null, message = explanation)
  }
  val endpoint = cloudOperationEndpoint(
    provider = provider,
    semanticOperationId = request.semanticOperationId,
    modelId = request.model.id,
    streaming = false,
    routeId = discovery.routeId,
  ) ?: throw CloudProviderException(
    provider = provider,
    statusCode = null,
    message = "Gallery has no complete, tested $provider embedding route for ${request.semanticOperationId}. No request was sent.",
  )
  return CloudEmbeddingPreflight(
    apiKey = apiKey ?: throw CloudProviderException(
      provider = provider,
      statusCode = null,
      message = "Configure a valid $provider credential before sending an embedding request.",
    ),
    tier = tierDecision.tier,
    endpoint = endpoint,
  )
}

/**
 * HTTP-only Gemini transport seam. Production callers reach this only after semantic, route,
 * credential, account, consent, and tier preflight; tests can validate the wire contract offline.
 */
internal suspend fun executeGeminiEmbeddingTransport(
  httpClient: HttpClient,
  endpoint: String,
  apiKey: String,
  request: CloudEmbeddingRequest,
): CloudEmbeddingResult {
  val response = httpClient.post(endpoint) {
    contentType(ContentType.Application.Json)
    setBody(CloudEmbeddingProviderProtocol.geminiRequest(request).toString())
    header("x-goog-api-key", apiKey)
    header(HttpHeaders.Accept, ContentType.Application.Json.toString())
  }
  if (!response.status.isSuccess()) {
    response.bodyAsText()
    throw CloudProviderException(
      provider = CloudProvider.GEMINI_DEVELOPER,
      statusCode = response.status.value,
      message = "Gemini embedding request failed (HTTP ${response.status.value}).",
      retryAfterSeconds = parseCloudRetryAfterSeconds(response.headers["Retry-After"]),
      providerRequestId = response.headers["x-request-id"] ?: response.headers["request-id"],
    )
  }
  val result = CloudEmbeddingProviderProtocol.parseGeminiResponse(
    body = response.bodyAsText(),
    requestedModelId = request.model.id,
  )
  val expectedVectorCount = if (
    request.model.id.substringAfterLast('/') == "gemini-embedding-001" &&
      request.parts.all { it is CloudEmbeddingInputPart.Text }
  ) request.parts.size else 1
  require(result.embeddings.size == expectedVectorCount) {
    "Gemini returned ${result.embeddings.size} vectors for an input requiring $expectedVectorCount."
  }
  return result.copy(providerRequestId = response.headers["x-request-id"] ?: response.headers["request-id"])
}

/**
 * HTTP-only OpenRouter transport seam. Provider fallback policy is passed explicitly by the
 * already-completed preflight decision; it is never inferred by the transport itself.
 */
internal suspend fun executeOpenRouterEmbeddingTransport(
  httpClient: HttpClient,
  endpoint: String,
  apiKey: String,
  request: CloudEmbeddingRequest,
  disableProviderFallbacks: Boolean,
): CloudEmbeddingResult {
  val body = CloudEmbeddingProviderProtocol.openRouterRequest(request)
  val guardedBody = if (disableProviderFallbacks) {
    kotlinx.serialization.json.buildJsonObject {
      body.forEach { (key, value) -> put(key, value) }
      putJsonObject("provider") { put("allow_fallbacks", false) }
    }
  } else body
  val response = httpClient.post(endpoint) {
    contentType(ContentType.Application.Json)
    setBody(guardedBody.toString())
    header(HttpHeaders.Authorization, "Bearer $apiKey")
    header("HTTP-Referer", "https://github.com/bv9522/gallery")
    header("X-Title", "Google AI Edge Gallery")
    header(HttpHeaders.Accept, ContentType.Application.Json.toString())
  }
  if (!response.status.isSuccess()) {
    throw CloudProviderException(
      provider = CloudProvider.OPENROUTER,
      statusCode = response.status.value,
      message = "OpenRouter embedding request failed (HTTP ${response.status.value}).",
      retryAfterSeconds = parseCloudRetryAfterSeconds(response.headers["Retry-After"]),
      providerRequestId = response.headers["x-request-id"] ?: response.headers["request-id"],
    )
  }
  val result = CloudEmbeddingProviderProtocol.parseOpenRouterResponse(
    body = response.bodyAsText(),
    requestedModelId = request.model.id,
  )
  val expectedVectorCount = if (request.parts.all { it is CloudEmbeddingInputPart.Text }) request.parts.size else 1
  require(result.embeddings.size == expectedVectorCount) {
    "OpenRouter returned ${result.embeddings.size} vectors for an input requiring $expectedVectorCount."
  }
  return result.copy(providerRequestId = response.headers["x-request-id"] ?: response.headers["request-id"])
}

/** Native Gemini embedContent transport. It never enters the chat GenerateContent path. */
@Singleton
class GeminiDeveloperEmbeddingInferenceSource @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
  private val accountEligibilityChecker: CloudRuntimeAccountEligibilityChecker,
) : CloudEmbeddingInferenceSource {
  override suspend fun embed(request: CloudEmbeddingRequest): CloudEmbeddingResult {
    val preflight = preflightCloudEmbeddingRequest(
      request, CloudProvider.GEMINI_DEVELOPER, credentials, accountEligibilityChecker,
    )
    return executeGeminiEmbeddingTransport(
      httpClient = httpClient,
      endpoint = preflight.endpoint,
      apiKey = preflight.apiKey,
      request = request,
    )
  }
}

/** Native OpenRouter /embeddings transport, isolated from Chat Completions. */
@Singleton
class OpenRouterEmbeddingInferenceSource @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
  private val accountEligibilityChecker: CloudRuntimeAccountEligibilityChecker,
) : CloudEmbeddingInferenceSource {
  override suspend fun embed(request: CloudEmbeddingRequest): CloudEmbeddingResult {
    val preflight = preflightCloudEmbeddingRequest(
      request, CloudProvider.OPENROUTER, credentials, accountEligibilityChecker,
    )
    return executeOpenRouterEmbeddingTransport(
      httpClient = httpClient,
      endpoint = preflight.endpoint,
      apiKey = preflight.apiKey,
      request = request,
      disableProviderFallbacks = preflight.tier == CloudEffectiveTier.FREE,
    )
  }
}
