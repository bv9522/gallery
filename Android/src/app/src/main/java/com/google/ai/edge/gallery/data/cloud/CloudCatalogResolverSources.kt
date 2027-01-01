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
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** Catalog adapters return complete, strictly parsed snapshots; partial results are never publishable. */
interface CloudCatalogResolverSource {
  val provider: CloudProvider
  val sourceUrl: String
  suspend fun retrieve(): CloudCatalogFetchResult
  /** A null key on resume means use the current credential, never the public catalog. */
  suspend fun retrieveForPicker(apiKey: String?): CloudCatalogFetchResult = retrieve()
}

class GeminiCloudCatalogResolverSource @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) : CloudCatalogResolverSource {
  override val provider = CloudProvider.GEMINI_DEVELOPER
  override val sourceUrl = "https://generativelanguage.googleapis.com/v1beta/models"

  override suspend fun retrieve(): CloudCatalogFetchResult {
    val key = credentials.getApiKey(provider)
      ?: throw CloudCatalogFetchException(provider, null, "CREDENTIAL_UNAVAILABLE", "Gemini catalog retrieval requires a configured Gemini API key.")
    return retrieveForPicker(key)
  }

  override suspend fun retrieveForPicker(apiKey: String?): CloudCatalogFetchResult {
    if (apiKey == null) return retrieve()
    val pages = mutableListOf<String>()
    val items = mutableListOf<JsonObject>()
    var pageToken: String? = null
    val seenTokens = mutableSetOf<String>()
    do {
      currentCoroutineContext().ensureActive()
      val response = try {
        httpClient.get(sourceUrl) {
          header("x-goog-api-key", apiKey)
          parameter("pageSize", 100)
          pageToken?.let { parameter("pageToken", it) }
        }
      } catch (failure: kotlinx.coroutines.CancellationException) {
        throw failure
      } catch (failure: Throwable) {
        throw CloudCatalogFetchException(provider, null, "NETWORK_ERROR", "Gemini catalog retrieval failed before a complete snapshot was received.", failure)
      }
      if (!response.status.isSuccess()) {
        val status = response.status.value
        throw CloudCatalogFetchException(
          provider, status, if (status == 401 || status == 403) "AUTHENTICATION_FAILED" else "HTTP_ERROR",
          "Gemini catalog request failed with HTTP $status.",
        )
      }
      val body = response.bodyAsText()
      pages += body
      val root = parseProviderJson(provider, body, "Gemini response is not valid JSON.")
      val models = root["models"] as? JsonArray
        ?: throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "Gemini response did not contain a models array.")
      models.forEach { item ->
        val model = item as? JsonObject
          ?: throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "Gemini response contains a non-object model entry.")
        val name = model.string("name")
          ?: throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "Gemini response contains a model without an exact name.")
        if (!name.startsWith("models/")) {
          throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "Gemini response contains a model name outside the models/ resource namespace.")
        }
        val id = name.removePrefix("models/")
        if (id.isBlank()) throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "Gemini response contains a blank model identity.")
        items += model
      }
      if ("nextPageToken" in root && root["nextPageToken"] !is JsonPrimitive) {
        throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "Gemini response contained a malformed next-page token.")
      }
      if (root["nextPageToken"] is JsonPrimitive && !(root["nextPageToken"] as JsonPrimitive).isString) {
        throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "Gemini response contained a malformed next-page token.")
      }
      pageToken = root.string("nextPageToken")
      if (pageToken != null && pageToken.isBlank()) {
        throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "Gemini response contained a blank next-page token.")
      }
      if (pageToken != null && !seenTokens.add(pageToken)) {
        throw CloudCatalogFetchException(provider, null, "INCOMPLETE_PAGINATION", "Gemini pagination repeated a page token; snapshot was rejected.")
      }
    } while (pageToken != null)

    ensureCredentialStillCurrent(apiKey)
    val observations = items.map { model ->
      val id = model.string("name")!!.removePrefix("models/")
      val fields = geminiMeaningfulFields(model)
      CloudCatalogObservation(provider, id, sourceUrl, model.toString(), fields)
    }
    validateCompleteCatalog(provider, observations)
    return CloudCatalogFetchResult(provider, sourceUrl, System.currentTimeMillis(), pages, observations, isComplete = true)
  }

  private fun ensureCredentialStillCurrent(requested: String) {
    if (!isCloudCatalogCredentialCurrent(requested, credentials.getApiKey(provider))) {
      throw CloudCatalogFetchException(provider, null, "CREDENTIAL_CHANGED", "Gemini API key changed during catalog retrieval; result discarded.")
    }
  }
}

