/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */

package com.google.ai.edge.gallery.services.semanticretrieval

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderEmbeddingIndexTest {
  @Test
  fun providerIndexStoresAndRetrievesOnlyWithinItsProjectAndSpace() = runBlocking {
    val provider = FakeProvider()
    val index = ProviderEmbeddingIndex(
      context = null,
      provider = provider,
      ioDispatcher = Dispatchers.Unconfined,
      customVectorStore = InMemoryVectorStore(),
    )

    index.addMultimodalRecord(
      id = "project-a/0-2000",
      parts = listOf(EmbedPart.Image(byteArrayOf(1, 2, 3))),
      metadata = mapOf(
        "parent_id" to "project-a",
        "start_time_ms" to "0",
        "end_time_ms" to "2000",
      ),
    )
    index.addMultimodalRecord(
      id = "project-b/0-2000",
      parts = listOf(EmbedPart.Image(byteArrayOf(4, 5, 6))),
      metadata = mapOf("parent_id" to "project-b", "start_time_ms" to "0"),
    )

    val results = index.retrieveEntities(
      queryText = "a person walking",
      metadataFilter = mapOf("parent_id" to "project-a"),
      limit = 5,
    )

    assertEquals(listOf("project-a/0-2000"), results.map { it.id })
    assertEquals("project-a", results.single().metadata["parent_id"])
    assertEquals("0", results.single().metadata["start_time_ms"])
    assertEquals("2000", results.single().metadata["end_time_ms"])
    assertEquals(setOf("project-a/0-2000", "project-b/0-2000"), index.fetchRecordIdentifiers())
    assertTrue(index.supportsImageEmbedding() == true)
    assertFalse(index.supportsAudioEmbedding() == true)
    index.close()
  }

  @Test
  fun providerIndexResolvesUnknownDimensionsOnFirstRealEmbedding() = runBlocking {
    val provider = DynamicDimensionProvider()
    val store = InMemoryVectorStore()
    val index = ProviderEmbeddingIndex(
      context = null,
      provider = provider,
      ioDispatcher = Dispatchers.Unconfined,
      customVectorStore = store,
    )

    assertTrue(index.fetchRecordIdentifiers().isEmpty())
    assertEquals(0, index.deleteRecordsWithIdPrefix("project/"))

    index.addMultimodalRecord(
      id = "project/0-2000",
      parts = listOf(EmbedPart.Image(byteArrayOf(1, 2, 3))),
      metadata = mapOf("parent_id" to "project"),
    )

    assertEquals(3, provider.space.dimensions)
    assertEquals(setOf("project/0-2000"), index.fetchRecordIdentifiers())
    assertTrue(index.databaseName.startsWith("video_moment_"))
    assertTrue(!index.databaseName.contains("pending"))
    index.close()
  }

  @Test
  fun providerIndexRejectsUnsupportedFrameModalityBeforeCallingProvider() = runBlocking {
    val provider = FakeProvider(
      capabilities = EmbeddingCapabilities(
        inputModalities = setOf(EmbeddingModality.TEXT),
        supportsMixedModalities = false,
        supportsBatchRequests = true,
      ),
    )
    val index = ProviderEmbeddingIndex(
      context = null,
      provider = provider,
      ioDispatcher = Dispatchers.Unconfined,
      customVectorStore = InMemoryVectorStore(),
    )

    val failure = runCatching {
      index.addMultimodalRecord(
        id = "project/0-2000",
        parts = listOf(EmbedPart.Image(byteArrayOf(1))),
      )
    }.exceptionOrNull()

    assertTrue(failure is IllegalArgumentException)
    assertEquals(0, provider.callCount)
    assertFalse(index.supportsImageEmbedding() == true)
    index.close()
  }

  @Test
  fun remoteImageUrlCapabilityDoesNotCountAsLocalFrameSupport() = runBlocking {
    val provider = FakeProvider(
      capabilities = EmbeddingCapabilities(
        inputModalities = setOf(EmbeddingModality.TEXT, EmbeddingModality.IMAGE),
        supportsMixedModalities = true,
        supportsBatchRequests = true,
        supportsLocalImageBytes = false,
        supportsRemoteImageUrls = true,
      ),
    )
    val index = ProviderEmbeddingIndex(
      context = null,
      provider = provider,
      ioDispatcher = Dispatchers.Unconfined,
      customVectorStore = InMemoryVectorStore(),
    )

    assertFalse(index.supportsImageEmbedding() == true)
    val localFrameFailure = runCatching {
      index.addMultimodalRecord(
        id = "project/local-frame",
        parts = listOf(EmbedPart.Image(byteArrayOf(1, 2, 3))),
      )
    }.exceptionOrNull()
    assertTrue(localFrameFailure is IllegalArgumentException)
    assertEquals(0, provider.callCount)

    index.addMultimodalRecord(
      id = "project/remote-image",
      parts = listOf(EmbedPart.RemoteImageUrl("https://images.example.test/frame.jpg")),
    )
    assertEquals(1, provider.callCount)
    index.close()
  }

  @Test
  fun providerIndexEnforcesPerItemImageLimitsBeforeCallingProvider() = runBlocking {
    val provider = FakeProvider(
      capabilities = EmbeddingCapabilities(
        inputModalities = setOf(EmbeddingModality.TEXT, EmbeddingModality.IMAGE),
        supportsMixedModalities = true,
        supportsBatchRequests = true,
        maxImagesPerItem = 1,
      ),
    )
    val index = ProviderEmbeddingIndex(
      context = null,
      provider = provider,
      ioDispatcher = Dispatchers.Unconfined,
      customVectorStore = InMemoryVectorStore(),
    )

    val failure = runCatching {
      index.addMultimodalRecord(
        id = "project/0-2000",
        parts = listOf(
          EmbedPart.Image(byteArrayOf(1)),
          EmbedPart.Image(byteArrayOf(2)),
        ),
      )
    }.exceptionOrNull()

    assertTrue(failure is IllegalArgumentException)
    assertEquals(0, provider.callCount)
    index.close()
  }

  @Test
  fun providerIndexRejectsVectorsFromAnotherEmbeddingSpace() = runBlocking {
    val expected = testSpace()
    val provider = FakeProvider(returnedSpace = testSpace(modelId = "different-model"))
    val index = ProviderEmbeddingIndex(
      context = null,
      provider = provider,
      ioDispatcher = Dispatchers.Unconfined,
      customVectorStore = InMemoryVectorStore(),
    )

    val failure = runCatching {
      index.addMultimodalRecord(
        id = "project/0-2000",
        parts = listOf(EmbedPart.Image(byteArrayOf(1))),
      )
    }.exceptionOrNull()

    assertTrue(failure is IllegalArgumentException)
    assertEquals(expected, provider.space)
    assertEquals(0, index.fetchRecordIdentifiers().size)
    index.close()
  }

  @Test
  fun closedIndexRejectsNewWorkBeforeCallingTheProvider() = runBlocking {
    val provider = FakeProvider()
    val index = ProviderEmbeddingIndex(
      context = null,
      provider = provider,
      ioDispatcher = Dispatchers.Unconfined,
      customVectorStore = InMemoryVectorStore(),
    )
    index.fetchRecordIdentifiers()
    index.close()

    val failure = runCatching {
      index.addMultimodalRecord(
        id = "project/0-2000",
        parts = listOf(EmbedPart.Image(byteArrayOf(1))),
      )
    }.exceptionOrNull()

    assertTrue(failure is IllegalStateException)
    assertEquals(0, provider.callCount)
    index.close()
  }

  @Test
  fun cancellingIndexingWhileProviderIsEmbeddingDoesNotPersistAPartialRecord() = runBlocking {
    val provider = SuspendingProvider()
    val index = ProviderEmbeddingIndex(
      context = null,
      provider = provider,
      ioDispatcher = Dispatchers.Unconfined,
      customVectorStore = InMemoryVectorStore(),
    )

    val indexingJob = launch {
      index.addMultimodalRecord(
        id = "project/0-2000",
        parts = listOf(EmbedPart.Image(byteArrayOf(1))),
        metadata = mapOf("parent_id" to "project"),
      )
    }
    provider.embeddingStarted.await()
    indexingJob.cancelAndJoin()

    assertEquals(0, index.fetchRecordIdentifiers().size)
    index.close()
  }

  @Test
  fun databaseIdentityChangesWhenAnyEmbeddingSpaceIdentityChanges() {
    val original = testSpace()
    assertNotEquals(
      ProviderEmbeddingIndex.databaseNameFor(original),
      ProviderEmbeddingIndex.databaseNameFor(testSpace(modelId = "different-model")),
    )
    assertNotEquals(
      ProviderEmbeddingIndex.databaseNameFor(original),
      ProviderEmbeddingIndex.databaseNameFor(testSpace(preprocessingVersion = "v2")),
    )
    assertNotEquals(
      ProviderEmbeddingIndex.databaseNameFor(original),
      ProviderEmbeddingIndex.databaseNameFor(original.copy(configurationFingerprint = "test-config-v2")),
    )
    assertNotEquals(
      ProviderEmbeddingIndex.databaseNameFor(original),
      ProviderEmbeddingIndex.databaseNameFor(original.copy(modalityProfile = "text-only-v1")),
    )
    assertNotEquals(
      ProviderEmbeddingIndex.databaseNameFor(original),
      ProviderEmbeddingIndex.databaseNameFor(original.copy(providerId = "other-provider")),
    )
    assertNotEquals(
      ProviderEmbeddingIndex.databaseNameFor(original),
      ProviderEmbeddingIndex.databaseNameFor(original.copy(modelVersion = "v2")),
    )
    assertNotEquals(
      ProviderEmbeddingIndex.databaseNameFor(original),
      ProviderEmbeddingIndex.databaseNameFor(original.copy(dimensions = 4)),
    )
    assertNotEquals(
      ProviderEmbeddingIndex.databaseNameFor(original),
      ProviderEmbeddingIndex.databaseNameFor(original.copy(taskType = "different-task")),
    )
    assertNotEquals(
      ProviderEmbeddingIndex.databaseNameFor(original),
      ProviderEmbeddingIndex.databaseNameFor(original.copy(normalization = EmbeddingNormalization.NONE)),
    )
  }

  private companion object {
    fun testSpace(
      modelId: String = "gemini-embedding-2",
      preprocessingVersion: String = "video-moment-frames-v1",
    ) = EmbeddingSpaceIdentity(
      providerId = "gemini",
      modelId = modelId,
      modelVersion = null,
      dimensions = 3,
      taskType = "semantic_retrieval",
      normalization = EmbeddingNormalization.L2,
      preprocessingVersion = preprocessingVersion,
      configurationFingerprint = "test-config-v1",
      modalityProfile = "text-image-v1",
    )
  }

  private class DynamicDimensionProvider : EmbeddingProvider {
    private val identity = testSpace().copy(dimensions = null)
    override val space: EmbeddingSpaceIdentity
      get() = identity.copy(dimensions = resolvedDimensions)
    private var resolvedDimensions: Int? = null
    override val capabilities = EmbeddingCapabilities(
      inputModalities = setOf(EmbeddingModality.TEXT, EmbeddingModality.IMAGE),
      supportsMixedModalities = true,
      supportsBatchRequests = true,
    )

    override suspend fun embed(request: EmbeddingRequest): EmbeddingResult {
      resolvedDimensions = resolvedDimensions ?: 3
      return EmbeddingResult(
        space = space,
        vectors = request.items.mapIndexed { index, _ ->
          EmbeddingVector(index, floatArrayOf(1f, 0f, 0f))
        },
        requestDurationMillis = 1L,
      )
    }
  }

  private class SuspendingProvider : EmbeddingProvider {
    override val space = testSpace()
    override val capabilities = EmbeddingCapabilities(
      inputModalities = setOf(EmbeddingModality.TEXT, EmbeddingModality.IMAGE),
      supportsMixedModalities = true,
      supportsBatchRequests = true,
    )
    val embeddingStarted = CompletableDeferred<Unit>()

    override suspend fun embed(request: EmbeddingRequest): EmbeddingResult {
      embeddingStarted.complete(Unit)
      kotlinx.coroutines.awaitCancellation()
    }
  }

  private class FakeProvider(
    override val space: EmbeddingSpaceIdentity = testSpace(),
    override val capabilities: EmbeddingCapabilities = EmbeddingCapabilities(
      inputModalities = setOf(EmbeddingModality.TEXT, EmbeddingModality.IMAGE),
      supportsMixedModalities = true,
      supportsBatchRequests = true,
    ),
    private val returnedSpace: EmbeddingSpaceIdentity = space,
  ) : EmbeddingProvider {
    var callCount = 0
      private set

    override suspend fun embed(request: EmbeddingRequest): EmbeddingResult {
      callCount++
      return EmbeddingResult(
        space = returnedSpace,
        vectors = request.items.mapIndexed { index, _ ->
          EmbeddingVector(index, floatArrayOf(1f, 0f, 0f))
        },
        requestDurationMillis = 1L,
      )
    }
  }
}
