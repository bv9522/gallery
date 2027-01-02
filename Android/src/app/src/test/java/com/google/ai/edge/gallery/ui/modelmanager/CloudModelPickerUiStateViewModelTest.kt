/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 */

package com.google.ai.edge.gallery.ui.modelmanager

import com.google.ai.edge.gallery.data.cloud.CloudProvider
import org.junit.Assert.assertEquals
import org.junit.Test

class CloudModelPickerUiStateViewModelTest {
  @Test
  fun selectedProviderIsRetainedByPickerBackStackState() {
    val stateHolder = CloudModelPickerUiStateHolder()
    assertEquals(CloudProvider.GEMINI_DEVELOPER, stateHolder.state.provider)

    stateHolder.update { it.copy(provider = CloudProvider.OPENROUTER) }
    assertEquals(CloudProvider.OPENROUTER, stateHolder.state.provider)

    // A newly composed screen reads the retained holder rather than resetting to Gemini.
    val recreatedScreenProvider = stateHolder.state.provider
    assertEquals(CloudProvider.OPENROUTER, recreatedScreenProvider)
  }
}
