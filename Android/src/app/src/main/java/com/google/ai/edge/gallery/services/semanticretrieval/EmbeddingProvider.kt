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

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Stable provider-neutral identity for one vector space. A null dimension is permitted only until a provider returns its first vector. */
data class EmbeddingSpaceIdentity(
  val providerId: String,
  val modelId: String,
  val modelVersion: String?,
  val dimensions: Int?,
  val taskType: String,
  val normalization: EmbeddingNormalization,
  val preprocessingVersion: String,
  /** Stable fingerprint for provider/model options that can change generated vectors. */
  val configurationFingerprint: String = "default",
  /** Explicit input-modality/task profile used to prevent incompatible index reuse. */
  val modalityProfile: String = "unspecified",
) {
  init {
    require(providerId.isNotBlank()) { "Embedding provider ID must not be blank." }
    require(modelId.isNotBlank()) { "Embedding model ID must not be blank." }
    require(modelVersion == null || modelVersion.isNotBlank()) {
      "Embedding model version must be non-blank when specified."
    }
    require(dimensions == null || dimensions > 0) { "Embedding dimensions must be positive when known." }
    require(taskType.isNotBlank()) { "Embedding task type must not be blank." }
    require(preprocessingVersion.isNotBlank()) {
      "Embedding preprocessing version must not be blank."
    }
    require(configurationFingerprint.isNotBlank()) {
      "Embedding configuration fingerprint must not be blank."
    }
    require(modalityProfile.isNotBlank()) {
      "Embedding modality profile must not be blank."
    }
  }
}

enum class EmbeddingNormalization {
  NONE,
  L2,
}

/** Modalities understood by the shared embedding contract. */
enum class EmbeddingModality {
  TEXT,
  IMAGE,
  AUDIO,
  VIDEO,
}

/** Capabilities describe accepted Gallery requests, not merely provider marketing claims. */
data class EmbeddingCapabilities(
  val inputModalities: Set<EmbeddingModality>,
  val supportsMixedModalities: Boolean,
  val supportsBatchRequests: Boolean,
  val maxBatchSize: Int? = null,
  /** Maximum still images accepted inside one aggregated embedding item, when documented. */
  val maxImagesPerItem: Int? = null,
  /** Maximum aggregate audio duration accepted inside one embedding item, when documented. */
  val maxAudioDurationSecondsPerItem: Int? = null,
  /** Maximum aggregate video duration accepted inside one embedding item, when documented. */
  val maxVideoDurationSecondsPerItem: Int? = null,
  /** Maximum serialized inline request size, when the provider documents a hard ceiling. */
  val maxInlineRequestBytes: Long? = null,
  /** Whether Gallery may pass locally held encoded image bytes directly to this provider. */
  val supportsLocalImageBytes: Boolean = true,
  /** Whether callers may pass an already-hosted HTTPS image URL without Gallery uploading it. */
  val supportsRemoteImageUrls: Boolean = false,
) {
  init {
    require(inputModalities.isNotEmpty()) { "At least one embedding input modality is required." }
    require(maxBatchSize == null || maxBatchSize > 0) {
      "Embedding max batch size must be positive when specified."
    }
    require(maxImagesPerItem == null || maxImagesPerItem > 0) {
      "Embedding image limit must be positive when specified."
    }
    require(maxAudioDurationSecondsPerItem == null || maxAudioDurationSecondsPerItem > 0) {
      "Embedding audio duration limit must be positive when specified."
    }
    require(maxVideoDurationSecondsPerItem == null || maxVideoDurationSecondsPerItem > 0) {
      "Embedding video duration limit must be positive when specified."
    }
    require(maxInlineRequestBytes == null || maxInlineRequestBytes > 0L) {
      "Embedding inline request size limit must be positive when specified."
    }
  }
}

/**
 * One independently embedded item.
 *
 * Parts within an item are combined into one vector when the provider supports that operation.
 * Separate items in an [EmbeddingRequest] always produce separate result vectors in the same order.
 */
data class EmbeddingItem(val parts: List<EmbedPart>) {
  init {
    require(parts.isNotEmpty()) { "An embedding item must contain at least one part." }
  }
}

/** A batch of independent embedding items. */
data class EmbeddingRequest(val items: List<EmbeddingItem>) {
  init {
    require(items.isNotEmpty()) { "An embedding request must contain at least one item." }
  }
}

/** One result vector, associated with its original request item index. */
class EmbeddingVector(val itemIndex: Int, values: FloatArray) {
  val values: FloatArray = values.copyOf()

  init {
    require(itemIndex >= 0) { "Embedding item index cannot be negative." }
    require(this.values.isNotEmpty()) { "Embedding vector cannot be empty." }
    require(this.values.all { it.isFinite() }) { "Embedding vector must contain only finite values." }
  }
}

