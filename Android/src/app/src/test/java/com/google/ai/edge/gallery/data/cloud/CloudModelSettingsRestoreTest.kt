/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.data.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudModelSettingsRestoreTest {
  @Test
  fun restoresProviderQualifiedNonDefaultSettings() {
    val restored = restoreCloudModelSettings(
      """{"temperature":1.25,"maxOutputTokens":2048}""",
      outputTokenLimit = 4096,
    )
    assertEquals(1.25f, restored.temperature)
    assertEquals(2048, restored.maxOutputTokens)
  }

  @Test
  fun clampsRestoredOutputToCurrentModelLimit() {
    val restored = restoreCloudModelSettings(
      """{"temperature":0.7,"maxOutputTokens":8192}""",
      outputTokenLimit = 1024,
    )
    assertEquals(1024, restored.maxOutputTokens)
  }

  @Test
  fun restoresThinkingLevelOnlyWhenExplicitlySupportedBySelectedModel() {
    assertEquals(
      CloudThinkingLevel.HIGH,
      restoreCloudModelSettings(
        """{"thinkingLevel":"HIGH"}""",
        outputTokenLimit = 65536,
        supportedThinkingLevels = setOf(CloudThinkingLevel.LOW, CloudThinkingLevel.MEDIUM, CloudThinkingLevel.HIGH),
      ).thinkingLevel,
    )
    assertNull(
      restoreCloudModelSettings(
        """{"thinkingLevel":"MINIMAL"}""",
        outputTokenLimit = 65536,
        supportedThinkingLevels = setOf(CloudThinkingLevel.LOW, CloudThinkingLevel.MEDIUM, CloudThinkingLevel.HIGH),
      ).thinkingLevel,
    )
  }

  @Test
  fun invalidOrMissingValuesFallBackWithoutInventingTemperature() {
    val restored = restoreCloudModelSettings(
      """{"temperature":9.0,"maxOutputTokens":0}""",
      outputTokenLimit = 512,
    )
    assertNull(restored.temperature)
    assertEquals(512, restored.maxOutputTokens)
    assertEquals(
      RestoredCloudModelSettings(null, 512, null),
      restoreCloudModelSettings("not-json", outputTokenLimit = 512),
    )
  }
}
