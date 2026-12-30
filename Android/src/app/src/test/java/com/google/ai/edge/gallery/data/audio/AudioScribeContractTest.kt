package com.google.ai.edge.gallery.data.audio

import com.google.ai.edge.gallery.data.cloud.ChatModelIdentity
import com.google.ai.edge.gallery.data.cloud.CloudChatAttachment
import com.google.ai.edge.gallery.data.cloud.CloudModel
import com.google.ai.edge.gallery.data.cloud.CloudModelCapabilities
import com.google.ai.edge.gallery.data.cloud.CloudOperation
import com.google.ai.edge.gallery.data.cloud.CloudProvider
import com.google.ai.edge.gallery.data.cloud.ModelModality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioScribeContractTest {
  private val identity = ChatModelIdentity("local", "test-audio-model", "Test Audio Model")
  private val clip = AudioScribeAttachmentDescriptor(
    displayName = "sample.wav", mimeType = "audio/wav", encodedByteCount = 128_000,
    durationMillis = 30_000, sampleRateHz = 16_000, channelCount = 1,
  )

  @Test
  fun operationIdsMapToTheThreeIndependentCloudOperationFamilies() {
    assertEquals(CloudOperation.AUDIO_TRANSCRIPTION, AudioScribeOperation.TRANSCRIPTION.cloudOperation)
    assertEquals(CloudOperation.AUDIO_EDITING, AudioScribeOperation.EDITING.cloudOperation)
    assertEquals(CloudOperation.AUDIO_GENERATION, AudioScribeOperation.GENERATION.cloudOperation)
  }

  @Test
  fun requestAcceptsOneThirtySecondClipAndProviderSpecificMime() {
    val request = AudioScribeTurnRequest(
      "session-1", "turn-1", identity, "Transcribe this clip.",
      AudioScribeOperation.TRANSCRIPTION, listOf(clip.copy(mimeType = "audio/mpeg")), true, true,
    )
    assertEquals(1, request.attachments.size)
    assertEquals("audio/mpeg", request.attachments.single().mimeType)
  }

  @Test
  fun requestRejectsMultipleClipsMissingClipAndUnknownDuration() {
    assertThrows(IllegalArgumentException::class.java) {
      AudioScribeTurnRequest("s", "t", identity, "", AudioScribeOperation.TRANSCRIPTION,
        listOf(clip, clip), true, true)
    }
    assertThrows(IllegalArgumentException::class.java) {
      AudioScribeTurnRequest("s", "t", identity, "", AudioScribeOperation.TRANSCRIPTION,
        emptyList(), true, true)
    }
    assertThrows(IllegalArgumentException::class.java) {
      AudioScribeTurnRequest("s", "t", identity, "", AudioScribeOperation.TRANSCRIPTION,
        listOf(clip.copy(durationMillis = null)), true, true)
    }
  }

  @Test
  fun descriptorRejectsNonAudioMimeAndClipsLongerThanThirtySeconds() {
    assertThrows(IllegalArgumentException::class.java) { clip.copy(mimeType = "image/png") }
    assertThrows(IllegalArgumentException::class.java) { clip.copy(durationMillis = 30_001) }
  }

  @Test
  fun audioArtifactOwnsAndCanClearItsPayload() {
    val input = byteArrayOf(1, 2, 3)
    val artifact = AudioScribeTurnResult.AudioArtifact("audio/wav", input)
    input.fill(0)
    assertTrue(artifact.copyBytes().contentEquals(byteArrayOf(1, 2, 3)))
    artifact.clear()
    assertFalse(artifact.copyBytes().any { it != 0.toByte() })
  }

  @Test
  fun cloudAttachmentPreservesDurationForAudioScribeValidation() {
    val longAttachment = CloudChatAttachment(
      displayName = "too-long.wav",
      mimeType = "audio/wav",
      bytes = byteArrayOf(1, 2, 3),
      durationMillis = 30_001,
    )
    assertEquals(30_001L, longAttachment.durationMillis)
    assertThrows(IllegalArgumentException::class.java) {
      AudioScribeAttachmentDescriptor(
        displayName = longAttachment.displayName,
        mimeType = longAttachment.mimeType,
        encodedByteCount = longAttachment.bytes.size.toLong(),
        durationMillis = longAttachment.durationMillis,
      )
    }
    assertThrows(IllegalArgumentException::class.java) {
      CloudChatAttachment(
        displayName = "not-audio.png",
        mimeType = "image/png",
        bytes = byteArrayOf(1, 2, 3),
        durationMillis = 1_000,
      )
    }
  }

  @Test
  fun modalityAloneDoesNotEnableCloudAudioScribeOperations() {
    val catalogOnly = CloudModel(
      provider = CloudProvider.OPENROUTER, id = "provider/audio-model", displayName = "Audio Model",
      capabilities = CloudModelCapabilities(
        inputModalities = setOf(ModelModality.AUDIO),
        outputModalities = setOf(ModelModality.TEXT),
      ),
    )
    assertTrue(catalogOnly.audioScribeOperations().isEmpty())
  }

  @Test
  fun cloudOperationMappingDoesNotCollapseEditingOrGenerationIntoTranscription() {
    assertEquals(
      listOf(CloudOperation.AUDIO_TRANSCRIPTION, CloudOperation.AUDIO_EDITING, CloudOperation.AUDIO_GENERATION),
      AudioScribeOperation.entries.map { it.cloudOperation },
    )
  }
}
