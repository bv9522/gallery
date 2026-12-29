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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AskImageContractTest {
  @Test
  fun cloudIdentityRequiresProviderAndLocalIdentityRejectsProvider() {
    assertFails {
      AskImageSessionIdentity(AskImageBackend.CLOUD, null, "model-id", "session-1")
    }
    assertFails {
      AskImageSessionIdentity(AskImageBackend.LOCAL, "gemma", "model-id", "session-1")
    }
  }

  @Test
  fun encodedImageRequiresSupportedMimeMatchingSignatureAndValidDimensions() {
    assertFails {
      AskImageImageInput.EncodedBytes.create(
        bytes = pngBytes(),
        mimeType = "application/octet-stream",
        width = 10,
        height = 10,
      )
    }
    assertFails {
      AskImageImageInput.EncodedBytes.create(
        bytes = pngBytes(),
        mimeType = "image/jpeg",
        width = 10,
        height = 10,
      )
    }
    assertFails {
      AskImageImageInput.EncodedBytes.create(
        bytes = pngBytes(),
        mimeType = "image/png",
        width = 0,
        height = 10,
      )
    }
  }

  @Test
  fun encodedImageEnforcesByteAndPixelBounds() {
    assertFails {
      AskImageImageInput.EncodedBytes.create(
        bytes = pngBytes(),
        mimeType = "image/png",
        width = 10,
        height = 10,
        maxBytes = 4,
      )
    }
    assertFails {
      AskImageImageInput.EncodedBytes.create(
        bytes = pngBytes(),
        mimeType = "image/png",
        width = 10_000,
        height = 10_000,
      )
    }
  }

  @Test
  fun encodedImageDefensivelyCopiesBytes() {
    val source = pngBytes()
    val image =
      AskImageImageInput.EncodedBytes.create(
        bytes = source,
        mimeType = "image/png",
        width = 10,
        height = 10,
      )
    source[0] = 0
    val returned = image.copyBytes()
    assertEquals(0x89.toByte(), returned[0])
    returned[0] = 0
    assertEquals(0x89.toByte(), image.copyBytes()[0])
  }

  @Test
  fun conversationRequiresPromptOrImageAndBoundsImageCount() {
    val identity = localIdentity()
    assertFails {
      AskImageConversationRequest(
        identity = identity,
        operation = AskImageOperation.UNDERSTANDING,
        systemInstruction = null,
        history = emptyList(),
        prompt = " ",
        images = emptyList(),
      )
    }
    assertFails {
      AskImageConversationRequest(
        identity = identity,
        operation = AskImageOperation.UNDERSTANDING,
        systemInstruction = null,
        history = emptyList(),
        prompt = "Describe these",
        images = List(11) {
          AskImageImageInput.EncodedBytes.create(
            bytes = pngBytes(),
            mimeType = "image/png",
            width = 10,
            height = 10,
          )
        },
      )
    }
  }

  @Test
  fun responseRequiresTextOrImageAndCancellationHasStableFailure() {
    assertFails { AskImageConversationResponse() }
    val image =
      AskImageImageInput.EncodedBytes.create(
        bytes = pngBytes(),
        mimeType = "image/png",
        width = 10,
        height = 10,
      )
    assertFails { AskImageConversationResponse(images = List(11) { image }) }
    assertEquals("Cancelled", AskImageFailure.Cancelled.toString())
    assertEquals("Done", AskImageConversationResponse(text = "Done").text)
  }

  @Test
  fun normalizedFailuresPreserveReasonsAndCancellationContext() {
    assertEquals(
      "Invalid request",
      AskImageFailure.InvalidRequest("Invalid request").toUserMessage(),
    )
    assertEquals(
      "Invalid attachment",
      AskImageFailure.InvalidAttachment("Invalid attachment").toUserMessage(),
    )
    assertEquals(
      "Unsupported operation",
      AskImageFailure.UnsupportedOperation(
        AskImageOperation.GENERATION,
        "Unsupported operation",
      ).toUserMessage(),
    )
    assertEquals(
      "Provider unavailable",
      AskImageFailure.BackendUnavailable(
        AskImageBackend.CLOUD,
        "Provider unavailable",
      ).toUserMessage(),
    )
    assertEquals(
      "The request was stopped before submission.",
      AskImageFailure.Cancelled.toUserMessage("The request was stopped before submission."),
    )
    assertEquals(
      "Execution failed",
      AskImageFailure.ExecutionFailed("Execution failed", retryable = false).toUserMessage(),
    )
  }

  @Test
  fun textTerminalResponseNormalizationPreservesContentAndRejectsEmptyResults() {
    assertEquals(
      "Completed response",
      AskImageConversationResponse.fromText("Completed response")?.text,
    )
    assertEquals("  response  ", AskImageConversationResponse.fromText("  response  ")?.text)
    assertEquals(null, AskImageConversationResponse.fromText(""))
    assertEquals(null, AskImageConversationResponse.fromText("  "))
  }

  @Test
  fun cloudConversationAcceptsImageOnlyAttachmentsOwnedByConsentAwareTransport() {
    val request =
      AskImageConversationRequest(
        identity = cloudIdentity(),
        operation = AskImageOperation.UNDERSTANDING,
        systemInstruction = null,
        history = emptyList(),
        prompt = "",
        images = emptyList(),
        externalImageAttachmentCount = 2,
      )
    assertTrue(request.prompt.isEmpty())
    assertEquals(2, request.externalImageAttachmentCount)
    assertFails {
      request.copy(externalImageAttachmentCount = 11)
    }
    val image =
      AskImageImageInput.EncodedBytes.create(
        bytes = pngBytes(),
        mimeType = "image/png",
        width = 10,
        height = 10,
      )
    assertFails {
      request.copy(images = List(9) { image })
    }
  }

  @Test
  fun conversationAcceptsImageOnlyTurnWithoutInventingPrompt() {
    val image =
      AskImageImageInput.EncodedBytes.create(
        bytes = pngBytes(),
        mimeType = "image/png",
        width = 10,
        height = 10,
      )
    val request =
      AskImageConversationRequest(
        identity = localIdentity(),
        operation = AskImageOperation.UNDERSTANDING,
        systemInstruction = null,
        history = emptyList(),
        prompt = "",
        images = listOf(image),
      )
    assertTrue(request.prompt.isEmpty())
    assertEquals(1, request.images.size)
  }

  @Test
  fun historyCanRetainImageOnlyTurns() {
    val image =
      AskImageImageInput.EncodedBytes.create(
        bytes = pngBytes(),
        mimeType = "image/png",
        width = 10,
        height = 10,
      )
    val message = AskImageMessage(role = AskImageMessageRole.USER, images = listOf(image))
    assertTrue(message.text.isEmpty())
    assertEquals(1, message.images.size)
    assertFails { AskImageMessage(role = AskImageMessageRole.USER) }
  }

  @Test
  fun lifecycleRequiresCleanupBeforeSwitchingIdentity() {
    val lifecycle = AskImageSessionLifecycle()
    val local = localIdentity()
    val cloud = cloudIdentity()

    lifecycle.start(local)
    assertEquals(AskImageSessionLifecycle.Phase.ACTIVE, lifecycle.snapshot().phase)
    assertFails { lifecycle.start(cloud) }

    assertTrue(lifecycle.requestCancellation(local))
    assertEquals(AskImageSessionLifecycle.Phase.CANCELLING, lifecycle.snapshot().phase)
    assertFails { lifecycle.start(cloud) }

    assertTrue(lifecycle.completeCancellation(local))
    lifecycle.start(cloud)
    assertEquals(cloud, lifecycle.snapshot().identity)
  }

  @Test
  fun lifecycleRejectsStaleCancellationCompletionAndFinishWhileCancelling() {
    val lifecycle = AskImageSessionLifecycle()
    val active = localIdentity()
    val stale = active.copy(sessionId = "another-session")
    lifecycle.start(active)
    assertTrue(lifecycle.requestCancellation(active))
    assertFalse(lifecycle.completeCancellation(stale))
    assertFalse(lifecycle.finish(active))
    assertEquals(AskImageSessionLifecycle.Phase.CANCELLING, lifecycle.snapshot().phase)
    assertFails { lifecycle.close() }
    assertEquals(AskImageSessionLifecycle.Phase.CANCELLING, lifecycle.snapshot().phase)
    assertTrue(lifecycle.completeCancellation(active))
    assertEquals(AskImageSessionLifecycle.Phase.IDLE, lifecycle.snapshot().phase)
  }

  @Test
  fun lifecycleRejectsStaleIdentityAndAllowsNormalFinish() {
    val lifecycle = AskImageSessionLifecycle()
    val active = localIdentity()
    val stale = active.copy(sessionId = "stale-session")
    lifecycle.start(active)

    assertFalse(lifecycle.requestCancellation(stale))
    assertFalse(lifecycle.finish(stale))
    assertNotEquals(AskImageSessionLifecycle.Phase.IDLE, lifecycle.snapshot().phase)

    assertTrue(lifecycle.finish(active))
    assertEquals(AskImageSessionLifecycle.Phase.IDLE, lifecycle.snapshot().phase)
    lifecycle.close()
    assertEquals(AskImageSessionLifecycle.Phase.CLOSED, lifecycle.snapshot().phase)
    assertFails { lifecycle.start(active) }
  }

  @Test
  fun lifecycleAllowsRepeatedBackendAndModelTransitionsOnlyAfterRetirement() {
    val lifecycle = AskImageSessionLifecycle()
    val local = localIdentity()
    val cloud = cloudIdentity()
    val secondCloudModel = cloud.copy(modelId = "different-cloud-model", sessionId = "session-cloud-2")

    lifecycle.start(local)
    assertTrue(lifecycle.requestCancellation(local))
    assertTrue(lifecycle.completeCancellation(local))
    lifecycle.start(cloud)
    assertTrue(lifecycle.requestCancellation(cloud))
    assertTrue(lifecycle.completeCancellation(cloud))
    lifecycle.start(secondCloudModel)

    assertEquals(AskImageSessionLifecycle.Phase.ACTIVE, lifecycle.snapshot().phase)
    assertEquals(secondCloudModel, lifecycle.snapshot().identity)
    assertFalse(lifecycle.finish(cloud))
    assertTrue(lifecycle.finish(secondCloudModel))
  }

  @Test
  fun cloudSessionIdentitySeparatesProviderModelAndConversation() {
    val original = cloudIdentity()
    assertNotEquals(original, original.copy(providerId = "gemini"))
    assertNotEquals(original, original.copy(modelId = "another-model"))
    assertNotEquals(original, original.copy(sessionId = "another-session"))
  }

  @Test
  fun conversationRequestPreservesOrderedImageToMessageAssociation() {
    val image = AskImageImageInput.EncodedBytes.create(pngBytes(), "image/png", 1, 1)
    val history = listOf(
      AskImageMessage(
        role = AskImageMessageRole.USER,
        text = "Compare this photo.",
        images = listOf(image),
      ),
      AskImageMessage(
        role = AskImageMessageRole.ASSISTANT,
        text = "The photo shows a red bicycle.",
      ),
      AskImageMessage(
        role = AskImageMessageRole.USER,
        text = "Focus on the front wheel.",
      ),
    )
    val request = AskImageConversationRequest(
      identity = localIdentity(),
      operation = AskImageOperation.UNDERSTANDING,
      systemInstruction = null,
      history = history,
      prompt = "Is the tire damaged?",
      images = emptyList(),
    )

    assertEquals(history, request.history)
    assertEquals(1, request.history.first().images.size)
    assertTrue(request.history[1].images.isEmpty())
  }

  @Test
  fun turnLifecycleCompletesExactlyOnce() {
    val turn = AskImageTurnLifecycle()

    assertEquals(AskImageTurnLifecycle.Phase.PREPARING, turn.snapshot())
    assertTrue(turn.markSubmitted())
    assertFalse(turn.markSubmitted())
    assertEquals(AskImageTurnLifecycle.Phase.SUBMITTED, turn.snapshot())
    assertTrue(turn.complete())
    assertFalse(turn.fail())
    assertFalse(turn.cancel())
    assertEquals(AskImageTurnLifecycle.Phase.COMPLETED, turn.snapshot())
    assertTrue(turn.isTerminal())
  }

  @Test
  fun turnLifecycleDistinguishesCancellationBeforeAndAfterSubmission() {
    val cancelledBeforeSubmission = AskImageTurnLifecycle()
    assertTrue(cancelledBeforeSubmission.cancel())
    assertEquals(AskImageTurnLifecycle.Phase.CANCELLED, cancelledBeforeSubmission.snapshot())
    assertFalse(cancelledBeforeSubmission.markSubmitted())

    val cancelledAfterSubmission = AskImageTurnLifecycle()
    assertTrue(cancelledAfterSubmission.markSubmitted())
    assertTrue(cancelledAfterSubmission.cancel())
    assertEquals(AskImageTurnLifecycle.Phase.UNCERTAIN, cancelledAfterSubmission.snapshot())
    assertFalse(cancelledAfterSubmission.complete())
  }

  @Test
  fun turnLifecycleHonorsExplicitUncertainDispatchWithoutSubmissionEvent() {
    val turn = AskImageTurnLifecycle()
    assertTrue(turn.markUncertain())
    assertEquals(AskImageTurnLifecycle.Phase.UNCERTAIN, turn.snapshot())
    assertFalse(turn.complete())
    assertFalse(turn.cancel())
  }

  @Test
  fun turnLifecycleRejectsAnInvalidTerminalResponseWithoutCallingItUncertain() {
    val turn = AskImageTurnLifecycle()
    assertTrue(turn.markSubmitted())
    assertTrue(turn.rejectResponse())
    assertEquals(AskImageTurnLifecycle.Phase.FAILED, turn.snapshot())
    assertFalse(turn.complete())
  }

  @Test
  fun turnLifecycleMarksLostTerminalResultAfterSubmissionAsUncertain() {
    val beforeSubmission = AskImageTurnLifecycle()
    assertTrue(beforeSubmission.fail())
    assertEquals(AskImageTurnLifecycle.Phase.FAILED, beforeSubmission.snapshot())

    val afterSubmission = AskImageTurnLifecycle()
    assertTrue(afterSubmission.markSubmitted())
    assertTrue(afterSubmission.fail())
    assertEquals(AskImageTurnLifecycle.Phase.UNCERTAIN, afterSubmission.snapshot())
    assertFalse(afterSubmission.fail())
  }

  private fun localIdentity() =
    AskImageSessionIdentity(AskImageBackend.LOCAL, null, "gemma-model-id", "session-local")

  private fun cloudIdentity() =
    AskImageSessionIdentity(
      AskImageBackend.CLOUD,
      "openrouter",
      "cloud-model-id",
      "session-cloud",
    )

  private fun pngBytes() =
    byteArrayOf(
      0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00,
    )

  private fun assertFails(block: () -> Unit) {
    try {
      block()
    } catch (_: IllegalArgumentException) {
      return
    } catch (_: IllegalStateException) {
      return
    }
    throw AssertionError("Expected operation to fail.")
  }
}
