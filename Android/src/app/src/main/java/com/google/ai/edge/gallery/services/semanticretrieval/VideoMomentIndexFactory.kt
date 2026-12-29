/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */

package com.google.ai.edge.gallery.services.semanticretrieval

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import com.google.ai.edge.gallery.di.IoDispatcher

/**
 * Creates persistent Video Moment indexes for an already selected and preflighted embedding provider.
 *
 * Provider/model discovery, credentials, account access, consent and cost authorization remain
 * upstream responsibilities. The factory only binds the provider to a vector store isolated by
 * its immutable embedding-space identity.
 */
class VideoMomentIndexFactory @Inject constructor(
  @ApplicationContext private val context: Context,
  @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : VideoMomentIndexCreator {
  override fun create(provider: EmbeddingProvider): VideoMomentIndex {
    require(EmbeddingModality.TEXT in provider.capabilities.inputModalities) {
      "Video Moment search requires an embedding provider that supports text queries."
    }
    require(
      EmbeddingModality.IMAGE in provider.capabilities.inputModalities &&
        provider.capabilities.supportsLocalImageBytes,
    ) {
      "Video Moment indexing requires an embedding provider that accepts locally held sampled image frames."
    }
    return ProviderEmbeddingIndex(
      context = context,
      provider = provider,
      ioDispatcher = ioDispatcher,
    )
  }
}
