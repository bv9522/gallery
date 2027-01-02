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
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudEmbeddingInferenceContractTest {
  private fun model(provider: CloudProvider) = CloudModel(
    provider = provider,
    id = if (provider == CloudProvider.OPENROUTER) "google/gemini-embedding-2-preview" else "gemini-embedding-2",
    displayName = "Embedding test model",
  )

  @Test
  fun openRouterSerializesTextAndImageIntoDedicatedEmbeddingInput() {
    val request = CloudEmbeddingRequest(
      model = model(CloudProvider.OPENROUTER),
      parts = listOf(
        CloudEmbeddingInputPart.Text("A red bicycle"),
        CloudEmbeddingInputPart.RemoteImage("https://images.example.test/bicycle.png"),
      ),
      outputDimensionality = 768,
    )

    val body = CloudEmbeddingProviderProtocol.openRouterRequest(request).toString()

    assertTrue(body.contains("\"encoding_format\":\"float\""))
    assertTrue(body.contains("\"type\":\"text\""))
    assertTrue(body.contains("\"type\":\"image_url\""))
    assertTrue(body.contains("https://images.example.test/bicycle.png"))
    assertTrue(body.contains("\"dimensions\":768"))
    assertTrue(!body.contains("\"messages\""))
  }

  @Test
  fun openRouterRejectsInlineImageBytesUntilAProviderUploadContractExists() {
    val request = CloudEmbeddingRequest(
      model = model(CloudProvider.OPENROUTER),
      parts = listOf(CloudEmbeddingInputPart.InlineMedia("image/png", byteArrayOf(1, 2, 3))),
      semanticOperationId = "image-embedding",
    )

    assertThrows(IllegalArgumentException::class.java) {
      CloudEmbeddingProviderProtocol.openRouterRequest(request)
    }
  }

  @Test
  fun openRouterSerializesTextBatchesAsStringArrays() {
    val request = CloudEmbeddingRequest(
      model = model(CloudProvider.OPENROUTER),
      parts = listOf(
        CloudEmbeddingInputPart.Text("first"),
        CloudEmbeddingInputPart.Text("second"),
      ),
    )

    val body = CloudEmbeddingProviderProtocol.openRouterRequest(request).toString()

    assertTrue(body.contains("\"input\":[\"first\",\"second\"]"))
    assertTrue(!body.contains("\"content\""))
  }

  @Test
  fun openRouterRejectsMediaTypesWithoutDocumentedEmbeddingInputContract() {
    val request = CloudEmbeddingRequest(
      model = model(CloudProvider.OPENROUTER),
      parts = listOf(
        CloudEmbeddingInputPart.InlineMedia("audio/mpeg", byteArrayOf(1, 2, 3)),
      ),
      semanticOperationId = "audio-embedding",
    )

    assertThrows(IllegalArgumentException::class.java) {
      CloudEmbeddingProviderProtocol.openRouterRequest(request)
    }
  }

  @Test
  fun geminiSerializesNativeMultimodalContentAndProviderOptions() {
    val request = CloudEmbeddingRequest(
      model = model(CloudProvider.GEMINI_DEVELOPER),
      parts = listOf(
        CloudEmbeddingInputPart.Text("Summarize the sound"),
        CloudEmbeddingInputPart.InlineMedia("audio/mpeg", byteArrayOf(1, 2, 3), durationMillis = 30_000L),
      ),
      semanticOperationId = "audio-embedding",
      outputDimensionality = 1024,
    )

    val body = CloudEmbeddingProviderProtocol.geminiRequest(request).toString()

    assertTrue(body.contains("\"inlineData\""))
    assertTrue(body.contains("\"mimeType\":\"audio/mpeg\""))
    assertTrue(body.contains("\"outputDimensionality\":1024"))
    assertTrue(!body.contains("\"taskType\""))
    assertTrue(!body.contains("\"contents\""))
  }

  @Test
  fun geminiEmbedding001AcceptsTaskTypeAndTitleOptions() {
    val request = CloudEmbeddingRequest(
      model = model(CloudProvider.GEMINI_DEVELOPER).copy(id = "gemini-embedding-001"),
      parts = listOf(CloudEmbeddingInputPart.Text("A document")),
      providerTaskType = "RETRIEVAL_DOCUMENT",
      providerTitle = "Reference",
    )

    val body = CloudEmbeddingProviderProtocol.geminiRequest(request).toString()

    assertTrue(body.contains("\"taskType\":\"RETRIEVAL_DOCUMENT\""))
    assertTrue(body.contains("\"title\":\"Reference\""))
  }

  @Test
  fun geminiEmbedding2RejectsEmbedding001OnlyTaskOptions() {
    val request = CloudEmbeddingRequest(
      model = model(CloudProvider.GEMINI_DEVELOPER),
      parts = listOf(CloudEmbeddingInputPart.Text("A document")),
      providerTaskType = "RETRIEVAL_DOCUMENT",
    )

    assertThrows(IllegalArgumentException::class.java) {
      CloudEmbeddingProviderProtocol.geminiRequest(request)
    }
  }

  @Test
  fun openRouterParserReturnsValidatedVectorArtifactsAndUsage() {
    val result = CloudEmbeddingProviderProtocol.parseOpenRouterResponse(
      body = """{"model":"provider/embed","data":[{"index":0,"embedding":[0.1,0.2,0.3]}],"usage":{"prompt_tokens":12,"total_tokens":12}}""",
      requestedModelId = "requested/model",
    )

    assertEquals("provider/embed", result.embeddings.single().modelId)
    assertEquals(listOf(0.1, 0.2, 0.3), result.embeddings.single().values)
    assertEquals(12L, result.usage.inputTokens)
    assertEquals(12L, result.usage.totalTokens)
  }

  @Test
  fun geminiParserAcceptsSingleAndBatchResponseShapes() {
    val single = CloudEmbeddingProviderProtocol.parseGeminiResponse(
      body = """{"embedding":{"values":[0.25,0.5]}}""",
      requestedModelId = "gemini-embedding-2",
    )
    val batch = CloudEmbeddingProviderProtocol.parseGeminiResponse(
      body = """{"embeddings":[{"values":[0.1,0.2]},{"values":[0.3,0.4]}]}""",
      requestedModelId = "gemini-embedding-2",
    )

    assertEquals(listOf(0.25, 0.5), single.embeddings.single().values)
    assertEquals(2, batch.embeddings.size)
    assertEquals(2, batch.embeddings.first().dimensions)
  }


  @Test
  fun geminiEmbedding2EnforcesDocumentedMultimodalMediaLimits() {
    val webpImage = CloudEmbeddingRequest(
      model = model(CloudProvider.GEMINI_DEVELOPER),
      parts = listOf(CloudEmbeddingInputPart.InlineMedia("image/webp", byteArrayOf(1))),
      semanticOperationId = "image-embedding",
    )
    assertThrows(IllegalArgumentException::class.java) {
      CloudEmbeddingProviderProtocol.geminiRequest(webpImage)
    }

    val tooManyImages = CloudEmbeddingRequest(
      model = model(CloudProvider.GEMINI_DEVELOPER),
      parts = (1..7).map { CloudEmbeddingInputPart.InlineMedia("image/png", byteArrayOf(it.toByte())) },
      semanticOperationId = "image-embedding",
    )
    assertThrows(IllegalArgumentException::class.java) {
      CloudEmbeddingProviderProtocol.geminiRequest(tooManyImages)
    }

    val audioWithoutDuration = CloudEmbeddingRequest(
      model = model(CloudProvider.GEMINI_DEVELOPER),
      parts = listOf(CloudEmbeddingInputPart.InlineMedia("audio/wav", byteArrayOf(1))),
      semanticOperationId = "audio-embedding",
    )
    assertThrows(IllegalArgumentException::class.java) {
      CloudEmbeddingProviderProtocol.geminiRequest(audioWithoutDuration)
    }

    val longVideo = CloudEmbeddingRequest(
      model = model(CloudProvider.GEMINI_DEVELOPER),
      parts = listOf(CloudEmbeddingInputPart.InlineMedia("video/mp4", byteArrayOf(1), durationMillis = 120_001L, videoCodec = "H264")),
      semanticOperationId = "video-embedding",
    )
    assertThrows(IllegalArgumentException::class.java) {
      CloudEmbeddingProviderProtocol.geminiRequest(longVideo)
    }

    val videoWithoutCodec = CloudEmbeddingRequest(
      model = model(CloudProvider.GEMINI_DEVELOPER),
      parts = listOf(CloudEmbeddingInputPart.InlineMedia("video/mp4", byteArrayOf(1), durationMillis = 30_000L)),
      semanticOperationId = "video-embedding",
    )
    assertThrows(IllegalArgumentException::class.java) {
      CloudEmbeddingProviderProtocol.geminiRequest(videoWithoutCodec)
    }

    val unsupportedVideoCodec = CloudEmbeddingRequest(
      model = model(CloudProvider.GEMINI_DEVELOPER),
      parts = listOf(CloudEmbeddingInputPart.InlineMedia("video/mp4", byteArrayOf(1), durationMillis = 30_000L, videoCodec = "MPEG4")),
      semanticOperationId = "video-embedding",
    )
    assertThrows(IllegalArgumentException::class.java) {
      CloudEmbeddingProviderProtocol.geminiRequest(unsupportedVideoCodec)
    }

    val oversizedPdf = CloudEmbeddingRequest(
      model = model(CloudProvider.GEMINI_DEVELOPER),
      parts = listOf(CloudEmbeddingInputPart.InlineMedia("application/pdf", byteArrayOf(1), pageCount = 7)),
      semanticOperationId = "document-embedding",
    )
    assertThrows(IllegalArgumentException::class.java) {
      CloudEmbeddingProviderProtocol.geminiRequest(oversizedPdf)
    }
  }

  @Test
  fun embeddingParsersRejectMalformedOrIncompleteVectorCollections() {
    assertThrows(IllegalArgumentException::class.java) {
      CloudEmbeddingProviderProtocol.parseOpenRouterResponse(
        body = """{"model":"m","data":[{"index":0,"embedding":[0.1]},{"index":2,"embedding":[0.2]}]}""",
        requestedModelId = "m",
      )
    }
    assertThrows(IllegalStateException::class.java) {
      CloudEmbeddingProviderProtocol.parseOpenRouterResponse(
        body = """{"model":"m","data":[{"embedding":[0.1]}]}""",
        requestedModelId = "m",
      )
    }
    assertThrows(IllegalStateException::class.java) {
      CloudEmbeddingProviderProtocol.parseGeminiResponse(
        body = """{"embeddings":[{"values":[0.1]},null]}""",
        requestedModelId = "gemini-embedding-2",
      )
    }
  }

  @Test
  fun requestRejectsUnknownSemanticOperationAndInvalidDimensions() {
    assertThrows(IllegalArgumentException::class.java) {
      CloudEmbeddingRequest(
        model = model(CloudProvider.GEMINI_DEVELOPER),
        parts = listOf(CloudEmbeddingInputPart.Text("hello")),
        semanticOperationId = "image-captioning",
      )
    }
    assertThrows(IllegalArgumentException::class.java) {
      CloudEmbeddingRequest(
        model = model(CloudProvider.GEMINI_DEVELOPER),
        parts = listOf(CloudEmbeddingInputPart.Text("hello")),
        outputDimensionality = 0,
      )
    }
  }
}
