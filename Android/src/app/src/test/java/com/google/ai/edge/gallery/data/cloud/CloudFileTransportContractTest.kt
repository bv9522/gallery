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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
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
  fun temporaryUploadCleanupRunsAfterSuccessFailureAndCancellation() = runBlocking {
    suspend fun verifyCleanup(failure: Throwable? = null) {
      val transport = FakeManagedFileTransport()
      val result = runCatching {
        transport.withTemporaryUpload(
          CloudFileUploadSource("clip.mp4", "video/mp4", 1L) {
            ByteArrayInputStream(byteArrayOf(1))
          },
        ) {
          if (failure != null) throw failure
          "processed"
        }
      }
      if (failure == null) assertEquals("processed", result.getOrNull())
      else assertTrue(result.exceptionOrNull() === failure)
      assertEquals(1, transport.deleteCount)
    }

    verifyCleanup()
    verifyCleanup(IllegalStateException("Feature processing failed."))
    verifyCleanup(CancellationException("Feature operation cancelled."))

    val externalTransport = FakeManagedFileTransport(
      ownership = CloudRemoteFileOwnership.EXTERNAL,
    )
    externalTransport.withTemporaryUpload(
      CloudFileUploadSource("external.mp4", "video/mp4", 1L) {
        ByteArrayInputStream(byteArrayOf(1))
      },
    ) { Unit }
    assertEquals(0, externalTransport.deleteCount)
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
  private class FakeManagedFileTransport(
    private val ownership: CloudRemoteFileOwnership = CloudRemoteFileOwnership.GALLERY_MANAGED,
  ) : CloudFileTransport {
    override val provider = CloudProvider.GEMINI_DEVELOPER
    override val constraints = GEMINI_FILE_CONSTRAINTS
    override val route = CloudFileTransportRoute(
      provider = provider,
      uploadEndpoint = "https://generativelanguage.googleapis.com/upload/v1beta/files",
      metadataEndpoint = "https://generativelanguage.googleapis.com/v1beta/files",
      deleteEndpoint = "https://generativelanguage.googleapis.com/v1beta/files",
      uploadMethod = "POST",
      metadataMethod = "GET",
      deleteMethod = "DELETE",
      uploadProtocol = CloudFileUploadProtocol.RESUMABLE_CHUNKS,
      authenticationHeader = "x-goog-api-key",
    )
    var deleteCount = 0

    override suspend fun upload(
      source: CloudFileUploadSource,
      onProgress: (CloudFileTransferProgress) -> Unit,
    ) = CloudRemoteFileReference(
      provider = provider,
      id = "files/test-file",
      uri = "https://generativelanguage.googleapis.com/v1beta/files/test-file",
      displayName = source.displayName,
      mimeType = source.mimeType,
      sizeBytes = source.sizeBytes,
      state = CloudRemoteFileState.ACTIVE,
      ownership = ownership,
    )

    override suspend fun retrieve(fileId: String) = error("Not used by cleanup test")

    override suspend fun delete(file: CloudRemoteFileReference) {
      require(file.provider == provider)
      require(file.ownership == CloudRemoteFileOwnership.GALLERY_MANAGED)
      deleteCount++
    }
  }

}
