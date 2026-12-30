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

import com.google.ai.edge.gallery.data.DataStoreRepository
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

private const val OPENROUTER_IMAGE_CACHE_KEY = "OPENROUTER_IMAGES"
private const val OPENROUTER_IMAGE_CACHE_SCHEMA = 1

/**
 * The dedicated Images API catalog has an independent cache and freshness lifecycle from the
 * OpenRouter Chat Completions catalog and the separate embeddings catalog.
 */
@Singleton
class OpenRouterImageCatalogRepository @Inject constructor(
  private val source: OpenRouterImageCatalogSource,
  private val credentials: CloudCredentialStore,
  private val dataStoreRepository: DataStoreRepository,
) {
  suspend fun refresh(): OpenRouterImageCatalogSnapshot {
    val requestedKey = credentials.getApiKey(CloudProvider.OPENROUTER)
      ?: throw CloudProviderException(
        CloudProvider.OPENROUTER, 401, "OpenRouter API key is not configured.",
      )
    val fetched = source.retrieve()
    if (!isCloudCatalogCredentialCurrent(
        requestedKey,
        credentials.getApiKey(CloudProvider.OPENROUTER),
      )
    ) {
      throw CloudProviderException(
        CloudProvider.OPENROUTER, null,
        "OpenRouter credentials changed during Images API catalog refresh; response discarded.",
      )
    }
    val snapshot = fetched.copy(isStale = false, refreshError = null)
    dataStoreRepository.saveCloudCatalogSnapshot(
      OPENROUTER_IMAGE_CACHE_KEY,
      snapshot.toImageCatalogCacheJson(),
    )
    return snapshot
  }

  suspend fun readCached(): OpenRouterImageCatalogSnapshot? {
    val json = dataStoreRepository.readCloudCatalogSnapshot(OPENROUTER_IMAGE_CACHE_KEY) ?: return null
    return runCatching { json.toOpenRouterImageCatalogSnapshot() }
      .getOrNull()
      ?.copy(isStale = true)
  }

  suspend fun clearCached() {
    dataStoreRepository.clearCloudCatalogSnapshot(OPENROUTER_IMAGE_CACHE_KEY)
  }
}

internal fun OpenRouterImageCatalogSnapshot.toImageCatalogCacheJson(): String = buildJsonObject {
  put("schemaVersion", OPENROUTER_IMAGE_CACHE_SCHEMA)
  put("retrievedAtEpochMillis", retrievedAtEpochMillis)
  put("totalCount", totalCount)
  put("sourceUrl", sourceUrl)
  put("models", buildJsonArray {
    models.forEach { model ->
      add(buildJsonObject {
        put("id", model.id)
        put("name", model.name)
        put("description", model.description?.let { JsonPrimitive(it) } ?: JsonNull)
        put("inputModalities", buildJsonArray {
          model.inputModalities.sortedBy { it.ordinal }.forEach { add(JsonPrimitive(it.name)) }
        })
        put("outputModalities", buildJsonArray {
          model.outputModalities.sortedBy { it.ordinal }.forEach { add(JsonPrimitive(it.name)) }
        })
        put("supportedParameters", buildJsonArray {
          model.supportedParameters.sorted().forEach { add(JsonPrimitive(it)) }
        })
        put("maxReferenceImages", model.maxReferenceImages)
        put("endpointPath", model.endpointPath?.let { JsonPrimitive(it) } ?: JsonNull)
        put("endpointFetchError", model.endpointFetchError?.let { JsonPrimitive(it) } ?: JsonNull)
        put("providerEndpoints", buildJsonArray {
          model.providerEndpoints.forEach { endpoint ->
            add(buildJsonObject {
              put("providerName", endpoint.providerName)
              put("providerSlug", endpoint.providerSlug)
              put("providerTag", endpoint.providerTag?.let { JsonPrimitive(it) } ?: JsonNull)
              put("inputModalities", buildJsonArray {
                endpoint.inputModalities.sortedBy { it.ordinal }.forEach { add(JsonPrimitive(it.name)) }
              })
              put("outputModalities", buildJsonArray {
                endpoint.outputModalities.sortedBy { it.ordinal }.forEach { add(JsonPrimitive(it.name)) }
              })
              put("supportedParameters", buildJsonArray {
                endpoint.supportedParameters.sorted().forEach { add(JsonPrimitive(it)) }
              })
              put("maxReferenceImages", endpoint.maxReferenceImages)
              put("supportsStreaming", endpoint.supportsStreaming)
              put("prices", buildJsonArray {
                endpoint.prices.forEach { price ->
                  add(buildJsonObject {
                    put("billable", price.billable)
                    put("unit", price.unit)
                    put("costUsd", price.costUsd)
                  })
                }
              })
            })
          }
        })
      })
    }
  })
}.toString()

