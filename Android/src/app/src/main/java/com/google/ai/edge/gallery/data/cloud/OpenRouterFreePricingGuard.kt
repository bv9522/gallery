/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 */

package com.google.ai.edge.gallery.data.cloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * OpenRouter provider.max_price only bounds prompt, completion, request, and image prices.
 * Reject Free dispatch when the current operation has an auxiliary charge that max_price cannot
 * bound, when conditional pricing overrides exist, or when a future pricing key is unknown.
 *
 * Auxiliary prices are independently freshness-sensitive: a stale zero is not proof that the
 * corresponding charge is still zero. Source details remain available for audit, but stale
 * normalized prices cannot authorize a Free request.
 */
internal fun openRouterFreePricingGuard(
  model: CloudModel,
  operation: CloudOperation,
  nowEpochMillis: Long = System.currentTimeMillis(),
  usesImageInput: Boolean = false,
): String? {
  val rawRates = model.pricing.otherRatesJson
  val rates = when {
    rawRates != null -> runCatching { Json.parseToJsonElement(rawRates) as? JsonObject }.getOrNull()
      ?: return "OpenRouter auxiliary pricing metadata is malformed; Gallery cannot verify a zero-cost route."
    model.pricing.sourceDetailsJson != null -> {
      val sourcePricing = runCatching {
        Json.parseToJsonElement(model.pricing.sourceDetailsJson) as? JsonObject
      }.getOrNull() ?: return "OpenRouter source pricing metadata is malformed; Gallery cannot verify a zero-cost route."
      JsonObject(sourcePricing.filterKeys { it !in setOf("prompt", "completion") })
    }
    model.id.equals("openrouter/free", ignoreCase = true) -> return null
    else -> return "OpenRouter auxiliary pricing metadata is missing; Gallery cannot verify a zero-cost route for this static model."
  }
  if (operation.inputModality == ModelModality.EMBEDDING && usesImageInput &&
    rates.keys.none { it == "image" || it == "image_token" }
  ) {
    return "OpenRouter image-embedding pricing metadata does not establish a separate zero-cost image rate."
  }
  if (rates.isEmpty()) return null

  val relevantUnboundedKeys = when (operation.inputModality) {
    ModelModality.AUDIO -> setOf("audio", "input_audio_cache")
    ModelModality.IMAGE -> setOf("image_token")
    ModelModality.VIDEO -> setOf("video", "audio", "input_audio_cache")
    ModelModality.FILE -> setOf("file", "document")
    ModelModality.EMBEDDING -> setOf("embedding", "image", "image_token", "request")
    ModelModality.TEXT, null -> emptySet()
  } + setOf("web_search")
  val universallyRelevantKeys = setOf(
    "input_cache_read", "input_cache_write", "input_cache_write_1h", "internal_reasoning",
  )
  val knownKeys = setOf(
    "audio", "audio_output", "image_output", "image_token", "input_audio_cache",
    "input_cache_read", "input_cache_write", "input_cache_write_1h", "internal_reasoning",
    "image", "request", "web_search", "video", "file", "document", "embedding", "discount", "overrides",
  )
  val hasRelevantUnboundedPrice = rates.keys.any { key ->
    key !in setOf("discount", "audio_output", "image_output", "image", "request") &&
      (key in relevantUnboundedKeys || key in universallyRelevantKeys ||
        key !in knownKeys || (key == "overrides" && (rates[key] as? JsonArray)?.isNotEmpty() == true))
  }
  if (hasRelevantUnboundedPrice && !cloudEvidenceObservationIsFresh(
      model.pricingEvidenceObservedAtEpochMillis(),
      nowEpochMillis,
      CloudEvidenceField.PRICING,
    )
  ) {
    return "OpenRouter auxiliary pricing evidence is stale, missing, or future-dated; Gallery cannot authorize this Free operation."
  }

  for ((key, value) in rates) {
    when {
      key == "discount" || key == "audio_output" || key == "image_output" ||
        (key == "image" && operation.inputModality != ModelModality.EMBEDDING) ||
        (key == "request" && operation.inputModality != ModelModality.EMBEDDING) -> Unit
      key == "overrides" -> {
        val overrides = value as? JsonArray
          ?: return "OpenRouter conditional pricing overrides are not understood; Gallery cannot verify a zero-cost route."
        if (overrides.isNotEmpty()) {
          return "OpenRouter conditional pricing overrides may add charges that Gallery cannot safely bound on a Free route."
        }
      }
      key !in knownKeys -> {
        return "OpenRouter reports an unrecognized auxiliary price '$key'; Gallery cannot safely authorize this Free operation."
      }
      key in relevantUnboundedKeys || key in universallyRelevantKeys -> {
        val price = when (value) {
          is JsonPrimitive -> value.contentOrNull?.toDoubleOrNull()
          else -> null
        }
        if (price == null || !price.isFinite() || price < 0.0 || price > 0.0) {
          return "OpenRouter reports a non-zero or unverified '$key' charge that provider.max_price cannot cap for this Free operation."
        }
      }
    }
  }
  return null
}
