/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import com.google.ai.edge.gallery.services.semanticretrieval.EmbeddingModality

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

private const val OPENROUTER_EMBEDDING_CACHE_KEY = "OPENROUTER_EMBEDDINGS"
private const val OPENROUTER_EMBEDDING_CACHE_SCHEMA = 1

/**
 * Persists the dedicated OpenRouter embedding catalog under its own DataStore key.
 * It never shares the chat catalog's provider key, snapshot lifecycle, or refresh state.
 */
@Singleton
class OpenRouterEmbeddingCatalogRepository @Inject constructor(
  private val source: OpenRouterEmbeddingCatalogSource,
  private val credentials: CloudCredentialStore,
  private val dataStoreRepository: com.google.ai.edge.gallery.data.DataStoreRepository,
) {
  suspend fun refresh(): OpenRouterEmbeddingCatalogSnapshot {
    val requestedKey = credentials.getApiKey(CloudProvider.OPENROUTER)
      ?: throw CloudProviderException(CloudProvider.OPENROUTER, 401, "OpenRouter API key is not configured.")
    val fetched = source.retrieve()
    if (!isCloudCatalogCredentialCurrent(
        requestedKey,
        credentials.getApiKey(CloudProvider.OPENROUTER),
      )
    ) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER, null,
        "OpenRouter credentials changed during embedding catalog refresh; response discarded.",
      )
    }
    val snapshot = fetched.copy(isStale = false, refreshError = null)
    dataStoreRepository.saveCloudCatalogSnapshot(OPENROUTER_EMBEDDING_CACHE_KEY, snapshot.toEmbeddingCacheJson())
    return snapshot
  }

  suspend fun readCached(): OpenRouterEmbeddingCatalogSnapshot? {
    val json = dataStoreRepository.readCloudCatalogSnapshot(OPENROUTER_EMBEDDING_CACHE_KEY) ?: return null
    return runCatching { json.toOpenRouterEmbeddingSnapshot() }
      .getOrNull()
      ?.copy(isStale = true)
  }

  suspend fun clearCached() {
    dataStoreRepository.clearCloudCatalogSnapshot(OPENROUTER_EMBEDDING_CACHE_KEY)
  }
}

internal fun OpenRouterEmbeddingCatalogSnapshot.toEmbeddingCacheJson(): String = buildJsonObject {
  put("schemaVersion", OPENROUTER_EMBEDDING_CACHE_SCHEMA)
  put("retrievedAtEpochMillis", retrievedAtEpochMillis)
  put("totalCount", totalCount)
  put("sourceUrl", sourceUrl)
  put("models", buildJsonArray {
    models.forEach { model ->
      add(buildJsonObject {
        put("id", model.id)
        put("canonicalSlug", model.canonicalSlug?.let { JsonPrimitive(it) } ?: JsonNull)
        put("name", model.name)
        put("description", model.description?.let { JsonPrimitive(it) } ?: JsonNull)
        put("contextLength", model.contextLength?.let { JsonPrimitive(it) } ?: JsonNull)
        put("inputModalities", buildJsonArray {
          model.providerInputModalities.sortedBy { it.ordinal }.forEach { add(JsonPrimitive(it.name)) }
        })
        put("promptPricePerToken", model.promptPricePerToken?.let { JsonPrimitive(it) } ?: JsonNull)
        put("endpointPaths", buildJsonArray {
          model.endpointPaths.sorted().forEach { add(JsonPrimitive(it)) }
        })
      })
    }
  })
}.toString()

internal fun String.toOpenRouterEmbeddingSnapshot(): OpenRouterEmbeddingCatalogSnapshot {
  val root = Json.parseToJsonElement(this) as? JsonObject
    ?: throw IllegalArgumentException("Embedding catalog cache must be a JSON object.")
  require(root.intValue("schemaVersion") == OPENROUTER_EMBEDDING_CACHE_SCHEMA) {
    "Unsupported OpenRouter embedding catalog cache schema."
  }
  val models = root["models"] as? JsonArray
    ?: throw IllegalArgumentException("Embedding catalog cache is missing its models array.")
  val parsed = models.map { element ->
    val item = element as? JsonObject
      ?: throw IllegalArgumentException("Embedding catalog cache contains a malformed model.")
    val id = item.stringValue("id").also { require(it.isNotBlank()) }
    val inputModalities: JsonArray = item["inputModalities"] as? JsonArray ?: JsonArray(emptyList())
    val modalities = inputModalities.map { element ->
      EmbeddingModality.valueOf((element as JsonPrimitive).content)
    }.toSet()
    val endpointPaths: JsonArray = item["endpointPaths"] as? JsonArray ?: JsonArray(emptyList())
    val endpoints = endpointPaths.map { element ->
      (element as JsonPrimitive).content
    }.toSet()
    OpenRouterEmbeddingModel(
      id = id,
      canonicalSlug = item.nullableString("canonicalSlug"),
      name = item.stringValue("name"),
      description = item.nullableString("description"),
      contextLength = item.longValue("contextLength"),
      providerInputModalities = modalities,
      promptPricePerToken = item.nullableString("promptPricePerToken"),
      endpointPaths = endpoints,
    )
  }
  val total = root.intValue("totalCount")
  require(parsed.size == total && parsed.map { it.id }.toSet().size == parsed.size) {
    "Embedding catalog cache is incomplete or contains duplicate model IDs."
  }
  return OpenRouterEmbeddingCatalogSnapshot(
    retrievedAtEpochMillis = root.longValue("retrievedAtEpochMillis") ?: 0L,
    totalCount = total,
    models = parsed,
    sourceUrl = root.stringValue("sourceUrl"),
    isStale = true,
  )
}

private fun JsonObject.stringValue(key: String): String =
  (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull.orEmpty()

private fun JsonObject.nullableString(key: String): String? =
  (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonObject.intValue(key: String): Int =
  (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
    ?: throw IllegalArgumentException("Embedding catalog cache field $key is invalid.")

private fun JsonObject.longValue(key: String): Long? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
