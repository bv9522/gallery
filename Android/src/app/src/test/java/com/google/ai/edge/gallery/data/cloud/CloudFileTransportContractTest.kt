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

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudFileTransportContractTest {
  @Test
  fun geminiFileConstraintsAllowVideoAndUseExpiringResumableLifecycle() {
    assertTrue(GEMINI_FILE_CONSTRAINTS.acceptsMimeType("video/mp4"))
    assertTrue(GEMINI_FILE_CONSTRAINTS.acceptsMimeType("video/quicktime"))
    assertTrue(GEMINI_FILE_CONSTRAINTS.capabilities.resumableUpload)
    assertEquals(
      CloudFileRetentionPolicy.PROVIDER_EXPIRING,
      GEMINI_FILE_CONSTRAINTS.capabilities.retentionPolicy,
    )
    assertEquals(2L * 1024L * 1024L * 1024L, GEMINI_FILE_CONSTRAINTS.maxFileBytes)
  }

  @Test
  fun openRouterFileConstraintsRejectMovAndUsePersistentNonResumableLifecycle() {
    assertTrue(OPENROUTER_FILE_CONSTRAINTS.acceptsMimeType("video/mp4"))
    assertFalse(OPENROUTER_FILE_CONSTRAINTS.acceptsMimeType("video/quicktime"))
    assertFalse(OPENROUTER_FILE_CONSTRAINTS.acceptsMimeType("video/webm"))
    assertFalse(OPENROUTER_FILE_CONSTRAINTS.capabilities.resumableUpload)
    assertEquals(
      CloudFileRetentionPolicy.PERSISTENT_UNTIL_DELETED,
      OPENROUTER_FILE_CONSTRAINTS.capabilities.retentionPolicy,
    )
    assertEquals(100L * 1024L * 1024L, OPENROUTER_FILE_CONSTRAINTS.maxFileBytes)
  }

  @Test
  fun uploadSourceValidationRejectsEmptyFilesOversizeAndUnsupportedMime() {
    val empty = runCatching {
      CloudFileUploadSource("empty.mp4", "video/mp4", 0L) { ByteArrayInputStream(byteArrayOf()) }
    }
    assertTrue(empty.isFailure)

    val validSource = CloudFileUploadSource("clip.mp4", "video/mp4", 16L) {
      ByteArrayInputStream(ByteArray(16))
    }
    GEMINI_FILE_CONSTRAINTS.validate(validSource)

    val oversized = CloudFileUploadSource("large.mp4", "video/mp4", 2L * 1024L * 1024L * 1024L + 1L) {
      ByteArrayInputStream(byteArrayOf())
    }
    assertTrue(runCatching { GEMINI_FILE_CONSTRAINTS.validate(oversized) }.isFailure)

    val unsupported = CloudFileUploadSource("clip.mov", "video/quicktime", 16L) {
      ByteArrayInputStream(ByteArray(16))
    }
    assertTrue(runCatching { OPENROUTER_FILE_CONSTRAINTS.validate(unsupported) }.isFailure)
  }
}
