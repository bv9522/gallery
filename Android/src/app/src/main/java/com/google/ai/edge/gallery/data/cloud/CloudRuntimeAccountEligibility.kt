/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package com.google.ai.edge.gallery.data.cloud

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter

import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Provider-confirmed exact-model account visibility is evaluated at dispatch time and never persisted.
 * Operation-specific filtering is provider-dependent: Gemini's account model list exposes a distinct
 * supportedGenerationMethods check for embeddings, while other Gemini operations rely on exact-model
 * visibility plus the separate operation/capability evidence gate. OpenRouter filters its account
 * listing to embeddings for embedding requests and to all models for other operations.
 */
fun interface CloudRuntimeAccountEligibilityChecker {
  suspend fun check(provider: CloudProvider, exactModelId: String, apiKey: String): CapabilitySupport

  /** Operation-specific access check; implementations must not infer embedding access from chat. */
  suspend fun check(
    provider: CloudProvider,
    exactModelId: String,
    apiKey: String,
    operation: CloudOperation,
  ): CapabilitySupport = check(provider, exactModelId, apiKey)
}

@Singleton
class ProviderCloudRuntimeAccountEligibilityChecker @Inject constructor(
  private val httpClient: HttpClient,
) : CloudRuntimeAccountEligibilityChecker {
  override suspend fun check(
    provider: CloudProvider,
    exactModelId: String,
    apiKey: String,
  ): CapabilitySupport = check(provider, exactModelId, apiKey, CloudOperation.TEXT_CONVERSATION)

  override suspend fun check(
    provider: CloudProvider,
    exactModelId: String,
    apiKey: String,
    operation: CloudOperation,
  ): CapabilitySupport = try {
    when (provider) {
      CloudProvider.GEMINI_DEVELOPER -> checkGemini(exactModelId, apiKey, operation)
      CloudProvider.OPENROUTER -> checkOpenRouter(exactModelId, apiKey, operation)
    }
  } catch (cancelled: CancellationException) {
    throw cancelled
  } catch (_: Throwable) {
    CapabilitySupport.UNKNOWN
  }

  private suspend fun checkGemini(
    exactModelId: String,
    apiKey: String,
    operation: CloudOperation,
  ): CapabilitySupport {
    val url = "https://generativelanguage.googleapis.com/v1beta/models"
    val seenTokens = mutableSetOf<String>()
    var token: String? = null
    var exactModelListed = false
    var exactModelOperationEvidenceKnown = operation != CloudOperation.EMBEDDINGS
    var exactModelOperationSupported = operation != CloudOperation.EMBEDDINGS
    do {
      currentCoroutineContext().ensureActive()
      val response = httpClient.get(url) {
        header("x-goog-api-key", apiKey)
        parameter("pageSize", 1000)
        token?.let { parameter("pageToken", it) }
      }
      if (!response.status.isSuccess()) return CapabilitySupport.UNKNOWN
      val root = Json.parseToJsonElement(response.readBoundedCloudResponseText(CloudProvider.GEMINI_DEVELOPER)) as? JsonObject
        ?: return CapabilitySupport.UNKNOWN
      val models = root["models"] as? JsonArray ?: return CapabilitySupport.UNKNOWN
      for (element in models) {
        val model = element as? JsonObject ?: return CapabilitySupport.UNKNOWN
        val name = (model["name"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
          ?: return CapabilitySupport.UNKNOWN
        if (!name.startsWith("models/") || name.removePrefix("models/").isBlank()) {
          return CapabilitySupport.UNKNOWN
        }
        if (name.removePrefix("models/") == exactModelId) {
          exactModelListed = true
          if (operation == CloudOperation.EMBEDDINGS) {
            val methods = model["supportedGenerationMethods"] as? JsonArray
            exactModelOperationEvidenceKnown = methods != null
            exactModelOperationSupported = methods?.any { method ->
              (method as? JsonPrimitive)?.contentOrNull == "embedContent"
            } == true
          }
        }
      }
      val next = root["nextPageToken"]
      if (next == null || next == kotlinx.serialization.json.JsonNull) {
        token = null
      } else {
        token = (next as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
          ?.takeIf { it.isNotBlank() } ?: return CapabilitySupport.UNKNOWN
        if (!seenTokens.add(token!!)) return CapabilitySupport.UNKNOWN
      }
    } while (token != null)
    return when {
      !exactModelListed -> CapabilitySupport.UNSUPPORTED
      !exactModelOperationEvidenceKnown -> CapabilitySupport.UNKNOWN
      exactModelOperationSupported -> CapabilitySupport.SUPPORTED
      else -> CapabilitySupport.UNSUPPORTED
    }
  }

  private suspend fun checkOpenRouter(
    exactModelId: String,
    apiKey: String,
    operation: CloudOperation,
  ): CapabilitySupport {
    val url = "https://openrouter.ai/api/v1/models/user"
    val seenIds = mutableSetOf<String>()
    var offset = 0
    var expectedTotal: Int? = null
    while (true) {
      currentCoroutineContext().ensureActive()
      val response = httpClient.get(url) {
        header(HttpHeaders.Authorization, "Bearer $apiKey")
        header("HTTP-Referer", "https://github.com/bv9522/gallery")
        header("X-Title", "Google AI Edge Gallery")
        // Keep multimodal model entries in the account-filtered response.
        parameter("output_modalities", if (operation == CloudOperation.EMBEDDINGS) "embeddings" else "all")
        parameter("limit", 500)
        parameter("offset", offset)
      }
      if (!response.status.isSuccess()) return CapabilitySupport.UNKNOWN
      val root = Json.parseToJsonElement(response.readBoundedCloudResponseText(CloudProvider.OPENROUTER)) as? JsonObject
        ?: return CapabilitySupport.UNKNOWN
      val models = root["data"] as? JsonArray ?: return CapabilitySupport.UNKNOWN
      val total = (root["total_count"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        ?: return CapabilitySupport.UNKNOWN
      if (total < 0 || (expectedTotal != null && expectedTotal != total) || offset > total) {
        return CapabilitySupport.UNKNOWN
      }
      expectedTotal = total
      val expectedPageSize = minOf(500, total - offset)
      if (models.size != expectedPageSize) return CapabilitySupport.UNKNOWN
      for (element in models) {
        val model = element as? JsonObject ?: return CapabilitySupport.UNKNOWN
        val id = (model["id"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
          ?.takeIf { it.isNotBlank() } ?: return CapabilitySupport.UNKNOWN
        if (!seenIds.add(id)) return CapabilitySupport.UNKNOWN
      }
      if (offset + models.size == total) {
        return if (exactModelId in seenIds) CapabilitySupport.SUPPORTED else CapabilitySupport.UNSUPPORTED
      }
      if (models.isEmpty()) return CapabilitySupport.UNKNOWN
      offset += models.size
    }
  }
}
