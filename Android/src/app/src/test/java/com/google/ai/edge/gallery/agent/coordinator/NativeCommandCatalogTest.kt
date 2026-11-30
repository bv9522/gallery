/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.agent.coordinator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeCommandCatalogTest {
  @Test
  fun everyVisibleNativeCommandResolvesToItsDeclaredOperation() {
    val resolver = DeterministicIntentResolver()

    NativeCommandCatalog.suggestions.forEach { suggestion ->
      val resolution = resolver.resolve(suggestion.prompt)
      assertTrue(
        "Command '${suggestion.label}' must resolve deterministically.",
        resolution is IntentResolution.Resolved,
      )
      assertEquals(
        suggestion.operationId,
        (resolution as IntentResolution.Resolved).request.operationId,
      )
    }
  }

  @Test
  fun catalogIdentityAndDisplayFieldsAreUniqueAndNonBlank() {
    val suggestions = NativeCommandCatalog.suggestions
    assertTrue(suggestions.all { it.operationId.isNotBlank() && it.label.isNotBlank() && it.prompt.isNotBlank() })
    assertEquals(suggestions.size, suggestions.map { it.operationId }.toSet().size)
    assertEquals(suggestions.size, suggestions.map { it.label }.toSet().size)
  }

  @Test
  fun visibleCommandPromptsAreUnique() {
    assertEquals(
      NativeCommandCatalog.suggestions.size,
      NativeCommandCatalog.suggestions.map { it.prompt }.toSet().size,
    )
  }
}