/** Results from one provider request. */
data class EmbeddingResult(
  val space: EmbeddingSpaceIdentity,
  val vectors: List<EmbeddingVector>,
  val requestDurationMillis: Long,
) {
  init {
    require(vectors.isNotEmpty()) { "Embedding result must contain at least one vector." }
    require(requestDurationMillis >= 0) { "Embedding request duration cannot be negative." }
    require(vectors.map { it.itemIndex } == vectors.indices.toList()) {
      "Embedding result vectors must preserve contiguous request order."
    }
    require(space.dimensions != null && vectors.all { it.values.size == space.dimensions }) {
      "Every embedding vector must match the declared embedding-space dimension."
    }
  }
}

/**
 * Provider-neutral asynchronous embedding interface.
 *
 * A provider must return one vector per request item and must identify the exact vector space.
 * Provider implementations own their modality serialization, batching and transport semantics.
 */
interface EmbeddingProvider {
  val space: EmbeddingSpaceIdentity
  val capabilities: EmbeddingCapabilities

  suspend fun embed(request: EmbeddingRequest): EmbeddingResult
}

/**
 * Coroutine adapter over the existing synchronous MediaPipe/Gemma [OnDeviceEmbedder].
 *
 * The adapter moves blocking inference to [ioDispatcher], preserves the current MediaPipe
 * implementation and returns one vector per request item. It deliberately does not own or close
 * the supplied embedder because its caller owns the model lifecycle and may share the instance
 * with other services.
 */
class LocalEmbeddingProvider(
  private val embedder: OnDeviceEmbedder,
  override val space: EmbeddingSpaceIdentity,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : EmbeddingProvider {
  init {
    require(space.dimensions != null) { "Local embedding spaces must declare their dimensions before inference." }
  }

  override val capabilities: EmbeddingCapabilities
    get() = EmbeddingCapabilities(
      inputModalities = buildSet {
        add(EmbeddingModality.TEXT)
        add(EmbeddingModality.IMAGE)
        if (embedder.supportsAudio() && embedder.supportsMultimodal()) add(EmbeddingModality.AUDIO)
      },
      supportsMixedModalities = embedder.supportsMultimodal(),
      supportsBatchRequests = true,
    )

  override suspend fun embed(request: EmbeddingRequest): EmbeddingResult =
    withContext(ioDispatcher) {
      check(embedder.isAvailable()) { "Local embedding model is not available." }
      val startNanos = System.nanoTime()
      val vectors = request.items.mapIndexed { index, item ->
        currentCoroutineContext().ensureActive()
        val vector = embedItem(item)
        require(vector.size == space.dimensions) {
          "Local embedding dimension mismatch: expected ${space.dimensions}, received ${vector.size}."
        }
        require(vector.all { it.isFinite() }) {
          "Local embedding result contains a non-finite value."
        }
        EmbeddingVector(index, vector)
      }
      currentCoroutineContext().ensureActive()
      val durationMillis = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
      EmbeddingResult(space, vectors, durationMillis)
    }

  private fun embedItem(item: EmbeddingItem): FloatArray {
    val parts = item.parts
    val modalities = parts.map { part ->
      when (part) {
        is EmbedPart.Text -> EmbeddingModality.TEXT
        is EmbedPart.Image -> EmbeddingModality.IMAGE
        is EmbedPart.RemoteImageUrl -> EmbeddingModality.IMAGE
        is EmbedPart.Audio -> EmbeddingModality.AUDIO
        is EmbedPart.Video -> EmbeddingModality.VIDEO
      }
    }.toSet()

    require(EmbeddingModality.VIDEO !in modalities) {
      "The active Local embedding model does not support video input."
    }
    require(EmbeddingModality.AUDIO !in modalities || embedder.supportsAudio()) {
      "The active Local embedding model does not support audio input."
    }

    if (parts.size == 1) {
      return when (val part = parts.single()) {
        is EmbedPart.Text ->
          checkNotNull(embedder.generateTextEmbedding(part.text)) {
            "Local text embedding failed."
          }
        is EmbedPart.Image ->
          checkNotNull(embedder.generateImageEmbedding(part.imageData)) {
            "Local image embedding failed."
          }
        is EmbedPart.RemoteImageUrl ->
          error("Local embedding providers cannot consume remote image URLs.")
        is EmbedPart.Audio -> {
          require(parts.none { it is EmbedPart.RemoteImageUrl }) {
      "Local embedding providers cannot consume remote image URLs."
    }
    require(embedder.supportsMultimodal()) {
            "The active Local embedding model cannot embed audio parts."
          }
          checkNotNull(embedder.generateMultimodalEmbedding(parts)) {
            "Local audio embedding failed."
          }
        }
        is EmbedPart.Video -> error("Local video embedding was rejected before dispatch.")
      }
    }

    if (parts.all { it is EmbedPart.Image }) {
      return checkNotNull(
        embedder.generateImagesEmbedding(parts.map { (it as EmbedPart.Image).imageData }),
      ) { "Local image-batch embedding failed." }
    }

    require(embedder.supportsMultimodal()) {
      "The active Local embedding model does not support mixed-modality input."
    }
    return checkNotNull(embedder.generateMultimodalEmbedding(parts)) {
      "Local multimodal embedding failed."
    }
  }
}
