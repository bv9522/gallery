/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.data.cloud

/**
 * Series aliases are deliberately small and evidence-based. Gemini entries are exact model IDs;
 * OpenRouter entries are either those same explicit Gemini IDs, or vendor-qualified product
 * records whose catalog ID/name identifies a real series. Descriptions and architecture labels
 * are not series evidence.
 */
private val geminiSeriesByExactModelId = buildMap {
  putAll(
    listOf(
      "gemini-2.0-flash", "gemini-2.0-flash-001", "gemini-2.0-flash-exp",
      "gemini-2.5-flash", "gemini-2.5-flash-preview", "gemini-3-flash-preview", "gemini-3.5-flash",
      "gemini-3.6-flash", "gemini-3.7-flash", "gemini-3.8-flash",
      "gemini-2.5-flash-image", "gemini-3.1-flash-image", "gemini-3.1-flash-live-preview",
      "gemini-3.1-flash-tts-preview",
    ).associateWith { "Flash" },
  )
  putAll(
    listOf(
      "gemini-2.0-flash-lite", "gemini-2.0-flash-lite-001", "gemini-2.5-flash-lite",
      "gemini-3.1-flash-lite", "gemini-3.1-flash-lite-image", "gemini-3.5-flash-lite", "gemini-3.8-flash-lite-tts",
    ).associateWith { "Lite" },
  )
  putAll(
    listOf(
      "gemini-2.5-pro", "gemini-3-pro-preview", "gemini-3-pro-image", "gemini-3.1-pro-preview",
      "gemini-2.5-pro-preview-tts",
    ).associateWith { "Pro" },
  )
  putAll(
    listOf(
      "gemini-nano-banana-3", "gemini-nano-banana-2.1", "gemini-nano-banana-2",
      "gemini-nano-banana-2-lite",
    ).associateWith { "Nano" },
  )
  putAll(
    listOf("lyria-realtime-exp", "lyria-3.5", "lyria-3-clip-preview", "lyria-3-pro-preview")
      .associateWith { "Lyria" },
  )
}

private val recognizedSeries = setOf("Coder", "Flash", "Lite", "Lyria", "Nano", "Pro", "Super")

/** Gemini series use explicit provider model IDs, not token searches. */
internal fun geminiModelSeries(modelId: String): String? =
  geminiSeriesByExactModelId[modelId.lowercase()]

/**
 * Resolve a provider model to a recognized Series. OpenRouter's architecture field is purposely
 * not an argument: it reports broad architecture/family groupings, not product Series.
 */
internal fun openRouterModelSeries(modelId: String, displayName: String): String? {
  val id = modelId.trim().lowercase().removeSuffix(":free").removeSuffix(":nitro")
  val geminiId = when {
    id.startsWith("google/") -> id.removePrefix("google/")
    id.startsWith("gemini-") -> id
    else -> null
  }
  geminiId?.let { geminiModelSeries(it) }?.let { return it }

  // Exact catalog-name aliases are vendor-scoped; generic descriptions and architecture labels
  // never establish a product Series.
  val catalogName = openRouterBaseName(displayName).lowercase()
  if (id == "nvidia/nemotron-3.5-super-vl" ||
    (id.startsWith("nvidia/") && catalogName == "nemotron 3.5 super vl")) return "Super"

  // Coder is a named Qwen product line. Exact IDs are preferred; exact vendor-qualified catalog
  // names are accepted as a bounded alias for provider ID variants.
  if (id in openRouterCoderModelIds ||
    (id.startsWith("qwen/") && catalogName in openRouterCoderCatalogNames)) return "Coder"

  // Lyria is a named Google audio-model line when its exact catalog model ID identifies it.
  if (id in openRouterLyriaModelIds) return "Lyria"

  return null
}

private val openRouterCoderModelIds = setOf(
  "qwen/qwen3-coder",
  "qwen/qwen2.5-coder-32b-instruct",
  "qwen/qwen2.5-coder-7b-instruct",
  "qwen/qwen2.5-coder-3b-instruct",
)

private val openRouterLyriaModelIds = setOf(
  "google/lyria-3.5",
  "google/lyria-3-clip-preview",
  "google/lyria-3-pro-preview",
)

private val openRouterCoderCatalogNames = setOf(
  "qwen3 coder",
  "qwen2.5 coder 32b instruct",
  "qwen2.5 coder 7b instruct",
  "qwen2.5 coder 3b instruct",
)

/** Shared UI guard: unknown or stale cache values never become selectable Series options. */
internal fun isRecognizedCloudModelSeries(series: String?): Boolean = series in recognizedSeries

private fun openRouterBaseName(name: String): String =
  name.trim()
    .replace(Regex("(?i)^(?:nvidia|qwen|google):\\s*"), "")
    .replace(Regex("(?i)\\s*\\(free\\)$"), "")
    .trim()
