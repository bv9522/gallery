/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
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

import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudAsyncWorkStoreTest {
  private fun store(root: java.io.File) = FileCloudAsyncWorkStore(root, Unit)

  private fun jobSnapshot() = CloudJobSnapshot(
    handle = CloudJobHandle(
      provider = CloudProvider.GEMINI_DEVELOPER,
      operation = CloudOperation.TEXT_GENERATION,
      providerJobId = "interaction_persist_123",
      modelId = GeminiInteractionsOperationPolicy.BACKGROUND_TEXT_MODEL_ID,
      createdAtEpochMillis = 1_000L,
      expiresAtEpochMillis = 7L * 24L * 60L * 60L * 1_000L + 1_000L,
      providerRequestId = "request_persist_123",
    ),
    state = CloudJobState.RUNNING,
    safeStatusMessage = "Gemini background job is running.",
    updatedAtEpochMillis = 2_000L,
  )

  private class MissingInteractionTransport : CloudJobTransport {
    override suspend fun submit(request: CloudJobSubmission): CloudJobSnapshot =
      error("Submission is not part of this reconciliation test.")

    override suspend fun get(handle: CloudJobHandle): CloudJobSnapshot =
      throw CloudProviderException(handle.provider, 404, "Interaction not found.")

    override suspend fun cancel(handle: CloudJobHandle): CloudJobSnapshot =
      error("Cancellation is not part of this reconciliation test.")

    override suspend fun delete(handle: CloudJobHandle) = Unit
  }

  private fun artifactContent() = CloudArtifactContent(
    reference = CloudArtifactReference(
      provider = CloudProvider.GEMINI_DEVELOPER,
      kind = CloudArtifactKind.VIDEO,
      providerArtifactId = "interaction_123#0#0",
      mimeType = "video/mp4",
      byteLength = 4L,
      suggestedFileName = "moment.mp4",
    ),
    bytes = byteArrayOf(1, 2, 3, 4),
  )

  @Test
  fun jobSnapshotsSurviveStoreRecreationAndPendingJobsCanBeReconciled() = runBlocking {
    val root = Files.createTempDirectory("gallery-cloud-jobs").toFile()
    try {
      val first = store(root)
      val expected = jobSnapshot()
      first.save(expected)

      val recreated = store(root)
      assertEquals(expected, recreated.get(expected.handle))
      assertEquals(listOf(expected), recreated.listNonTerminal())
      recreated.delete(expected.handle)
      assertNull(first.get(expected.handle))
      assertTrue(first.listNonTerminal().isEmpty())
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun expiredProviderJobsBecomeTerminalAndAreNotReturnedAsPending() = runBlocking {
    val root = Files.createTempDirectory("gallery-cloud-job-expiry").toFile()
    try {
      val repository = store(root)
      val original = jobSnapshot().copy(
        handle = jobSnapshot().handle.copy(expiresAtEpochMillis = 2_000L),
        updatedAtEpochMillis = 1_000L,
      )
      repository.save(original)
      assertEquals(1, repository.pruneExpiredJobs(2_001L))
      assertEquals(CloudJobState.EXPIRED, repository.get(original.handle)?.state)
      assertTrue(repository.listNonTerminal().isEmpty())
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun providerNotFoundReconcilesToExpiredSnapshotWithoutInventingAnExpiryTime() = runBlocking {
    val root = Files.createTempDirectory("gallery-cloud-job-remote-expiry").toFile()
    try {
      val repository = store(root)
      val handle = jobSnapshot().handle.copy(expiresAtEpochMillis = null)
      val coordinator = CloudJobCoordinator(MissingInteractionTransport(), repository)
      val result = coordinator.get(handle)
      assertEquals(CloudJobState.EXPIRED, result.state)
      assertEquals(null, result.handle.expiresAtEpochMillis)
      assertEquals(result, repository.get(handle))
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun artifactsRoundTripWithDigestAndExplicitRetention() = runBlocking {
    val root = Files.createTempDirectory("gallery-cloud-artifacts").toFile()
    try {
      val repository = store(root)
      val now = System.currentTimeMillis()
      val saved = repository.save(artifactContent(), now + 60_000L)
      assertEquals(64, saved.sha256.length)
      assertEquals(1, repository.list().size)

      val recreated = store(root)
      val loaded = recreated.get(saved.id)
      assertArrayEquals(byteArrayOf(1, 2, 3, 4), loaded?.bytes)
      assertEquals(saved.reference, loaded?.reference)
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun artifactDigestMismatchFailsClosed() = runBlocking {
    val root = Files.createTempDirectory("gallery-cloud-artifact-corrupt").toFile()
    try {
      val repository = store(root)
      val saved = repository.save(artifactContent(), System.currentTimeMillis() + 60_000L)
      java.io.File(root, "artifacts/${saved.id}.bin").writeBytes(byteArrayOf(4, 3, 2, 1))
      assertNull(repository.get(saved.id))
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun expiredArtifactsArePrunedAndUnavailable() = runBlocking {
    val root = Files.createTempDirectory("gallery-cloud-artifact-expiry").toFile()
    try {
      val repository = store(root)
      val now = System.currentTimeMillis()
      val saved = repository.save(artifactContent(), now + 1_000L)
      assertEquals(1, repository.pruneExpired(now + 1_001L))
      assertNull(repository.get(saved.id))
      assertTrue(repository.list().isEmpty())
    } finally {
      root.deleteRecursively()
    }
  }
}
