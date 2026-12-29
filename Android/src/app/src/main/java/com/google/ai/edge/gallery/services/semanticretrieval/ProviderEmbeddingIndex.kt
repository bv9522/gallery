/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */

package com.google.ai.edge.gallery.services.semanticretrieval

import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.core.TextPart
import com.google.mediapipe.tasks.retrieval.components.SqliteVectorStore
import com.google.mediapipe.tasks.retrieval.components.VectorStore
import com.google.mediapipe.tasks.retrieval.model.RetrievalRecord
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "ProviderEmbeddingIndex"
private const val METADATA_KEY_EMBEDDING_SPACE = "gallery_embedding_space"

private fun cosineSimilarity(left: FloatArray, right: FloatArray): Float {
  if (left.size != right.size || left.isEmpty()) return 0f
  var dot = 0f
  var leftNorm = 0f
  var rightNorm = 0f
  for (index in left.indices) {
    dot += left[index] * right[index]
    leftNorm += left[index] * left[index]
    rightNorm += right[index] * right[index]
  }
  val denominator = Math.sqrt(leftNorm.toDouble()) * Math.sqrt(rightNorm.toDouble())
  return if (denominator > 0.0) (dot / denominator).toFloat() else 0f
}

/**
 * Vector index backed by any Gallery [EmbeddingProvider].
 *
 * Unlike [SemanticRetrievalService], this implementation does not use MediaPipe's synchronous
 * SemanticRetriever embedding callback. It asks the injected provider for vectors directly and
 * stores them in a dimension-specific VectorStore. This is shared by Local and Cloud providers
 * without changing Video Moment orchestration.
 *
 * Every embedding identity receives a deterministic, separate database name. The existing Local
 * Gemma database and its 768-dimensional rows are never opened, migrated, or mixed by this class.
 */