class OpenRouterCloudCatalogResolverSource @Inject constructor(
  private val httpClient: HttpClient,
  private val credentials: CloudCredentialStore,
) : CloudCatalogResolverSource {
  override val provider = CloudProvider.OPENROUTER
  override val sourceUrl = "https://openrouter.ai/api/v1/models"

  override suspend fun retrieve(): CloudCatalogFetchResult = retrieveCatalog(apiKey = null)

  override suspend fun retrieveForPicker(apiKey: String?): CloudCatalogFetchResult {
    val key = apiKey ?: credentials.getApiKey(provider)
      ?: throw CloudCatalogFetchException(provider, null, "CREDENTIAL_UNAVAILABLE", "OpenRouter catalog retrieval requires a configured API key.")
    val result = retrieveCatalog(key)
    if (!isCloudCatalogCredentialCurrent(key, credentials.getApiKey(provider))) {
      throw CloudCatalogFetchException(provider, null, "CREDENTIAL_CHANGED", "OpenRouter API key changed during catalog retrieval; result discarded.")
    }
    return result
  }

  private suspend fun retrieveCatalog(apiKey: String?): CloudCatalogFetchResult {
    currentCoroutineContext().ensureActive()
    val pages = mutableListOf<String>()
    val observations = mutableListOf<CloudCatalogObservation>()
    val seenIds = mutableSetOf<String>()
    var offset = 0
    var expectedTotal: Int? = null
    while (true) {
      currentCoroutineContext().ensureActive()
      val response = try {
        httpClient.get(sourceUrl) {
          apiKey?.let { header(HttpHeaders.Authorization, "Bearer $it") }
          header("HTTP-Referer", "https://github.com/bv9522/gallery")
          header("X-Title", "Google AI Edge Gallery")
          parameter("output_modalities", "all")
          parameter("limit", 1000)
          parameter("offset", offset)
        }
      } catch (failure: kotlinx.coroutines.CancellationException) {
        throw failure
      } catch (failure: Throwable) {
        throw CloudCatalogFetchException(provider, null, "NETWORK_ERROR", "OpenRouter catalog retrieval failed before a complete snapshot was received.", failure)
      }
      if (!response.status.isSuccess()) {
        val status = response.status.value
        throw CloudCatalogFetchException(
          provider, status, if (status == 401 || status == 403) "AUTHENTICATION_FAILED" else "HTTP_ERROR",
          "OpenRouter catalog request failed with HTTP $status.",
        )
      }
      val body = response.bodyAsText()
      pages += body
      val root = parseProviderJson(provider, body, "OpenRouter response is not valid JSON.")
      val models = root["data"] as? JsonArray
        ?: throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "OpenRouter response did not contain a data array.")
      val totalCount = root.int("total_count")
        ?: throw CloudCatalogFetchException(provider, null, "INCOMPLETE_CATALOG", "OpenRouter response did not contain a valid total_count; snapshot was rejected.")
      if (totalCount < 0 || (expectedTotal != null && expectedTotal != totalCount)) {
        throw CloudCatalogFetchException(provider, null, "INCOMPLETE_CATALOG", "OpenRouter total_count changed or was invalid during pagination; snapshot was rejected.")
      }
      expectedTotal = totalCount
      models.forEach { item ->
        val model = item as? JsonObject
          ?: throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "OpenRouter response contains a non-object model entry.")
        val id = model.string("id")?.takeIf { it.isNotBlank() }
          ?: throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "OpenRouter response contains a model without an exact ID.")
        if (!seenIds.add(id)) {
          throw CloudCatalogFetchException(provider, null, "INCOMPLETE_PAGINATION", "OpenRouter pagination returned a repeated model ID; snapshot was rejected.")
        }
        observations += CloudCatalogObservation(provider, id, sourceUrl, model.toString(), openRouterMeaningfulFields(model))
      }
      val links = root["links"] as? JsonObject
        ?: throw CloudCatalogFetchException(provider, null, "INCOMPLETE_CATALOG", "OpenRouter response did not contain pagination links; snapshot was rejected.")
      if ("next" !in links || (links["next"] != kotlinx.serialization.json.JsonNull && links["next"] !is JsonPrimitive)) {
        throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "OpenRouter response contained malformed pagination links.")
      }
      val next = (links["next"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
      if (links["next"] != kotlinx.serialization.json.JsonNull && next == null) {
        throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "OpenRouter response contained a malformed next-page link.")
      }
      if (next == null) {
        if (observations.size != totalCount) {
          throw CloudCatalogFetchException(provider, null, "INCOMPLETE_CATALOG", "OpenRouter pagination ended before total_count models were retrieved; snapshot was rejected.")
        }
        break
      }
      val nextUrl = validateOpenRouterNextLink(provider, next, offset, models.size)
      if (models.isEmpty()) {
        throw CloudCatalogFetchException(provider, null, "INCOMPLETE_PAGINATION", "OpenRouter pagination made no progress; snapshot was rejected.")
      }
      offset += models.size
      if (offset >= totalCount) {
        throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "OpenRouter pagination advertised a next page after total_count was reached.")
      }
      // The next-link is provider-generated, but only its validated offset is followed. Query
      // filters remain fixed so every page belongs to the same complete catalog.
      if (nextUrl != offset) {
        throw CloudCatalogFetchException(provider, null, "INCOMPLETE_PAGINATION", "OpenRouter pagination skipped or repeated an offset; snapshot was rejected.")
      }
    }
    validateCompleteCatalog(provider, observations)
    return CloudCatalogFetchResult(provider, sourceUrl, System.currentTimeMillis(), pages, observations, isComplete = true)
  }
}

