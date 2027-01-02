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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudInferenceArtifactTest {
  @Test
  fun legacyTextResultDefaultsToNoArtifacts() {
    val result = CloudInferenceResult(text = "hello")

    assertTrue(result.artifacts.isEmpty())
    assertTrue(result.embeddingArtifacts.isEmpty())
    assertTrue(result.structuredArtifacts.isEmpty())
  }

  @Test
  fun typedMediaArtifactsRetainTheirFormatAndMetadata() {
    val image = CloudImageArtifact(
      mimeType = "image/png",
      data = byteArrayOf(1, 2, 3),
      width = 640,
      height = 480,
    )
    val audio = CloudAudioArtifact(
      mimeType = "audio/wav",
      uri = "provider://audio/123",
      durationMillis = 2_500,
      sampleRateHz = 48_000,
      channels = 2,
    )
    val video = CloudVideoArtifact(
      mimeType = "video/mp4",
      uri = "provider://video/123",
      durationMillis = 10_000,
      width = 1920,
      height = 1080,
      frameRate = 30.0,
    )
    val document = CloudDocumentArtifact(
      mimeType = "application/pdf",
      uri = "provider://document/123",
      fileName = "result.pdf",
      pageCount = 4,
    )

    val result = CloudInferenceResult(
      text = "Generated media",
      artifacts = listOf(image, audio, video, document),
    )

    assertEquals(4, result.artifacts.size)
    assertEquals("image/png", (result.artifacts[0] as CloudImageArtifact).mimeType)
    assertEquals(48_000, (result.artifacts[1] as CloudAudioArtifact).sampleRateHz)
    assertEquals(30.0, (result.artifacts[2] as CloudVideoArtifact).frameRate!!, 0.0)
    assertEquals(4, (result.artifacts[3] as CloudDocumentArtifact).pageCount)
  }

  @Test
  fun embeddingAndStructuredOutputsRemainTyped() {
    val embedding = CloudEmbeddingArtifact(
      values = listOf(0.1, 0.2, 0.3),
      modelId = "provider/embed-model",
    )
    val structured = CloudStructuredArtifact(
      dataKind = CloudOperationDataKind.BOUNDING_BOXES,
      json = """{"boxes":[{"x":0.1,"y":0.2,"width":0.3,"height":0.4}]}""",
    )

    val result = CloudInferenceResult(
      text = "",
      embeddingArtifacts = listOf(embedding),
      structuredArtifacts = listOf(structured),
    )

    assertEquals(3, result.embeddingArtifacts.single().dimensions)
    assertEquals(CloudOperationDataKind.BOUNDING_BOXES, result.structuredArtifacts.single().dataKind)
  }
}
