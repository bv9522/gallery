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

import java.math.BigDecimal
import java.security.MessageDigest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Explicit durable resolver states; values are persisted as stable proto strings. */
enum class CloudResolverStatus {
  PENDING,
  RUNNING,
  COMPLETED,
  PARTIALLY_COMPLETED,
  INTERRUPTED,
  FAILED,
  PROVIDER_UNAVAILABLE,
}

enum class CloudResolverRetrievalStatus { PENDING, RUNNING, SUCCEEDED, FAILED, PROVIDER_UNAVAILABLE }
enum class CloudResolverPresenceStatus { PRESENT, DISAPPEARED }
enum class CloudResolverResearchStatus { PENDING, RUNNING, COMPLETED, PARTIALLY_COMPLETED, INTERRUPTED, FAILED }

/** Provider-native catalog object plus the meaningful, provider-scoped fields used for comparison. */
data class CloudCatalogObservation(
  val provider: CloudProvider,
  val exactModelId: String,
  val sourceUrl: String,
  val rawModelJson: String,
  val fields: JsonObject,
) {
  val modelMetadataFingerprint: String get() = CloudCatalogFingerprint.model(provider, fields)
}

data class CloudCatalogFetchResult(
  val provider: CloudProvider,
  val sourceUrl: String,
  val retrievedAtEpochMillis: Long,
  /** Exact HTTP response bodies, one per page, retained verbatim inside the compressed snapshot. */
  val rawResponsePages: List<String>,
  val observations: List<CloudCatalogObservation>,
  /** True only after the provider-specific adapter establishes end-of-catalog completeness. */
  val isComplete: Boolean = false,
) {
  val identityFingerprint: String get() = CloudModelRegistrySnapshotFingerprint.sha256(
    observations.map { provider.name to it.exactModelId }.toSet()
  )
  val metadataFingerprint: String get() = CloudCatalogFingerprint.catalog(observations)
}

class CloudCatalogFetchException(
  val provider: CloudProvider,
  val httpStatus: Int?,
  val safeCode: String,
  message: String,
  cause: Throwable? = null,
) : IllegalStateException(message, cause)

/**
 * Metadata hashing is deliberately separate from the adopted Post 1 identity fingerprint.
 * Object properties are sorted; set-like catalog arrays are sorted; explicit null and empty
 * remain distinct; missing properties remain absent. Original HTTP bodies are never normalized.
 */
internal object CloudCatalogFingerprint {
  private val setLikeArrayNames = setOf(
    "input_modalities", "output_modalities", "supportedGenerationMethods", "supported_parameters",
    "endpoints", "documentation_urls", "supportedGenerationMethods",
  )

  fun model(provider: CloudProvider, fields: JsonObject): String =
    sha256("${provider.name}\u0000${canonical(fields)}")

  fun snapshot(provider: CloudProvider, rawResponsePages: List<String>): String = sha256(buildString {
    append(provider.name).append('\u0000')
    rawResponsePages.forEach { page -> append(page.toByteArray(Charsets.UTF_8).size).append(':').append(page) }
  })

  fun catalog(observations: List<CloudCatalogObservation>): String {
    val bytes = observations.sortedWith(compareBy<CloudCatalogObservation> { it.provider.name }.thenBy { it.exactModelId }).joinToString(separator = "", postfix = "") {
      "${it.provider.name}\u0000${it.exactModelId}\u0000${canonical(it.fields)}\n"
    }
    return sha256(bytes)
  }

  fun canonical(element: JsonElement): String = canonical(element, null)

  private fun canonical(element: JsonElement, propertyName: String?): String = when (element) {
    is JsonObject -> element.keys.sorted().joinToString(prefix = "{", postfix = "}", separator = ",") { key ->
      "${quote(key)}:${canonical(element.getValue(key), key)}"
    }
    is JsonArray -> {
      val values = element.map { canonical(it, null) }
      val sorted = if (propertyName in setLikeArrayNames) values.sorted() else values
      sorted.joinToString(prefix = "[", postfix = "]", separator = ",")
    }
    JsonNull -> "null"
    is JsonPrimitive -> if (element.isString) quote(element.content) else canonicalPrimitive(element)
  }

  private fun canonicalPrimitive(value: JsonPrimitive): String {
    if (value.booleanOrNull != null) return value.content
    if (value.content == "NaN" || value.content == "Infinity" || value.content == "-Infinity") return quote(value.content)
    return runCatching { BigDecimal(value.content).stripTrailingZeros().toPlainString() }.getOrElse { value.content }
  }

  private fun quote(value: String): String = JsonPrimitive(value).toString()

  private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}

internal fun CloudCatalogObservation.toStoredJson(): JsonObject = buildJsonObject {
  put("provider", provider.name)
  put("id", exactModelId)
  put("source_url", sourceUrl)
  put("raw_model", kotlinx.serialization.json.Json.parseToJsonElement(rawModelJson))
  put("fields", fields)
  put("metadata_fingerprint", modelMetadataFingerprint)
}