private fun parseProviderJson(provider: CloudProvider, body: String, message: String): JsonObject = try {
  Json.parseToJsonElement(body) as? JsonObject
    ?: throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", message)
} catch (failure: CloudCatalogFetchException) {
  throw failure
} catch (failure: Throwable) {
  throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", message, failure)
}

internal fun validateCompleteCatalog(provider: CloudProvider, observations: List<CloudCatalogObservation>) {
  if (observations.isEmpty()) {
    throw CloudCatalogFetchException(provider, null, "EMPTY_CATALOG", "Provider returned an empty catalog; snapshot was rejected to avoid false disappearance records.")
  }
  if (observations.any { it.provider != provider } || observations.any { it.exactModelId.isBlank() } ||
    observations.map { it.exactModelId }.toSet().size != observations.size) {
    throw CloudCatalogFetchException(provider, null, "INVALID_IDENTITY_SET", "Catalog contained blank or duplicate IDs or crossed provider identity boundaries.")
  }
}

internal fun geminiMeaningfulFields(model: JsonObject): JsonObject = buildJsonObject {
  model["displayName"]?.let { put("displayName", it) }
  model["description"]?.let { put("description", it) }
  model["inputTokenLimit"]?.let { put("inputTokenLimit", it) }
  model["outputTokenLimit"]?.let { put("outputTokenLimit", it) }
  model["supportedGenerationMethods"]?.let { put("supportedGenerationMethods", sortArray(it)) }
  put("generationMethodsReported", JsonPrimitive(model["supportedGenerationMethods"] is JsonArray))
}

