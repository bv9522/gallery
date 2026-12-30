/*
 * Copyright 2026 Google LLC
 * Licensed under the Apache License, Version 2.0.
 */
package com.google.ai.edge.gallery.ui.llmchat

import com.google.ai.edge.gallery.data.cloud.ModelModality
import com.google.ai.edge.gallery.data.cloud.CloudGalleryInterface
import com.google.ai.edge.gallery.data.cloud.CloudOperation
import com.google.ai.edge.gallery.ui.llmchat.askimage.AskImageOperation
import com.google.ai.edge.gallery.ui.llmchat.askimage.resolveAskImageOperationSelection
import com.google.ai.edge.gallery.agent.Attachment
import com.google.ai.edge.gallery.data.BuiltInTaskId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class CloudChatScreenCapabilityTest {
  @Test
  fun cloudTransientComposerStateIsIsolatedAcrossInterfacesAndModels() {
    val audioScope = cloudChatTransientScopeKey("openrouter:model-a", BuiltInTaskId.LLM_ASK_AUDIO)
    val imageScope = cloudChatTransientScopeKey("openrouter:model-a", BuiltInTaskId.LLM_ASK_IMAGE)
    val otherModelScope = cloudChatTransientScopeKey("openrouter:model-b", BuiltInTaskId.LLM_ASK_AUDIO)

    assertTrue(audioScope != imageScope)
    assertTrue(audioScope != otherModelScope)
    assertEquals(audioScope, cloudChatTransientScopeKey("openrouter:model-a", BuiltInTaskId.LLM_ASK_AUDIO))
  }

  @Test
  fun everyCloudCapableTaskRoutesToItsMatchingInterfaceAndOperation() {
    assertEquals(CloudGalleryInterface.AI_CHAT, cloudChatEntryPointForTask(BuiltInTaskId.LLM_CHAT))
    assertEquals(CloudGalleryInterface.AGENT_CHAT, cloudChatEntryPointForTask(BuiltInTaskId.LLM_AGENT_CHAT))
    assertEquals(CloudGalleryInterface.ASK_IMAGE, cloudChatEntryPointForTask(BuiltInTaskId.LLM_ASK_IMAGE))
    assertEquals(CloudGalleryInterface.AUDIO_SCRIBE, cloudChatEntryPointForTask(BuiltInTaskId.LLM_ASK_AUDIO))
    assertEquals(CloudGalleryInterface.VIDEO_MOMENT, cloudChatEntryPointForTask(BuiltInTaskId.VIDEO_MOMENT_FINDER))
    assertEquals(null, cloudChatEntryPointForTask(BuiltInTaskId.LLM_TEST))

    assertEquals(CloudOperation.TEXT_CONVERSATION, cloudOperationForInterface(CloudGalleryInterface.AI_CHAT))
    assertEquals(CloudOperation.TEXT_CONVERSATION, cloudOperationForInterface(CloudGalleryInterface.AGENT_CHAT))
    assertEquals(CloudOperation.IMAGE_UNDERSTANDING, cloudOperationForInterface(CloudGalleryInterface.ASK_IMAGE))
    assertEquals(CloudOperation.AUDIO_TRANSCRIPTION, cloudOperationForInterface(CloudGalleryInterface.AUDIO_SCRIBE))
    assertEquals(CloudOperation.VIDEO_ANALYSIS, cloudOperationForInterface(CloudGalleryInterface.VIDEO_MOMENT))
  }

  @Test
  fun mediaInterfacesOfferAllThreeIndependentOperationFamilies() {
    assertEquals(
      listOf(CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.IMAGE_EDITING, CloudOperation.IMAGE_GENERATION),
      cloudOperationsForInterface(CloudGalleryInterface.ASK_IMAGE),
    )
    assertEquals(
      listOf(CloudOperation.AUDIO_TRANSCRIPTION, CloudOperation.AUDIO_EDITING, CloudOperation.AUDIO_GENERATION),
      cloudOperationsForInterface(CloudGalleryInterface.AUDIO_SCRIBE),
    )
    assertEquals(
      listOf(CloudOperation.VIDEO_ANALYSIS, CloudOperation.VIDEO_EDITING, CloudOperation.VIDEO_GENERATION),
      cloudOperationsForInterface(CloudGalleryInterface.VIDEO_MOMENT),
    )
    assertEquals(
      listOf(CloudOperation.TEXT_CONVERSATION),
      cloudOperationsForInterface(CloudGalleryInterface.AI_CHAT),
    )
  }

  @Test
  fun sharedAskImageOperationProjectionMapsOnlyImageOperations() {
    assertEquals(
      listOf(
        AskImageOperation.UNDERSTANDING,
        AskImageOperation.EDITING,
        AskImageOperation.GENERATION,
      ),
      askImageOperationsForCloud(
        listOf(
          CloudOperation.IMAGE_UNDERSTANDING,
          CloudOperation.IMAGE_EDITING,
          CloudOperation.IMAGE_GENERATION,
          CloudOperation.TEXT_CONVERSATION,
          CloudOperation.AUDIO_TRANSCRIPTION,
        ),
      ),
    )
    assertEquals(
      AskImageOperation.UNDERSTANDING,
      askImageOperationForCloud(CloudOperation.IMAGE_UNDERSTANDING),
    )
    assertEquals(
      AskImageOperation.EDITING,
      askImageOperationForCloud(CloudOperation.IMAGE_EDITING),
    )
    assertEquals(
      AskImageOperation.GENERATION,
      askImageOperationForCloud(CloudOperation.IMAGE_GENERATION),
    )
    assertEquals(null, askImageOperationForCloud(CloudOperation.TEXT_CONVERSATION))
  }

  @Test
  fun cloudAskImageChoicesSelectGenerationWithoutAttachmentsAndImageOperationsWithAttachments() {
    val supported = setOf(
      CloudOperation.IMAGE_UNDERSTANDING,
      CloudOperation.IMAGE_EDITING,
      CloudOperation.IMAGE_GENERATION,
    )
    val operations = cloudOperationsForInterface(CloudGalleryInterface.ASK_IMAGE)

    assertEquals(
      listOf(CloudOperation.IMAGE_GENERATION),
      cloudAskImageOperationChoices(
        operations = operations,
        hasImageAttachments = false,
        isSupported = { it in supported },
      ),
    )
    assertEquals(
      emptyList<CloudOperation>(),
      cloudAskImageOperationChoices(
        operations = operations,
        hasImageAttachments = false,
        isSupported = { it != CloudOperation.IMAGE_GENERATION },
      ),
    )
    assertEquals(
      listOf(CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.IMAGE_EDITING),
      cloudAskImageOperationChoices(
        operations = operations,
        hasImageAttachments = true,
        isSupported = { it in supported },
      ),
    )
    assertEquals(
      listOf(CloudOperation.IMAGE_UNDERSTANDING),
      cloudAskImageOperationChoices(
        operations = operations,
        hasImageAttachments = true,
        isSupported = { it == CloudOperation.IMAGE_UNDERSTANDING },
      ),
    )
  }

  @Test
  fun cloudAskImageSelectorIsOnlyNeededWhenMultipleOperationsAreSupported() {
    assertFalse(shouldShowCloudAskImageOperationSelector(listOf(CloudOperation.IMAGE_UNDERSTANDING)))
    assertTrue(
      shouldShowCloudAskImageOperationSelector(
        listOf(CloudOperation.IMAGE_UNDERSTANDING, CloudOperation.IMAGE_EDITING),
      ),
    )
  }

  @Test
  fun cloudAskImageSelectorUsesTheOnlyAvailableOperationAndRejectsStaleSelection() {
    assertEquals(
      AskImageOperation.GENERATION,
      resolveAskImageOperationSelection(
        selected = AskImageOperation.UNDERSTANDING,
        available = listOf(AskImageOperation.GENERATION),
      ),
    )
    assertEquals(
      AskImageOperation.EDITING,
      resolveAskImageOperationSelection(
        selected = AskImageOperation.EDITING,
        available = listOf(AskImageOperation.UNDERSTANDING, AskImageOperation.EDITING),
      ),
    )
    assertEquals(
      null,
      resolveAskImageOperationSelection(
        selected = AskImageOperation.UNDERSTANDING,
        available = emptyList(),
      ),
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
  fun audioScribeComposerEnforcesSingleVerifiedThirtySecondClip() {
    assertEquals(null, cloudAudioAttachmentValidationError(0, 30_000L))
    assertEquals(
      "Audio Scribe accepts one audio clip per message. Remove the existing clip before adding another.",
      cloudAudioAttachmentValidationError(1, 1_000L),
    )
    assertEquals(
      "Gallery could not verify this audio clip's duration. Choose another file with readable duration metadata.",
      cloudAudioAttachmentValidationError(0, null),
    )
    assertEquals(
      "Audio Scribe supports clips up to 30 seconds. Choose a shorter clip.",
      cloudAudioAttachmentValidationError(0, 30_001L),
    )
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
