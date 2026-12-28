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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudAsyncJobsContractTest {
  private fun handle() = CloudJobHandle(
    provider = CloudProvider.GEMINI_DEVELOPER,
    operation = CloudOperation.VIDEO_GENERATION,
    providerJobId = "interaction_123",
    modelId = "gemini-omni-1.2-flash",
    createdAtEpochMillis = 1_000L,
    expiresAtEpochMillis = 8_000L,
    providerRequestId = "request_123",
  )

  @Test
  fun jobHandleRequiresExactIdentityAndValidExpiry() {
    assertEquals("interaction_123", handle().providerJobId)
    assertThrows(IllegalArgumentException::class.java) {
      handle().copy(providerJobId = " ")
    }
    assertThrows(IllegalArgumentException::class.java) {
      handle().copy(expiresAtEpochMillis = 999L)
    }
  }

  @Test
  fun jobSnapshotsEnforceProgressTerminalFailureAndArtifactRules() {
    val queued = CloudJobSnapshot(handle(), CloudJobState.QUEUED, progressPercent = 0, updatedAtEpochMillis = 1_000L)
    assertFalse(queued.state.isTerminal)
    assertTrue(CloudJobState.SUCCEEDED.isTerminal)
    assertThrows(IllegalArgumentException::class.java) {
      queued.copy(progressPercent = 101)
    }
    assertThrows(IllegalArgumentException::class.java) {
      queued.copy(
        state = CloudJobState.FAILED,
        failure = null,
      )
    }
    val artifact = CloudArtifactReference(
      provider = CloudProvider.GEMINI_DEVELOPER,
      kind = CloudArtifactKind.VIDEO,
      providerArtifactId = "artifact_1",
      mimeType = "video/mp4",
      byteLength = 3L,
    )
    assertThrows(IllegalArgumentException::class.java) {
      queued.copy(artifacts = listOf(artifact))
    }
  }

  @Test
  fun pollingPolicyIsBoundedAndMonotonic() {
    val policy = CloudJobPollPolicy(initialDelayMillis = 1_000L, multiplier = 2.0, maxDelayMillis = 4_000L)
    assertEquals(1_000L, policy.delayAfter(0))
    assertEquals(2_000L, policy.delayAfter(1))
    assertEquals(4_000L, policy.delayAfter(2))
    assertEquals(4_000L, policy.delayAfter(20))
    assertThrows(IllegalArgumentException::class.java) {
      CloudJobPollPolicy(maxPollAttempts = 0)
    }
  }

  @Test
  fun typedArtifactContentChecksMimeLengthAndSafeFilename() {
    val reference = CloudArtifactReference(
      provider = CloudProvider.GEMINI_DEVELOPER,
      kind = CloudArtifactKind.VIDEO,
      providerArtifactId = "artifact_1",
      mimeType = "video/mp4",
      byteLength = 3L,
      suggestedFileName = "generated.mp4",
    )
    assertEquals(3L, CloudArtifactContent(reference, byteArrayOf(1, 2, 3)).bytes.size.toLong())
    assertThrows(IllegalArgumentException::class.java) {
      CloudArtifactContent(reference, byteArrayOf(1, 2))
    }
    assertThrows(IllegalArgumentException::class.java) {
      reference.copy(mimeType = "image/png")
    }
    assertThrows(IllegalArgumentException::class.java) {
      reference.copy(suggestedFileName = "../unsafe.mp4")
    }
    val cloudStorageReference = reference.copy(
      delivery = CloudArtifactDelivery.CLOUD_STORAGE_URI,
      providerStorageUri = "gs://gallery-output/generated.mp4",
      byteLength = null,
    )
    assertEquals(CloudArtifactDelivery.CLOUD_STORAGE_URI, cloudStorageReference.delivery)
    assertThrows(IllegalArgumentException::class.java) {
      reference.copy(
        delivery = CloudArtifactDelivery.CLOUD_STORAGE_URI,
        providerStorageUri = "https://example.com/generated.mp4",
      )
    }
  }

  @Test
  fun jobSubmissionRequiresConsentAndCostAcknowledgement() {
    assertThrows(IllegalArgumentException::class.java) {
      CloudJobSubmission(
        provider = CloudProvider.GEMINI_DEVELOPER,
        operation = CloudOperation.VIDEO_GENERATION,
        modelId = "gemini-omni-1.2-flash",
        requestJson = """{"prompt":"test"}""",
        consentGranted = false,
        paidOrUnknownCostAcknowledged = true,
      )
    }
    assertThrows(IllegalArgumentException::class.java) {
      CloudJobSubmission(
        provider = CloudProvider.GEMINI_DEVELOPER,
        operation = CloudOperation.VIDEO_GENERATION,
        modelId = "gemini-omni-1.2-flash",
        requestJson = """{"prompt":"test"}""",
        consentGranted = true,
        paidOrUnknownCostAcknowledged = false,
      )
    }
    val freeJob = CloudJobSubmission(
      provider = CloudProvider.GEMINI_DEVELOPER,
      operation = CloudOperation.TEXT_GENERATION,
      modelId = "gemini-3.8-flash",
      requestJson = """{"input":"test"}""",
      consentGranted = true,
      paidOrUnknownCostAcknowledged = false,
      costAcknowledgementRequired = false,
    )
    assertTrue(freeJob.consentGranted)
  }
}
