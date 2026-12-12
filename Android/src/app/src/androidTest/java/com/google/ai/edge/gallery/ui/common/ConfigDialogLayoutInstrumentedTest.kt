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

package com.google.ai.edge.gallery.ui.common

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Guards the shared phone-width ConfigDialog footer against vertically wrapped actions. */
class ConfigDialogLayoutInstrumentedTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun restoreCancelAndOkRemainVisibleAndCancelOkShareOneRow() {
    var applied = false
    compose.setContent {
      MaterialTheme {
        ConfigDialog(
          title = "Model settings",
          configs = emptyList(),
          initialValues = emptyMap(),
          onDismissed = {},
          onOk = { _, _, _ -> applied = true },
        )
      }
    }

    compose.waitUntil(timeoutMillis = 5_000) {
      compose.onAllNodesWithText("OK").fetchSemanticsNodes().isNotEmpty()
    }
    val restore = compose.onNodeWithText("Restore default")
    val cancel = compose.onNodeWithText("Cancel")
    val ok = compose.onNodeWithText("OK")
    restore.assertIsDisplayed()
    cancel.assertIsDisplayed()
    ok.assertIsDisplayed()

    val restoreBounds = restore.fetchSemanticsNode().boundsInRoot
    val cancelBounds = cancel.fetchSemanticsNode().boundsInRoot
    val okBounds = ok.fetchSemanticsNode().boundsInRoot
    assertEquals("Cancel and OK should share a horizontal action row", cancelBounds.center.y, okBounds.center.y, 1f)
    assertTrue(
      "Restore and Cancel should be adjacent rather than spread across the footer",
      cancelBounds.left - restoreBounds.right <= with(compose.density) { 8.dp.toPx() },
    )

    ok.performClick()
    compose.runOnIdle { assertEquals(true, applied) }
  }
}
