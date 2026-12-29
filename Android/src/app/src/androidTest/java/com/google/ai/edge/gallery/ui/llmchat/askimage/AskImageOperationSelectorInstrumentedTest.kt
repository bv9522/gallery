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

package com.google.ai.edge.gallery.ui.llmchat.askimage

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AskImageOperationSelectorInstrumentedTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun sharedOperationSelectorDisplaysAndChangesTheSelectedOperation() {
    var selected by mutableStateOf(AskImageOperation.UNDERSTANDING)
    compose.setContent {
      MaterialTheme {
        AskImageOperationSelector(
          selectedOperation = selected,
          availableOperations = listOf(
            AskImageOperation.UNDERSTANDING,
            AskImageOperation.EDITING,
          ),
          enabled = true,
          onOperationSelected = { selected = it },
        )
      }
    }

    compose.onNodeWithText("Understand image").assertIsDisplayed()
    compose.onNodeWithTag("ask_image_operation_selector").performClick()
    compose.onNodeWithText("Edit image").performClick()
    compose.onNodeWithText("Edit image").assertIsDisplayed()
    compose.runOnIdle { assertEquals(AskImageOperation.EDITING, selected) }
  }

  @Test
  fun sharedImagePreviewExposesTheSameRemovableThumbnail() {
    val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
    var removed = false
    try {
      compose.setContent {
        MaterialTheme {
          AskImageImagePreview(
            bitmap = bitmap,
            contentDescription = "Selected image preview",
            onRemove = { removed = true },
          )
        }
      }

      compose.onNodeWithContentDescription("Selected image preview").assertIsDisplayed()
      compose.onNodeWithContentDescription("Remove image").performClick()
      compose.runOnIdle { assertTrue(removed) }
    } finally {
      bitmap.recycle()
    }
  }

  @Test
  fun sharedOperationSelectorKeepsUnsupportedOperationsOutOfTheMenu() {
    compose.setContent {
      MaterialTheme {
        AskImageOperationSelector(
          selectedOperation = AskImageOperation.UNDERSTANDING,
          availableOperations = localAskImageOperations(),
          enabled = true,
          onOperationSelected = {},
        )
      }
    }

    compose.onNodeWithText("Understand image").assertIsDisplayed()
    compose.onNodeWithTag("ask_image_operation_selector").assertIsDisplayed()
    compose.onNodeWithText("Edit image").assertDoesNotExist()
    compose.onNodeWithText("Generate image").assertDoesNotExist()
  }
}