internal fun openRouterMeaningfulFields(model: JsonObject): JsonObject = buildJsonObject {
  model["name"]?.let { put("displayName", it) }
  model["description"]?.let { put("description", it) }
  (model["architecture"] as? JsonObject)?.get("provider")?.let { put("providerAttribution", it) }
  (model["architecture"] as? JsonObject)?.get("input_modalities")?.let { put("input_modalities", sortArray(it)) }
  (model["architecture"] as? JsonObject)?.get("output_modalities")?.let { put("output_modalities", sortArray(it)) }
  model["context_length"]?.let { put("context_length", it) }
  (model["top_provider"] as? JsonObject)?.get("max_completion_tokens")?.let { put("max_completion_tokens", it) }
  model["pricing"]?.let { put("pricing", normalizeOpenRouterPricing(it)) }
  model["supported_parameters"]?.let { put("supported_parameters", sortArray(it)) }
  model["endpoints"]?.let { put("endpoints", sortArray(it)) }
  model["per_request_limits"]?.let { put("per_request_limits", it) }
  model["canonical_slug"]?.let { put("canonical_slug", it) }
  model["hugging_face_id"]?.let { put("hugging_face_id", it) }
  model["expiration_date"]?.let { put("expiration_date", it) }
  model["created"]?.let { put("created", it) }
  model["description_url"]?.let { put("description_url", it) }
  model["url"]?.let { put("url", it) }
}

internal fun normalizeOpenRouterPricing(value: JsonElement): JsonElement = if (value is JsonObject) {
  JsonObject(value.mapValues { (key, raw) ->
    if (key in setOf("prompt", "completion", "input_cache_read", "input_cache_write", "input_cache_write_1h", "internal_reasoning", "audio", "audio_output", "input_audio_cache", "image") && raw is JsonPrimitive) {
      val number = raw.content.toBigDecimalOrNull()
      if (number != null && number >= java.math.BigDecimal.ZERO) {
        JsonPrimitive(number.movePointRight(6).stripTrailingZeros())
      } else raw
    } else raw
  })
} else value

private fun sortArray(element: JsonElement): JsonElement = if (element is JsonArray) {
  JsonArray(element.sortedBy { CloudCatalogFingerprint.canonical(it) })
} else element

private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)
  ?.takeIf { it.isString }
  ?.contentOrNull

private fun JsonObject.int(name: String): Int? = (this[name] as? JsonPrimitive)
  ?.takeIf { !it.isString }
  ?.contentOrNull
  ?.toIntOrNull()

private fun validateOpenRouterNextLink(
  provider: CloudProvider,
  next: String,
  currentOffset: Int,
  pageSize: Int,
): Int {
  val parsed = runCatching { io.ktor.http.Url("https://openrouter.ai$next") }.getOrNull()
    ?: throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "OpenRouter returned an invalid next-page link.")
  if (parsed.protocol.name != "https" || parsed.host != "openrouter.ai" || parsed.encodedPath != "/api/v1/models" ||
    parsed.parameters.names() != setOf("output_modalities", "limit", "offset") ||
    parsed.parameters["output_modalities"] != "all" || parsed.parameters["limit"] != "1000") {
    throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "OpenRouter returned an unexpected next-page link.")
  }
  val offset = parsed.parameters["offset"]?.toIntOrNull()
    ?: throw CloudCatalogFetchException(provider, null, "MALFORMED_RESPONSE", "OpenRouter returned a malformed pagination offset.")
  if (offset <= currentOffset || offset != currentOffset + pageSize) {
    throw CloudCatalogFetchException(provider, null, "INCOMPLETE_PAGINATION", "OpenRouter pagination skipped or repeated an offset; snapshot was rejected.")
  }
  return offset
}