internal fun String.toOpenRouterImageCatalogSnapshot(): OpenRouterImageCatalogSnapshot {
  val root = Json.parseToJsonElement(this) as? JsonObject
    ?: throw IllegalArgumentException("OpenRouter Images API cache must be a JSON object.")
  require(root.intValue("schemaVersion") == OPENROUTER_IMAGE_CACHE_SCHEMA) {
    "Unsupported OpenRouter Images API cache schema."
  }
  val models = root["models"] as? JsonArray
    ?: throw IllegalArgumentException("OpenRouter Images API cache is missing its models array.")
  val parsed = models.map { element ->
    val item = element as? JsonObject
      ?: throw IllegalArgumentException("OpenRouter Images API cache contains a malformed model.")
    val id = item.stringValue("id").also { require(it.isNotBlank()) }
    val providerEndpoints = (item["providerEndpoints"] as? JsonArray).orEmpty().map { endpointElement ->
      val endpoint = endpointElement as? JsonObject
        ?: throw IllegalArgumentException("OpenRouter Images API cache contains a malformed endpoint.")
      val prices = (endpoint["prices"] as? JsonArray).orEmpty().map { priceElement ->
        val price = priceElement as? JsonObject
          ?: throw IllegalArgumentException("OpenRouter Images API cache contains a malformed price.")
        OpenRouterImagePrice(
          billable = price.stringValue("billable"),
          unit = price.stringValue("unit"),
          costUsd = price.doubleValue("costUsd")
            ?: throw IllegalArgumentException("OpenRouter Images API cache contains an invalid price."),
        )
      }
      OpenRouterImageProviderEndpoint(
        providerName = endpoint.stringValue("providerName"),
        providerSlug = endpoint.stringValue("providerSlug"),
        providerTag = endpoint.nullableString("providerTag"),
        inputModalities = endpoint.modalitySet("inputModalities"),
        outputModalities = endpoint.modalitySet("outputModalities"),
        supportedParameters = endpoint.stringSet("supportedParameters"),
        maxReferenceImages = endpoint.intValue("maxReferenceImages"),
        supportsStreaming = endpoint.booleanValue("supportsStreaming"),
        prices = prices,
      )
    }
    OpenRouterImageModel(
      id = id,
      name = item.stringValue("name"),
      description = item.nullableString("description"),
      inputModalities = item.modalitySet("inputModalities"),
      outputModalities = item.modalitySet("outputModalities"),
      supportedParameters = item.stringSet("supportedParameters"),
      maxReferenceImages = item.intValue("maxReferenceImages"),
      endpointPath = item.nullableString("endpointPath"),
      providerEndpoints = providerEndpoints,
      endpointFetchError = item.nullableString("endpointFetchError"),
    )
  }
  val total = root.intValue("totalCount")
  require(parsed.size == total && parsed.map { it.id }.toSet().size == parsed.size) {
    "OpenRouter Images API cache is incomplete or contains duplicate model IDs."
  }
  return OpenRouterImageCatalogSnapshot(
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
    ?: throw IllegalArgumentException("OpenRouter Images API cache field $key is invalid.")

private fun JsonObject.doubleValue(key: String): Double? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()

private fun JsonObject.booleanValue(key: String): Boolean =
  (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: false

private fun JsonObject.longValue(key: String): Long? =
  (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

private fun JsonObject.stringSet(key: String): Set<String> =
  (this[key] as? JsonArray).orEmpty().mapNotNull {
    (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
  }.toSet()

private fun JsonObject.modalitySet(key: String): Set<ModelModality> =
  stringSet(key).mapNotNull { runCatching { ModelModality.valueOf(it) }.getOrNull() }.toSet()
