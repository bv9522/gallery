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
 */
internal fun openRouterFreePricingGuard(model: CloudModel, operation: CloudOperation): String? {
  val raw = model.pricing.otherRatesJson ?: return null
  val rates = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
    ?: return "OpenRouter auxiliary pricing metadata is malformed; Gallery cannot verify a zero-cost route."
  val relevantUnboundedKeys = when (operation.inputModality) {
    ModelModality.AUDIO -> setOf("audio", "input_audio_cache")
    ModelModality.IMAGE -> setOf("image_token")
    ModelModality.VIDEO -> setOf("video", "audio", "input_audio_cache")
    ModelModality.FILE -> setOf("file", "document")
    ModelModality.EMBEDDING -> setOf("embedding")
    ModelModality.TEXT, null -> emptySet()
  } + setOf("web_search")
  val knownKeys = setOf(
    "audio", "audio_output", "image_output", "image_token", "input_audio_cache",
    "input_cache_read", "input_cache_write", "input_cache_write_1h", "internal_reasoning",
    "image", "request", "web_search", "video", "file", "document", "embedding", "discount", "overrides",
  )
  for ((key, value) in rates) {
    when {
      key == "discount" || key == "audio_output" || key == "image_output" ||
        key == "image" || key == "request" -> Unit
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
      key in relevantUnboundedKeys ||
        key in setOf("input_cache_read", "input_cache_write", "input_cache_write_1h", "internal_reasoning") -> {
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
