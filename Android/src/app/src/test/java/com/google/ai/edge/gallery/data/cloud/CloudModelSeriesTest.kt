/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */
package com.google.ai.edge.gallery.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudModelSeriesTest {
  @Test
  fun geminiSeriesUsesOnlyRegisteredExactModelIds() {
    assertEquals("Flash", geminiModelSeries("gemini-2.5-flash"))
    assertEquals("Pro", geminiModelSeries("gemini-3.1-pro-preview"))
    assertEquals("Lite", geminiModelSeries("gemini-3.1-flash-lite"))
    assertEquals("Nano", geminiModelSeries("gemini-nano-banana-2.1"))
    assertEquals("Lyria", geminiModelSeries("lyria-3.5"))
    assertEquals("Flash", geminiModelSeries("GEMINI-2.5-FLASH"))
    assertEquals(null, geminiModelSeries("gemini-unregistered-flash"))
    assertEquals(null, geminiModelSeries("future-pro-model"))
  }

  @Test
  fun openRouterSeriesUsesExactIdsOrBoundedNamedCatalogEvidence() {
    assertEquals("Flash", openRouterModelSeries("google/gemini-2.5-flash", "Gemini 2.5 Flash"))
    assertEquals("Flash", openRouterModelSeries("google/gemini-2.5-flash:free", "Gemini 2.5 Flash (free)"))
    assertEquals(
      "Super",
      openRouterModelSeries("nvidia/nemotron-3.5-super-vl", "NVIDIA: Nemotron 3.5 Super VL"),
    )
    assertEquals("Super", openRouterModelSeries("nvidia/recorded-model", "Nemotron 3.5 Super VL"))
    assertEquals("Coder", openRouterModelSeries("qwen/qwen3-coder", "Qwen3 Coder"))
    assertEquals("Lyria", openRouterModelSeries("google/lyria-3.5", "Lyria 3.5"))
    assertEquals(null, openRouterModelSeries("some-vendor/model-super", "Marketing Super model"))
    assertEquals(null, openRouterModelSeries("some-vendor/model", "A descriptive text mentioning Coder"))
    assertEquals(null, openRouterModelSeries("some-vendor/model", "Some architecture family"))
  }

  @Test
  fun unknownSeriesIsNeverOfferedAsASelectableFilterValue() {
    assertTrue(isRecognizedCloudModelSeries("Flash"))
    assertTrue(isRecognizedCloudModelSeries("Super"))
    assertFalse(isRecognizedCloudModelSeries("Unknown"))
    assertFalse(isRecognizedCloudModelSeries("Other"))
    assertFalse(isRecognizedCloudModelSeries(null))
  }
}
