/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */

package com.google.ai.edge.gallery.services.semanticretrieval

import kotlinx.coroutines.flow.StateFlow

/** Injectable construction seam used by provider/session orchestration and deterministic tests. */
fun interface VideoMomentIndexCreator {
  fun create(provider: EmbeddingProvider): VideoMomentIndex
}

/**
 * Provider-neutral vector index consumed by Video Moment.
 *
 * The feature owns project/window metadata and media extraction; an index owns vectors for exactly
 * one [EmbeddingSpaceIdentity]. Implementations must never mix vectors from different spaces.
 */
interface VideoMomentIndex : AutoCloseable {
  val indexedIds: StateFlow<Set<String>>

  suspend fun fetchRecordIdentifiers(): Set<String>

  suspend fun addMultimodalRecord(
    id: String,
    parts: List<EmbedPart>,
    metadata: Map<String, String> = emptyMap(),
  )

  suspend fun deleteRecordsWithIdPrefix(idPrefix: String): Int

  suspend fun retrieveEntities(
    queryText: String,
    metadataFilter: Map<String, String>,
    limit: Int = 1000,
  ): List<SemanticRetrievalResult>

  /** Null means that the implementation cannot currently determine image support. */
  fun supportsImageEmbedding(): Boolean?

  /** Maximum still images accepted in one window, or null when no limit is declared. */
  fun maxImagesPerEmbeddingItem(): Int?

  /** Null means that the implementation cannot currently determine audio support. */
  fun supportsAudioEmbedding(): Boolean?

  override fun close()
}
