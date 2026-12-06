/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ChatModelIdentityTest {
  @Test
  fun cloudSelectionUsesProviderAndCanonicalModelId() {
    val model = CloudModel(
      provider = CloudProvider.OPENROUTER,
      id = "google/gemini-2.5-flash",
      displayName = "Gemini 2.5 Flash",
    )

    val identity = ChatModelSelection.Cloud(model).identity

    assertEquals("openrouter", identity.provider)
    assertEquals("google/gemini-2.5-flash", identity.modelId)
    assertEquals("Gemini 2.5 Flash", identity.displayName)
    assertEquals("openrouter:google/gemini-2.5-flash", identity.storageKey)
  }

  @Test
  fun sameModelIdFromDifferentProvidersHasDifferentConversationKeys() {
    val gemini = ChatModelIdentity("gemini_developer", "gemini-flash", "Gemini Flash")
    val openRouter = ChatModelIdentity("openrouter", "gemini-flash", "Gemini Flash")

    assertNotEquals(gemini.storageKey, openRouter.storageKey)
  }

  @Test
  fun blankProviderOrModelIdIsRejected() {
    assertThrows(IllegalArgumentException::class.java) {
      ChatModelIdentity("", "model-id", "Model")
    }
    assertThrows(IllegalArgumentException::class.java) {
      ChatModelIdentity("openrouter", " ", "Model")
    }
  }
}
