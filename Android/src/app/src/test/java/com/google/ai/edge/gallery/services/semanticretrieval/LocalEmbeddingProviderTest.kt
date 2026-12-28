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

package com.google.ai.edge.gallery.services.semanticretrieval

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalEmbeddingProviderTest {
  @Test
  fun localAdapterPreservesItemOrderAndUsesTypedDispatch() = runBlocking {
    val embedder = FakeOnDeviceEmbedder()
    val provider = LocalEmbeddingProvider(embedder, testSpace(), Dispatchers.Unconfined)

    val result = provider.embed(
      EmbeddingRequest(
        listOf(
          EmbeddingItem(listOf(EmbedPart.Text("query"))),
          EmbeddingItem(listOf(EmbedPart.Image(byteArrayOf(1)))),
          EmbeddingItem(
            listOf(
              EmbedPart.Image(byteArrayOf(2)),
              EmbedPart.Image(byteArrayOf(3)),
            ),
          ),
          EmbeddingItem(
            listOf(
              EmbedPart.Text("timestamp"),
              EmbedPart.Image(byteArrayOf(4)),
              EmbedPart.Audio(shortArrayOf(1, 2), 16_000),
            ),
          ),
        ),
      ),
    )

    assertEquals(listOf("text", "image", "images:2", "multimodal:3"), embedder.calls)
    assertEquals(listOf(0, 1, 2, 3), result.vectors.map { it.itemIndex })
    assertEquals(listOf(1f, 2f, 3f, 4f), result.vectors.map { it.values[0] })
    assertEquals(testSpace(), result.space)
    assertTrue(result.requestDurationMillis >= 0)
    assertTrue(provider.capabilities.inputModalities.containsAll(
      setOf(EmbeddingModality.TEXT, EmbeddingModality.IMAGE, EmbeddingModality.AUDIO),
    ))
    assertTrue(provider.capabilities.supportsMixedModalities)
    assertTrue(provider.capabilities.supportsBatchRequests)
  }

  @Test
  fun localAdapterRejectsUnsupportedAudioAndMixedModalityRequests() = runBlocking {
    val embedder = FakeOnDeviceEmbedder(audio = false, multimodal = false)
    val provider = LocalEmbeddingProvider(embedder, testSpace(), Dispatchers.Unconfined)

    val audioFailure = runCatching {
      provider.embed(EmbeddingRequest(listOf(EmbeddingItem(listOf(
        EmbedPart.Audio(shortArrayOf(1), 16_000),
      )))))
    }.exceptionOrNull()
    assertTrue(audioFailure is IllegalArgumentException)
    assertTrue(EmbeddingModality.AUDIO !in provider.capabilities.inputModalities)

    val audioWithoutMultimodal = LocalEmbeddingProvider(
      FakeOnDeviceEmbedder(audio = true, multimodal = false),
      testSpace(),
      Dispatchers.Unconfined,
    )
    assertTrue(EmbeddingModality.AUDIO !in audioWithoutMultimodal.capabilities.inputModalities)

    val mixedFailure = runCatching {
      provider.embed(EmbeddingRequest(listOf(EmbeddingItem(listOf(
        EmbedPart.Text("timestamp"),
        EmbedPart.Image(byteArrayOf(1)),
      )))))
    }.exceptionOrNull()
    assertTrue(mixedFailure is IllegalArgumentException)
  }

  @Test
  fun localAdapterRejectsVideoPartsBeforeCallingTheOnDeviceEmbedder() = runBlocking {
    val embedder = FakeOnDeviceEmbedder()
    val provider = LocalEmbeddingProvider(embedder, testSpace(), Dispatchers.Unconfined)
    val failure = runCatching {
      provider.embed(EmbeddingRequest(listOf(EmbeddingItem(listOf(
        EmbedPart.Video(byteArrayOf(1), "video/mp4", 1_000L),
      )))))
    }.exceptionOrNull()
    assertTrue(failure is IllegalArgumentException)
    assertTrue(EmbeddingModality.VIDEO !in provider.capabilities.inputModalities)

    val remoteImageFailure = runCatching {
      provider.embed(EmbeddingRequest(listOf(EmbeddingItem(listOf(
        EmbedPart.RemoteImageUrl("https://images.example.test/frame.jpg"),
      )))))
    }.exceptionOrNull()
    assertTrue(remoteImageFailure is IllegalStateException)
    assertTrue(embedder.calls.isEmpty())
  }

  @Test
  fun localAdapterRejectsDimensionMismatchAndNonFiniteVectors() = runBlocking {
    val wrongDimension = LocalEmbeddingProvider(
      FakeOnDeviceEmbedder(textVector = floatArrayOf(1f, 2f)),
      testSpace(),
      Dispatchers.Unconfined,
    )
    val dimensionFailure = runCatching {
      wrongDimension.embed(
        EmbeddingRequest(listOf(EmbeddingItem(listOf(EmbedPart.Text("query"))))),
      )
    }.exceptionOrNull()
    assertTrue(dimensionFailure is IllegalArgumentException)

    val nonFinite = LocalEmbeddingProvider(
      FakeOnDeviceEmbedder(textVector = floatArrayOf(1f, Float.NaN, 3f)),
      testSpace(),
      Dispatchers.Unconfined,
    )
    val valueFailure = runCatching {
      nonFinite.embed(
        EmbeddingRequest(listOf(EmbeddingItem(listOf(EmbedPart.Text("query"))))),
      )
    }.exceptionOrNull()
    assertTrue(valueFailure is IllegalArgumentException)
  }

  private fun testSpace() = EmbeddingSpaceIdentity(
    providerId = "local-test",
    modelId = "test-embedding-model",
    modelVersion = "1",
    dimensions = 3,
    taskType = "SEMANTIC_RETRIEVAL",
    normalization = EmbeddingNormalization.L2,
    preprocessingVersion = "test-v1",
    configurationFingerprint = "test-config-v1",
    modalityProfile = "text-image-audio-v1",
  )

  private class FakeOnDeviceEmbedder(
    private val audio: Boolean = true,
    private val multimodal: Boolean = true,
    private val textVector: FloatArray = floatArrayOf(1f, 2f, 3f),
  ) : OnDeviceEmbedder {
    val calls = mutableListOf<String>()

    override fun isAvailable() = true

    override fun generateImageEmbedding(imageData: ByteArray): FloatArray {
      calls += "image"
      return floatArrayOf(2f, 2f, 2f)
    }

    override fun generateImagesEmbedding(imageDataList: List<ByteArray>): FloatArray {
      calls += "images:${imageDataList.size}"
      return floatArrayOf(3f, 3f, 3f)
    }

    override fun generateTextEmbedding(text: String): FloatArray {
      calls += "text"
      return textVector
    }

    override fun supportsAudio() = audio

    override fun supportsMultimodal() = multimodal

    override fun generateMultimodalEmbedding(parts: List<EmbedPart>): FloatArray {
      calls += "multimodal:${parts.size}"
      return floatArrayOf(4f, 4f, 4f)
    }
  }
}
