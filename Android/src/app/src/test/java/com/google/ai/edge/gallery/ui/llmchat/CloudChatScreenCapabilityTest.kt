/*
 * Copyright 2026 Google LLC
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.ui.llmchat

import com.google.ai.edge.gallery.data.cloud.ModelModality
import com.google.ai.edge.gallery.data.cloud.CloudGalleryInterface
import com.google.ai.edge.gallery.agent.Attachment
import com.google.ai.edge.gallery.data.BuiltInTaskId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class CloudChatScreenCapabilityTest {
  @Test
  fun allFiveCloudInterfacesHaveTaskEntryPoints() {
    assertEquals(CloudGalleryInterface.AI_CHAT, cloudChatEntryPointForTask(BuiltInTaskId.LLM_CHAT))
    assertEquals(CloudGalleryInterface.AGENT_CHAT, cloudChatEntryPointForTask(BuiltInTaskId.LLM_AGENT_CHAT))
    assertEquals(CloudGalleryInterface.ASK_IMAGE, cloudChatEntryPointForTask(BuiltInTaskId.LLM_ASK_IMAGE))
    assertEquals(CloudGalleryInterface.AUDIO_SCRIBE, cloudChatEntryPointForTask(BuiltInTaskId.LLM_ASK_AUDIO))
    assertEquals(CloudGalleryInterface.VIDEO_MOMENT, cloudChatEntryPointForTask(BuiltInTaskId.VIDEO_MOMENT_FINDER))
  }

  @Test
  fun imageAttachmentAutomaticallySelectsItsSingleVerifiedOperation() {
    val choices = cloudAttachmentOperationChoices(
      setOf(ModelModality.IMAGE),
      setOf(com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_UNDERSTANDING),
    )
    assertEquals(
      listOf(com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_UNDERSTANDING),
      choices,
    )
    assertEquals(
      com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_UNDERSTANDING,
      resolveCloudAttachmentOperation(
        com.google.ai.edge.gallery.data.cloud.CloudOperation.TEXT_CONVERSATION,
        choices,
      ),
    )
  }

  @Test
  fun multipleAttachmentOperationsRequireAnExplicitChoice() {
    val choices = cloudAttachmentOperationChoices(
      setOf(ModelModality.IMAGE),
      setOf(
        com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_UNDERSTANDING,
        com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_EDITING,
      ),
    )
    assertEquals(2, choices.size)
    assertNull(
      resolveCloudAttachmentOperation(
        com.google.ai.edge.gallery.data.cloud.CloudOperation.TEXT_CONVERSATION,
        choices,
      ),
    )
    assertEquals(
      com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_EDITING,
      resolveCloudAttachmentOperation(
        com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_EDITING,
        choices,
      ),
    )
  }

  @Test
  fun promptOperationChoicesExposeSupportedMediaGenerationAlongsideText() {
    val choices = cloudPromptOperationChoices(
      CloudGalleryInterface.ASK_IMAGE,
      setOf(
        com.google.ai.edge.gallery.data.cloud.CloudOperation.TEXT_CONVERSATION,
        com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_GENERATION,
      ),
    )

    assertEquals(
      listOf(
        com.google.ai.edge.gallery.data.cloud.CloudOperation.TEXT_CONVERSATION,
        com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_GENERATION,
      ),
      choices,
    )
    assertEquals(
      com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_GENERATION,
      resolveCloudAttachmentOperation(
        com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_GENERATION,
        choices,
      ),
    )
  }

  @Test
  fun attachmentOnlyMediaOperationDoesNotCreateTextOnlyPromptChoice() {
    assertTrue(
      cloudPromptOperationChoices(
        CloudGalleryInterface.ASK_IMAGE,
        setOf(com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_UNDERSTANDING),
      ).isEmpty()
    )
  }

  @Test
  fun promptOperationChoicesAreSpecificToAudioAndVideoInterfaces() {
    assertEquals(
      listOf(com.google.ai.edge.gallery.data.cloud.CloudOperation.AUDIO_GENERATION),
      cloudPromptOperationChoices(
        CloudGalleryInterface.AUDIO_SCRIBE,
        setOf(com.google.ai.edge.gallery.data.cloud.CloudOperation.AUDIO_GENERATION),
      ),
    )
    assertEquals(
      listOf(com.google.ai.edge.gallery.data.cloud.CloudOperation.VIDEO_GENERATION),
      cloudPromptOperationChoices(
        CloudGalleryInterface.VIDEO_MOMENT,
        setOf(com.google.ai.edge.gallery.data.cloud.CloudOperation.VIDEO_GENERATION),
      ),
    )
  }

  @Test
  fun soleMediaGenerationOperationIsSelectedForPromptWithoutTextChat() {
    val choices = cloudPromptOperationChoices(
      CloudGalleryInterface.ASK_IMAGE,
      setOf(com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_GENERATION),
    )

    assertEquals(
      listOf(com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_GENERATION),
      choices,
    )
    assertEquals(
      com.google.ai.edge.gallery.data.cloud.CloudOperation.IMAGE_GENERATION,
      resolveCloudAttachmentOperation(
        com.google.ai.edge.gallery.data.cloud.CloudOperation.TEXT_CONVERSATION,
        choices,
      ),
    )
  }

  @Test
  fun unsupportedAttachmentMediaHasNoSelectableOperation() {
    assertTrue(
      cloudAttachmentOperationChoices(setOf(ModelModality.IMAGE), emptySet()).isEmpty()
    )
  }

  @Test
  fun deterministicNativeCommandsDependOnRuntimeAvailabilityNotModelFunctionCalling() {
    assertTrue(isCloudNativeCommandsEnabled(initialized = true, inProgress = false, isResettingSession = false))
    assertFalse(isCloudNativeCommandsEnabled(initialized = false, inProgress = false, isResettingSession = false))
    assertFalse(isCloudNativeCommandsEnabled(initialized = true, inProgress = true, isResettingSession = false))
    assertFalse(isCloudNativeCommandsEnabled(initialized = true, inProgress = false, isResettingSession = true))
  }

  @Test
  fun completedCloudTurnPersistenceRunsNonCancellablyThenRethrowsCancellation() = runBlocking {
    var saveCompleted = false
    try {
      withTimeout(1) {
        persistCompletedCloudTurn {
          delay(50)
          saveCompleted = true
          true
        }
      }
    } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
      // Cancellation is delivered after the bounded critical persistence action has completed.
    }
    assertTrue(saveCompleted)
  }

  @Test
  fun terminalGateAllowsOnlyTheFirstTerminalOutcome() {
    val gate = CloudTurnTerminalGate()

    assertFalse(gate.isTerminal)
    assertTrue(gate.complete(CloudTurnOutcome.FAILED))
    assertTrue(gate.isTerminal)
    assertFalse(gate.complete(CloudTurnOutcome.COMPLETED))
    assertFalse(gate.complete(CloudTurnOutcome.UNCERTAIN))
  }

  @Test
  fun competingTerminalCallbacksHaveOneWinner() {
    val gate = CloudTurnTerminalGate()
    val ready = CountDownLatch(2)
    val start = CountDownLatch(1)
    val winners = AtomicInteger()
    val outcomes = listOf(CloudTurnOutcome.FAILED, CloudTurnOutcome.COMPLETED).map { outcome ->
      Thread {
        ready.countDown()
        start.await()
        if (gate.complete(outcome)) winners.incrementAndGet()
      }.apply { start()
      }
    }

    ready.await()
    start.countDown()
    outcomes.forEach(Thread::join)

    assertEquals(1, winners.get())
    assertTrue(gate.isTerminal)
  }

  @Test
  fun failedTurnCanRetryWithoutAppendingDuplicateUserMessageOrDroppingAttachments() {
    val attachment = CloudPendingAttachment(
      attachment = Attachment.File("content://test/report.pdf", "application/pdf"),
      displayName = "report.pdf",
      mimeType = "application/pdf",
      id = "attachment-1",
    )
    val staged = "Summarize this" to listOf(attachment.id)

    val transcribed = setOf(staged)
    assertTrue(isCloudTurnRetry(transcribed, staged))
    assertFalse(shouldAppendCloudUserMessage("Summarize this", alreadyInTranscript = true))
    assertTrue(shouldAppendCloudUserMessage("Summarize this", alreadyInTranscript = false))

    val failed = updateCloudAttachmentStates(
      listOf(attachment),
      setOf(attachment.id),
      CloudAttachmentSubmissionState.FAILED,
    )
    val preparingRetry = updateCloudAttachmentStates(
      failed,
      setOf(attachment.id),
      CloudAttachmentSubmissionState.PREPARING,
    )

    assertEquals(1, preparingRetry.size)
    assertEquals(attachment.attachment, preparingRetry.single().attachment)
    assertEquals(CloudAttachmentSubmissionState.PREPARING, preparingRetry.single().submissionState)
  }

  @Test
  fun attachmentStateUpdatesDoNotChangePreviouslyCompletedAttachments() {
    val completed = CloudPendingAttachment(
      attachment = Attachment.File("content://test/done.pdf", "application/pdf"),
      displayName = "done.pdf",
      mimeType = "application/pdf",
      submissionState = CloudAttachmentSubmissionState.COMPLETED,
      id = "done",
    )
    val selected = CloudPendingAttachment(
      attachment = Attachment.File("content://test/next.pdf", "application/pdf"),
      displayName = "next.pdf",
      mimeType = "application/pdf",
      id = "next",
    )

    val updated = updateCloudAttachmentStates(
      listOf(completed, selected),
      setOf(selected.id),
      CloudAttachmentSubmissionState.PREPARING,
    )

    assertEquals(CloudAttachmentSubmissionState.COMPLETED, updated[0].submissionState)
    assertEquals(CloudAttachmentSubmissionState.PREPARING, updated[1].submissionState)
  }

  @Test
  fun cloudAttachmentValidationRequiresKnownSupportedModality() {
    assertTrue(cloudAttachmentMimeTypeIsSupported("image/jpeg", setOf(ModelModality.IMAGE)))
    assertTrue(cloudAttachmentMimeTypeIsSupported("audio/wav", setOf(ModelModality.AUDIO)))
    assertTrue(cloudAttachmentMimeTypeIsSupported("video/mp4", setOf(ModelModality.VIDEO)))
    assertTrue(cloudAttachmentMimeTypeIsSupported("application/pdf", setOf(ModelModality.FILE)))
    assertFalse(cloudAttachmentMimeTypeIsSupported("image/jpeg", setOf(ModelModality.TEXT)))
    assertFalse(cloudAttachmentMimeTypeIsSupported("application/zip", setOf(ModelModality.FILE)))
    assertFalse(cloudAttachmentMimeTypeIsSupported("image/jpeg", emptySet()))
  }
}