class ProviderEmbeddingIndex(
  context: Context?,
  private val provider: EmbeddingProvider,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  customVectorStore: VectorStore? = null,
) : VideoMomentIndex {
  override val indexedIds: StateFlow<Set<String>>
    get() = _indexedIds.asStateFlow()

  private val _indexedIds = MutableStateFlow<Set<String>>(emptySet())
  private val providerIdentity = provider.space.copy(dimensions = null)
  @Volatile private var resolvedSpace: EmbeddingSpaceIdentity? =
    provider.space.takeIf { it.dimensions != null }
  @Volatile private var dimensions: Int? = resolvedSpace?.dimensions
  @Volatile private var spaceKey: String? = resolvedSpace?.let(::identityKey)
  val databaseName: String
    get() = resolvedSpace?.let(::databaseNameFor)
      ?: "video_moment_pending_${providerIdentity.providerId}_${providerIdentity.modelId}"

  private val spaceResolutionLock = Any()
  private val vectorStoreDelegate = lazy {
    val resolvedDimensions = requireNotNull(dimensions) {
      "Embedding dimensions must be resolved by the first real embedding before opening the persistent index."
    }
    customVectorStore ?: SqliteVectorStore(
      requireNotNull(context) { "A persistent Video Moment index requires an Android context." }
        .applicationContext,
      databaseName,
      resolvedDimensions,
    )
  }
  private val vectorStore: VectorStore by vectorStoreDelegate

  private val loadMutex = Mutex()
  // VectorStore is synchronous and close() is called from non-suspending lifecycle hooks. Serialize
  // every store operation with close() so ViewModel/task teardown cannot close SQLite mid-query.
  private val storeLock = Any()
  @Volatile private var indexLoaded = false
  @Volatile private var closed = false

  init {
    dimensions?.let { require(it > 0) { "Embedding dimensions must be positive." } }
    require(provider.capabilities.inputModalities.isNotEmpty()) {
      "The embedding provider must advertise at least one supported input modality."
    }
  }

  override suspend fun fetchRecordIdentifiers(): Set<String> {
    check(!closed) { "Video Moment embedding index is closed." }
    if (dimensions == null) return emptySet()
    ensureIndexLoaded()
    return withContext(ioDispatcher) { _indexedIds.value }
  }

  override suspend fun addMultimodalRecord(
    id: String,
    parts: List<EmbedPart>,
    metadata: Map<String, String>,
  ) {
    require(id.isNotBlank()) { "Video Moment record ID must not be blank." }
    require(parts.isNotEmpty()) { "Video Moment index records must contain at least one part." }
    check(!closed) { "Video Moment embedding index is closed." }
    ensureSupported(parts)

    val result = provider.embed(EmbeddingRequest(listOf(EmbeddingItem(parts))))
    resolveSpace(result.space)
    ensureIndexLoaded()
    val vector = result.vectors.singleOrNull()
      ?: throw IllegalStateException("Embedding provider did not return exactly one vector.")
    val expectedDimensions = requireNotNull(dimensions)
    require(vector.values.size == expectedDimensions) {
      "Embedding dimension mismatch: expected $expectedDimensions, received ${vector.values.size}."
    }

    withContext(ioDispatcher) {
      synchronized(storeLock) {
        check(!closed) { "Video Moment embedding index is closed." }
        val storedMetadata =
          SemanticRetrievalMetadata.encodeForStore(
            metadata + (METADATA_KEY_EMBEDDING_SPACE to requireNotNull(spaceKey)),
          )
        vectorStore.upsert(
          listOf(
            RetrievalRecord(
              id,
              // The index stores vectors and metadata only; never duplicate source frames/audio
              // into the vector database. MediaPipe's record still carries a harmless text part.
              listOf(TextPart("Video Moment vector")),
              vector.values,
              storedMetadata,
              /* parentId= */ null,
              /* childIds= */ null,
            ),
          ),
        )
        _indexedIds.update { it + id }
      }
    }
  }

  override suspend fun deleteRecordsWithIdPrefix(idPrefix: String): Int {
    check(!closed) { "Video Moment embedding index is closed." }
    if (dimensions == null) return 0
    ensureIndexLoaded()
    return withContext(ioDispatcher) {
      synchronized(storeLock) {
        check(!closed) { "Video Moment embedding index is closed." }
        val ids = _indexedIds.value.filter { it.startsWith(idPrefix) }
        if (ids.isEmpty()) return@synchronized 0
        vectorStore.delete(ids)
        _indexedIds.update { it - ids.toSet() }
        ids.size
      }
    }
  }

  override suspend fun retrieveEntities(
    queryText: String,
    metadataFilter: Map<String, String>,
    limit: Int,
  ): List<SemanticRetrievalResult> {
    require(queryText.isNotBlank()) { "Video Moment search query must not be blank." }
    require(limit > 0) { "Video Moment search limit must be positive." }
    require(EmbeddingModality.TEXT in provider.capabilities.inputModalities) {
      "The selected embedding provider does not support text search queries."
    }
    val result = provider.embed(
      EmbeddingRequest(listOf(EmbeddingItem(listOf(EmbedPart.Text(queryText))))),
    )
    resolveSpace(result.space)
    ensureIndexLoaded()
    val queryVector = result.vectors.singleOrNull()?.values
      ?: throw IllegalStateException("Embedding provider did not return exactly one query vector.")
    val expectedDimensions = requireNotNull(dimensions)
    require(queryVector.size == expectedDimensions) {
      "Query embedding dimension mismatch: expected $expectedDimensions, received ${queryVector.size}."
    }

    return withContext(ioDispatcher) {
      synchronized(storeLock) {
        check(!closed) { "Video Moment embedding index is closed." }
        val filter =
          SemanticRetrievalMetadata.encodeForStore(
            metadataFilter + (METADATA_KEY_EMBEDDING_SPACE to requireNotNull(spaceKey)),
          )
        val records =
          if (filter.isEmpty()) vectorStore.search(queryVector, limit)
          else vectorStore.search(queryVector, limit, filter)

        records
          .map { record ->
            val vector = record.embeddings
            SemanticRetrievalResult(
              id = record.id,
              embeddings = vector,
              metadata =
                SemanticRetrievalMetadata.decodeFromStore(record.metadata.orEmpty())
                  .filterKeys { it != METADATA_KEY_EMBEDDING_SPACE },
              similarityScore =
                if (vector.size == queryVector.size) {
                  cosineSimilarity(queryVector, vector)
                } else {
                  null
                },
            )
          }
          .distinctBy { it.id }
          .sortedByDescending { it.similarityScore ?: 0f }
      }
    }
  }

  override fun maxImagesPerEmbeddingItem(): Int? = provider.capabilities.maxImagesPerItem

  override fun supportsImageEmbedding(): Boolean =
    EmbeddingModality.IMAGE in provider.capabilities.inputModalities &&
      provider.capabilities.supportsLocalImageBytes

  override fun supportsAudioEmbedding(): Boolean =
    EmbeddingModality.AUDIO in provider.capabilities.inputModalities

  private fun ensureSupported(parts: List<EmbedPart>) {
    val modalities = parts.map { part ->
      when (part) {
        is EmbedPart.Text -> EmbeddingModality.TEXT
        is EmbedPart.Image -> EmbeddingModality.IMAGE
        is EmbedPart.RemoteImageUrl -> EmbeddingModality.IMAGE
        is EmbedPart.Audio -> EmbeddingModality.AUDIO
        is EmbedPart.Video -> EmbeddingModality.VIDEO
      }
    }.toSet()
    require(parts.none { it is EmbedPart.RemoteImageUrl } ||
      provider.capabilities.supportsRemoteImageUrls) {
      "The selected embedding provider does not accept remote image URL inputs."
    }
    require(parts.none { it is EmbedPart.Image } ||
      provider.capabilities.supportsLocalImageBytes) {
      "The selected embedding provider does not accept locally held image bytes."
    }
    require(modalities.all { it in provider.capabilities.inputModalities }) {
      "The selected embedding provider does not support all modalities in this Video Moment window."
    }
    require(modalities.size <= 1 || provider.capabilities.supportsMixedModalities) {
      "The selected embedding provider does not support mixed-modality Video Moment windows."
    }
    provider.capabilities.maxImagesPerItem?.let { maximum ->
      val imageCount = parts.count {
        it is EmbedPart.Image || it is EmbedPart.RemoteImageUrl
      }
      require(imageCount <= maximum) {
        "The selected embedding provider accepts at most $maximum images per embedding item."
      }
    }
    provider.capabilities.maxAudioDurationSecondsPerItem?.let { maximum ->
      val audioDurationSeconds = parts.filterIsInstance<EmbedPart.Audio>().sumOf {
        it.pcm.size.toDouble() / it.sampleRateHz.toDouble()
      }
      require(audioDurationSeconds <= maximum.toDouble()) {
        "The selected embedding provider accepts at most $maximum seconds of audio per embedding item."
      }
    }
    provider.capabilities.maxVideoDurationSecondsPerItem?.let { maximum ->
      val videoDurationMillis = parts.filterIsInstance<EmbedPart.Video>().sumOf { it.durationMillis }
      require(videoDurationMillis <= maximum.toLong() * 1_000L) {
        "The selected embedding provider accepts at most $maximum seconds of video per embedding item."
      }
    }
  }

  private fun resolveSpace(returnedSpace: EmbeddingSpaceIdentity) {
    require(returnedSpace.dimensions != null && returnedSpace.dimensions > 0) {
      "Embedding provider must return a positive vector dimension before persistent indexing."
    }
    require(returnedSpace.copy(dimensions = null) == providerIdentity) {
      "Embedding provider returned a vector from a different embedding-space identity."
    }
    synchronized(spaceResolutionLock) {
      val previous = resolvedSpace
      if (previous != null) {
        require(previous == returnedSpace) {
          "Embedding provider changed its vector-space identity; a new index is required."
        }
        return
      }
      resolvedSpace = returnedSpace
      spaceKey = identityKey(returnedSpace)
      // Publish dimensions last: readers that observe a non-null value also observe its key.
      dimensions = returnedSpace.dimensions
    }
  }

  private suspend fun ensureIndexLoaded() {
    check(!closed) { "Video Moment embedding index is closed." }
    check(dimensions != null && spaceKey != null) {
      "Embedding dimensions must be resolved before loading the persistent index."
    }
    if (indexLoaded) return
    loadMutex.withLock {
      check(!closed) { "Video Moment embedding index is closed." }
      if (indexLoaded) return
      withContext(ioDispatcher) {
        synchronized(storeLock) {
          check(!closed) { "Video Moment embedding index is closed." }
          indexLoaded = true
          try {
            val ids = vectorStore.getAllRecordIds().toSet()
            _indexedIds.value = ids
          } catch (failure: Exception) {
            indexLoaded = false
            throw failure
          }
        }
      }
    }
  }

  override fun close() {
    synchronized(storeLock) {
      if (closed) return
      closed = true
      if (vectorStoreDelegate.isInitialized()) {
        try {
          vectorStore.close()
        } catch (failure: Exception) {
          Log.w(TAG, "Failed to close vector index $databaseName.", failure)
        }
      }
    }
  }

  companion object {
    /** Stable database identity derived from every field that can change vector compatibility. */
    fun databaseNameFor(space: EmbeddingSpaceIdentity): String {
      require(space.dimensions != null && space.dimensions > 0) {
        "Persistent Video Moment indexes require a known positive dimension."
      }
      return "video_moment_${identityKey(space)}.db"
    }

    private fun identityKey(space: EmbeddingSpaceIdentity): String {
      val canonical =
        listOf(
          space.providerId,
          space.modelId,
          space.modelVersion.orEmpty(),
          space.dimensions?.toString().orEmpty(),
          space.taskType,
          space.normalization.name,
          space.preprocessingVersion,
          space.configurationFingerprint,
          space.modalityProfile,
        ).joinToString("\u001f")
      val digest = MessageDigest.getInstance("SHA-256")
        .digest(canonical.toByteArray(StandardCharsets.UTF_8))
      return digest.take(16).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
  }
}
