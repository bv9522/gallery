/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.agent.coordinator

/** Small, user-visible set of commands guaranteed to match deterministic intent aliases. */
data class NativeCommandSuggestion(
  val operationId: String,
  val label: String,
  val prompt: String,
)

object NativeCommandCatalog {
  val suggestions = listOf(
    NativeCommandSuggestion(
      operationId = "android.device.battery_status",
      label = "Battery status",
      prompt = "battery status",
    ),
    NativeCommandSuggestion(
      operationId = "android.device.info",
      label = "Device information",
      prompt = "device info",
    ),
  )
}
