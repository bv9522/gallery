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

  private class AcceptingInteractionTransport : CloudJobTransport {
    var submissions = 0
    private var latest: CloudJobSnapshot? = null

    override suspend fun submit(request: CloudJobSubmission): CloudJobSnapshot {
      submissions++
      val now = System.currentTimeMillis()
      return CloudJobSnapshot(
        handle = CloudJobHandle(
          provider = request.provider,
          operation = request.operation,
          providerJobId = "interaction_coordinator_123",
          modelId = request.modelId,
          createdAtEpochMillis = now,
        ),
        state = CloudJobState.RUNNING,
        safeStatusMessage = "Accepted",
        updatedAtEpochMillis = now,
      ).also { latest = it }
    }

    override suspend fun get(handle: CloudJobHandle): CloudJobSnapshot =
      latest ?: error("No accepted job exists.")

    override suspend fun cancel(handle: CloudJobHandle): CloudJobSnapshot =
      (latest ?: error("No accepted job exists.")).copy(
        state = CloudJobState.CANCELLED,
        safeStatusMessage = "Cancelled",
        updatedAtEpochMillis = System.currentTimeMillis(),
      ).also { latest = it }

    override suspend fun delete(handle: CloudJobHandle) = Unit
  }

  private class StaticArtifactTransport : CloudArtifactTransport {
    var downloads = 0
    override suspend fun download(reference: CloudArtifactReference, maxBytes: Long): CloudArtifactContent {
      downloads++
      require(4L <= maxBytes)
      return CloudArtifactContent(reference.copy(byteLength = 4L), byteArrayOf(9, 8, 7, 6))
    }
  }

  private class MissingInteractionTransport : CloudJobTransport {
    override suspend fun submit(request: CloudJobSubmission): CloudJobSnapshot =
      error("Submission is not part of this reconciliation test.")

    override suspend fun get(handle: CloudJobHandle): CloudJobSnapshot =
      throw CloudProviderException(handle.provider, 404, "Interaction not found.")

    override suspend fun cancel(handle: CloudJobHandle): CloudJobSnapshot =
      error("Cancellation is not part of this reconciliation test.")

    override suspend fun delete(handle: CloudJobHandle) = Unit
  }

  private class FailingInteractionTransport(private val failure: Exception) : CloudJobTransport {
    override suspend fun submit(request: CloudJobSubmission): CloudJobSnapshot = throw failure
    override suspend fun get(handle: CloudJobHandle): CloudJobSnapshot = error("Not used.")
    override suspend fun cancel(handle: CloudJobHandle): CloudJobSnapshot = error("Not used.")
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
  fun coordinatorPersistsAcceptedJobBeforeReturningAndDoesNotResubmitOnRecreation() = runBlocking {
    val root = Files.createTempDirectory("gallery-cloud-job-coordinator").toFile()
    try {
      val repository = store(root)
      val transport = AcceptingInteractionTransport()
      val coordinator = CloudJobCoordinator(transport, repository)
      val request = CloudJobSubmission(
        provider = CloudProvider.GEMINI_DEVELOPER,
        operation = CloudOperation.TEXT_GENERATION,
        modelId = GeminiInteractionsOperationPolicy.BACKGROUND_TEXT_MODEL_ID,
        requestJson = """{"input":"Do a long-running task"}""",
        consentGranted = true,
        paidOrUnknownCostAcknowledged = true,
      )
      val accepted = coordinator.submit(request)
      val recreated = CloudJobCoordinator(transport, store(root))
      assertEquals(accepted, recreated.find(accepted.handle))
      assertEquals(listOf(accepted), recreated.pendingJobs())
      assertEquals(1, transport.submissions)
      assertTrue(recreated.unresolvedSubmissions().isEmpty())
      assertTrue("Accepted submission intents are removed after the job snapshot is durable.",
        java.io.File(root, "submissions").listFiles().isNullOrEmpty())

      val recoveryRoot = Files.createTempDirectory("gallery-cloud-accepted-recovery").toFile()
      try {
        val acceptedIntent = CloudJobSubmissionIntent(
          id = java.util.UUID.randomUUID().toString(),
          provider = CloudProvider.GEMINI_DEVELOPER,
          operation = CloudOperation.TEXT_GENERATION,
          modelId = GeminiInteractionsOperationPolicy.BACKGROUND_TEXT_MODEL_ID,
          createdAtEpochMillis = System.currentTimeMillis(),
          state = CloudJobSubmissionIntentState.ACCEPTED,
          providerJobId = "interaction-accepted-without-local-snapshot",
        )
        val recoveryStore = store(recoveryRoot)
        recoveryStore.beginSubmission(acceptedIntent)
        assertEquals(listOf(acceptedIntent), recoveryStore.unresolvedSubmissions())
      } finally {
        recoveryRoot.deleteRecursively()
      }

      suspend fun verifyFailureState(failure: Exception, expectedState: String, unresolved: Boolean) {
        val failureRoot = Files.createTempDirectory("gallery-cloud-submission-state").toFile()
        try {
          val failureCoordinator = CloudJobCoordinator(FailingInteractionTransport(failure), store(failureRoot))
          try {
            failureCoordinator.submit(request)
            throw AssertionError("Expected submission failure.")
          } catch (_: Exception) {
            // The journal state below is the assertion target.
          }
          val journalFile = java.io.File(failureRoot, "submissions").listFiles().orEmpty().single()
          assertTrue(journalFile.readText().contains("\"state\":\"$expectedState\""))
          assertEquals(unresolved, failureCoordinator.unresolvedSubmissions().isNotEmpty())
        } finally {
          failureRoot.deleteRecursively()
        }
      }
      verifyFailureState(
        CloudJobSubmissionNotDispatchedException("Preflight rejected.", IllegalArgumentException("invalid")),
        "NOT_DISPATCHED", false,
      )
      verifyFailureState(
        CloudJobSubmissionCancelledBeforeDispatchException(java.util.concurrent.CancellationException("cancelled")),
        "NOT_DISPATCHED", false,
      )
      verifyFailureState(
        CloudJobSubmissionRejectedException(
          "Provider rejected request.",
          CloudProviderException(CloudProvider.GEMINI_DEVELOPER, 400, "Provider rejected request."),
        ),
        "REJECTED", false,
      )
      verifyFailureState(
        CloudProviderException(CloudProvider.GEMINI_DEVELOPER, 408, "Request timeout."),
        "OUTCOME_UNKNOWN", true,
      )
      verifyFailureState(
        CloudProviderException(CloudProvider.GEMINI_DEVELOPER, 413, "Local response limit."),
        "OUTCOME_UNKNOWN", true,
      )
      verifyFailureState(IllegalStateException("Connection dropped."), "OUTCOME_UNKNOWN", true)
    } finally {
      root.deleteRecursively()
    }
  }

  @Test
  fun artifactRepositoryDownloadsAndPersistsWithExplicitGalleryRetention() = runBlocking {
    val root = Files.createTempDirectory("gallery-cloud-artifact-repository").toFile()
    try {
      java.io.File(root, "artifacts").mkdirs()
      val orphanBytes = java.io.File(root, "artifacts/orphan-after-process-death.bin")
      orphanBytes.writeBytes(byteArrayOf(7, 7, 7))
      val transport = StaticArtifactTransport()
      val repository = CloudArtifactRepository(transport, store(root))
      val reference = CloudArtifactReference(
        provider = CloudProvider.GEMINI_DEVELOPER,
        kind = CloudArtifactKind.IMAGE,
        providerArtifactId = "interaction_123#0#0",
        mimeType = "image/png",
      )
      val stored = repository.downloadAndStore(
        reference = reference,
        maxBytes = 4L,
        retainUntilEpochMillis = System.currentTimeMillis() + 60_000L,
      )
      assertEquals(1, transport.downloads)
      assertTrue("Orphaned bytes from an interrupted prior save must be pruned before quota accounting.", !orphanBytes.exists())
      assertArrayEquals(byteArrayOf(9, 8, 7, 6), repository.get(stored.id)?.bytes)
      repository.delete(stored.id)
      assertNull(repository.get(stored.id))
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
      assertTrue("Corrupt metadata and bytes should be removed after integrity failure.",
        !java.io.File(root, "artifacts/${saved.id}.json").exists() &&
          !java.io.File(root, "artifacts/${saved.id}.bin").exists())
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
